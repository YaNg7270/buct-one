package one.buct.desktop.identity

import org.json.JSONArray
import org.json.JSONObject
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.security.MessageDigest
import java.util.UUID

enum class EnrollmentOperation { ENROLL, DROP }
data class EnrollmentItem(val id: String, val course: String, val section: String, val operation: EnrollmentOperation)

/** A private checklist only. No background job, HTTP client, or school enrollment operation. */
class EnrollmentQueue(root: Path) {
    private val folder = root.resolve("enrollment-notes")
    fun list(account: String): List<EnrollmentItem> = locked(account) { file -> load(account,file) }
    fun add(account: String, course: String, section: String, operation: EnrollmentOperation): EnrollmentItem = locked(account) { file ->
        val name = course.trim()
        val group = section.trim()
        require(name.length in 1..200 && group.length <= 200) { "请填写课程名称，名称和班号最多 200 字" }
        val existing = load(account,file)
        existing.firstOrNull { it.course == name && it.section == group && it.operation == operation } ?: run {
            require(existing.size < 200) { "候选清单最多 200 项" }
            val item = EnrollmentItem(UUID.randomUUID().toString(),name,group,operation)
            store(account,file,existing + item)
            item
        }
    }
    fun remove(account: String, id: String) = locked(account) { file ->
        val remaining = load(account,file).filterNot { it.id == id }
        if (remaining.isEmpty()) Files.deleteIfExists(file) else store(account,file,remaining)
        Unit
    }

    private fun <T> locked(account: String, action: (Path) -> T): T {
        require(account.isNotBlank() && account.length <= 320)
        val hash = MessageDigest.getInstance("SHA-256").digest(account.toByteArray()).joinToString("") { "%02x".format(it) }
        synchronized(processLock) {
            Files.createDirectories(folder)
            return FileChannel.open(folder.resolve("$hash.lock"),StandardOpenOption.CREATE,StandardOpenOption.WRITE).use { c ->
                c.lock().use { action(folder.resolve("$hash.queue")) }
            }
        }
    }
    private fun load(account: String, file: Path): List<EnrollmentItem> {
        if (!Files.exists(file)) return emptyList()
        require(Files.size(file) <= 1024*1024) { "本地清单超出上限" }
        val plain = WindowsDataProtection.unprotect(Files.readAllBytes(file))
        try {
            val obj = JSONObject(plain.toString(Charsets.UTF_8))
            require(obj.getString("owner") == account) { "清单账号不匹配" }
            val items = obj.getJSONArray("items")
            require(items.length() <= 200)
            return (0 until items.length()).map { i ->
                val row = items.getJSONObject(i)
                EnrollmentItem(row.getString("id"),row.getString("course"),row.getString("section"),EnrollmentOperation.valueOf(row.getString("op")))
            }
        } finally { plain.fill(0) }
    }
    private fun store(account: String, file: Path, items: List<EnrollmentItem>) {
        val rows = JSONArray().also { arr -> items.forEach { row -> arr.put(JSONObject().put("id",row.id)
            .put("course",row.course).put("section",row.section).put("op",row.operation.name)) } }
        val plain = JSONObject().put("owner",account).put("items",rows).toString().toByteArray()
        val bytes = try { WindowsDataProtection.protect(plain) } finally { plain.fill(0) }
        val temp = Files.createTempFile(folder,"queue-",".tmp")
        try {
            Files.write(temp,bytes)
            Files.move(temp,file,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING)
        } finally { Files.deleteIfExists(temp) }
    }
    private companion object { val processLock = Any() }
}
