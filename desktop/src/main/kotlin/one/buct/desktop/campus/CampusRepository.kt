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
    NEWS("i 北化资讯"), WEBVPN("学校 WebVPN"), CARD_BALANCE("校园卡余额")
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

class CampusUnavailable @JvmOverloads constructor(message: String, val httpStatus: Int? = null) : IOException(message)

internal fun campusFailureMessage(e: Exception): String = when (e) {
    is CampusUnavailable -> e.message ?: "学校服务暂不可用"
    is one.buct.desktop.identity.SessionExpiredException -> "学校会话已失效，请重新登录"
    is javax.net.ssl.SSLException -> "与该服务建立加密连接失败，请检查校园网络或打开学校入口"
    is java.net.UnknownHostException -> "无法解析学校服务地址，请检查当前网络"
    is java.net.SocketTimeoutException -> "学校服务响应超时，请稍后重试"
    is java.net.ConnectException -> "无法连接学校服务，请检查网络或通过学校入口访问"
    is org.json.JSONException -> "学校服务返回的数据格式已变化，当前无法读取"
    else -> "操作未完成，请重试或通过学校入口查看"
}

internal fun schoolServiceEntry(module: CampusModule): Pair<String, String> = when (module) {
    CampusModule.MAIL -> "打开学校邮箱" to "https://mail.buct.edu.cn/"
    CampusModule.COURSES, CampusModule.TASKS -> "打开北化在线" to "https://course.buct.edu.cn/"
    CampusModule.NOTICES -> "打开教务系统" to "https://jwglxt.buct.edu.cn/"
    CampusModule.SPORTS, CampusModule.FITNESS -> "打开体育系统" to "https://tygl.buct.edu.cn/"
    CampusModule.PRACTICE -> "打开实践教学" to "https://sjcx.buct.edu.cn/buct/"
    CampusModule.SECOND_CLASS -> "打开第二课堂" to "https://sidportal.buct.edu.cn/login?service=https%3A%2F%2Fscs.buct.edu.cn%2FcommonLogin"
    CampusModule.CARD -> "打开校园卡服务" to "https://ecard.buct.edu.cn/index"
    CampusModule.ELECTRICITY -> "学校企业微信指引" to "https://cit.buct.edu.cn/2026/1118/c7949a224534/page.htm"
    CampusModule.NETWORK_FEES -> "打开校园网自服务" to "https://tree.buct.edu.cn/"
    CampusModule.WEBVPN -> "打开学校 WebVPN" to WEBVPN_LOGIN_URL
    CampusModule.LIBRARY, CampusModule.CALENDAR, CampusModule.NEWS, CampusModule.CARD_BALANCE -> "打开 i 北化" to "https://i.buct.edu.cn/"
}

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
                return@synchronized previous.copy(notice = campusFailureMessage(e))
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
