package one.buct.desktop.campus

import one.buct.desktop.identity.WindowsDataProtection
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.io.OutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

enum class CampusModule(val title: String) {
    COURSES("在线课程"), TASKS("课程待办"), MAIL("校园收件箱"), NOTICES("教务提醒"),
    LIBRARY("图书在借"), CALENDAR("教学日历"), SPORTS("体育成绩"), FITNESS("体测成绩"),
    SECOND_CLASS("第二课堂"), PRACTICE("实践教学"), CARD("校园卡"), ELECTRICITY("宿舍电费"), NETWORK_FEES("校园网费"),
    NEWS("i 北化资讯"), WEBVPN("学校 WebVPN")
}

enum class CampusOrigin { LIVE, CACHED, DEMO, NEVER }
data class CampusRow(
    val title: String, val detail: String = "", val id: String = "",
    val attachmentPart: String = "", val suggestedFileName: String = "", val officialUrl: String = "", val articleText: String = ""
)
data class CampusPage(val rows: List<CampusRow>, val origin: CampusOrigin, val capturedAt: Long, val notice: String = "")

interface CampusProvider {
    fun list(module: CampusModule): List<CampusRow>
    fun detail(module: CampusModule, id: String): List<CampusRow> = throw CampusUnavailable("该项目没有详情页")
    fun setMailRead(id: String, read: Boolean) { throw CampusUnavailable("当前数据源不支持更改已读状态") }
    fun loginCard(account: String, password: CharArray) { throw CampusUnavailable("当前数据源不支持校园卡认证") }
    fun attachment(id: String, part: String, output: OutputStream, progress: (Long, Long?) -> Unit) {
        throw CampusUnavailable("当前数据源不支持附件下载")
    }
    fun courseResource(parent: String, id: String, output: OutputStream, progress: (Long, Long?) -> Unit) {
        throw CampusUnavailable("当前数据源不支持课程文件下载")
    }
}

class CampusUnavailable(message: String) : IOException(message)

/** Each instance belongs to one authenticated account. Only display data enters the cache. */
class CampusRepository(private val cacheRoot: Path, private val accountKey: String, private val provider: CampusProvider) {
    private val accountHash = digest(accountKey.also { require(it.isNotBlank()) })
    private val directory = cacheRoot.resolve("campus-v1").resolve(accountHash)
    private val demoRead = java.util.concurrent.ConcurrentHashMap<String, Boolean>()

    fun load(module: CampusModule): CampusPage = read(module, "")
    fun refresh(module: CampusModule): CampusPage = update(module, "")
    fun loadDetail(module: CampusModule, id: String): CampusPage = read(module, validId(id))
    fun refreshDetail(module: CampusModule, id: String): CampusPage = update(module, validId(id))
    fun loginCard(password: CharArray) {
        try {
            require(password.isNotEmpty())
            if (provider !== DemoCampusProvider) provider.loginCard(accountKey, password)
        } finally { password.fill(0.toChar()) }
    }
    fun setMailRead(messageId: String, read: Boolean) {
        validId(messageId)
        if (provider === DemoCampusProvider) {
            require(DemoCampusProvider.list(CampusModule.MAIL).any { it.id == messageId })
            demoRead[messageId] = read
        } else provider.setMailRead(messageId, read)
    }

    fun downloadMailAttachment(
        messageId: String, partId: String, destination: Path, allowReplace: Boolean = false,
        onProgress: (Long, Long?) -> Unit = { _, _ -> }
    ) {
        validId(messageId)
        validId(partId)
        saveFile(destination, allowReplace, onProgress) { output, progress -> provider.attachment(messageId, partId, output, progress) }
    }
    fun downloadCourseResource(
        parentDetailId: String, resourceId: String, destination: Path, allowReplace: Boolean = false,
        onProgress: (Long, Long?) -> Unit = { _, _ -> }
    ) {
        validId(parentDetailId)
        validId(resourceId)
        saveFile(destination, allowReplace, onProgress) { output, progress -> provider.courseResource(parentDetailId, resourceId, output, progress) }
    }

    private fun saveFile(
        destination: Path, allowReplace: Boolean, onProgress: (Long, Long?) -> Unit,
        transfer: (OutputStream, (Long, Long?) -> Unit) -> Unit
    ) {
        val target = destination.toAbsolutePath().normalize()
        if (!allowReplace && Files.exists(target)) throw CampusUnavailable("同名文件已存在，请重新选择或确认覆盖")
        val temp = Files.createTempFile(target.parent, ".buct-attachment-", ".part")
        try {
            var received = 0L
            var total: Long? = null
            Files.newOutputStream(temp).use { output ->
                transfer(output) { current, expected ->
                    received = current
                    total = expected
                    onProgress(current, expected)
                }
            }
            onProgress(received, total)
            if (!allowReplace) Files.move(temp, target)
            else try { Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING) }
            catch (e: AtomicMoveNotSupportedException) { Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING) }
        } finally { Files.deleteIfExists(temp) }
    }

    private fun validId(id: String): String = id.also { require(it.isNotBlank() && it.length <= 1024) }
    private fun name(module: CampusModule, id: String) = module.name + (if (id.isEmpty()) "" else "-" + digest(id))
    private fun file(module: CampusModule, id: String) = directory.resolve(name(module, id) + ".bin")

    private fun rows(module: CampusModule, id: String) =
        if (id.isEmpty()) provider.list(module) else provider.detail(module, id)

    private fun read(module: CampusModule, id: String): CampusPage {
        if (provider === DemoCampusProvider) {
            val values = rows(module, id).map {
                val read = demoRead[it.id]
                if (module == CampusModule.MAIL && id.isEmpty() && read != null) {
                    it.copy(detail = (if (read) "已读" else "未读") + " · " + it.detail.substringAfter(" · "))
                } else it
            }
            return CampusPage(values, CampusOrigin.DEMO, 0)
        }
        val cached = readStored(module, id)
        if (module == CampusModule.NEWS && id.isNotEmpty()) {
            val feed = readStored(module, "")
            if (feed.capturedAt >= cached.capturedAt) {
                val item = feed.rows.firstOrNull { it.id == id }
                if (item != null) return CampusPage(listOf(newsBody(item)), feed.origin, feed.capturedAt)
            }
        }
        if (module == CampusModule.WEBVPN && id.isEmpty() && cached.origin == CampusOrigin.NEVER)
            return cached.copy(rows = listOf(webVpnBrowserEntry()))
        return cached
    }

    private fun readStored(module: CampusModule, id: String): CampusPage {
        val file = file(module, id)
        if (!Files.exists(file)) return CampusPage(emptyList(), CampusOrigin.NEVER, 0)
        return try {
            require(Files.size(file) in 1..MAX_CACHE.toLong())
            val bytes = WindowsDataProtection.unprotect(Files.readAllBytes(file))
            val json = try { JSONObject(bytes.toString(Charsets.UTF_8)) } finally { bytes.fill(0) }
            require(json.getString("account") == accountHash && json.getString("key") == name(module, id))
            val items = json.getJSONArray("rows")
            val rows = (0 until items.length()).map { index ->
                val item = items.getJSONArray(index)
                CampusRow(item.getString(0), item.getString(1), item.getString(2), item.optString(3),
                    item.optString(4), item.optString(5), item.optString(6))
            }
            CampusPage(rows, CampusOrigin.CACHED, json.getLong("at"))
        } catch (e: Exception) {
            CampusPage(emptyList(), CampusOrigin.NEVER, 0, "无法读取此账号的本地缓存")
        }
    }

    private fun update(module: CampusModule, id: String): CampusPage {
        if (provider === DemoCampusProvider) return read(module, id)
        val lock = locks[Math.floorMod(file(module, id).hashCode(), locks.size)]
        return synchronized(lock) {
            val previous = read(module, id)
            val fresh = try { rows(module, id) } catch (e: Exception) {
                val notice = when (e) {
                    is CampusUnavailable -> e.message ?: "服务暂不可用"
                    else -> "同步失败，请检查网络与登录状态"
                }
                return@synchronized previous.copy(notice = notice)
            }
            val captured = maxOf(previous.capturedAt, System.currentTimeMillis())
            val page = CampusPage(fresh, CampusOrigin.LIVE, captured)
            try {
                val items = JSONArray()
                fresh.forEach { items.put(JSONArray().put(it.title).put(it.detail).put(it.id)
                    .put(it.attachmentPart).put(it.suggestedFileName).put(it.officialUrl).put(it.articleText)) }
                val json = JSONObject().put("account", accountHash).put("key", name(module, id))
                    .put("at", captured).put("rows", items).toString().toByteArray()
                val protected = try { WindowsDataProtection.protect(json) } finally { json.fill(0) }
                require(protected.size <= MAX_CACHE)
                Files.createDirectories(directory)
                val temp = Files.createTempFile(directory, "sync-", ".tmp")
                try {
                    Files.write(temp, protected)
                    try {
                        Files.move(temp, file(module, id), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                    } catch (e: AtomicMoveNotSupportedException) {
                        Files.move(temp, file(module, id), StandardCopyOption.REPLACE_EXISTING)
                    }
                } finally { Files.deleteIfExists(temp) }
                page
            } catch (e: Exception) { page.copy(notice = "已读取在线数据，但未能保存加密缓存") }
        }
    }

    companion object {
        private const val MAX_CACHE = 8 * 1024 * 1024
        private val locks = Array(32) { Any() }
        private fun digest(value: String) = java.util.HexFormat.of().formatHex(
            MessageDigest.getInstance("SHA-256").digest(value.toByteArray())
        )
    }
}
