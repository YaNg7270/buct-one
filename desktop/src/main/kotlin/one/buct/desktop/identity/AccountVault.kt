package one.buct.desktop.identity

import com.sun.jna.platform.win32.Crypt32Util
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

object WindowsDataProtection {
    fun protect(bytes: ByteArray): ByteArray = Crypt32Util.cryptProtectData(bytes, 1)
    fun unprotect(bytes: ByteArray): ByteArray = Crypt32Util.cryptUnprotectData(bytes, 1)
}

/** All cookies stay bound to the account and retain server-selected matching attributes. */
internal class AccountCookies(initial: List<Cookie> = emptyList()) : CookieJar {
    private val cookies = initial.toMutableList()
    @Volatile var revoked = false
        private set
    private var onChange: ((List<Cookie>) -> Unit)? = null

    @Synchronized fun persistWith(listener: (List<Cookie>) -> Unit) {
        check(!revoked)
        listener(cookies.toList())
        onChange = listener
    }

    @Synchronized fun revoke() {
        revoked = true
        cookies.clear()
        onChange = null
    }

    @Synchronized override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        if (revoked || cookies.isEmpty()) return
        val now = System.currentTimeMillis()
        this.cookies.removeAll { it.expiresAt <= now }
        for (cookie in cookies) {
            this.cookies.removeAll { it.name == cookie.name && it.domain == cookie.domain && it.path == cookie.path }
            if (cookie.expiresAt > now) this.cookies.add(cookie)
        }
        onChange?.invoke(this.cookies.toList())
    }

    @Synchronized override fun loadForRequest(url: HttpUrl): List<Cookie> {
        if (revoked || !url.isHttps) return emptyList()
        val now = System.currentTimeMillis()
        return cookies.filter { it.expiresAt > now && it.matches(url) }.sortedByDescending { it.path.length }
    }
}

internal class AccountVault(private val root: Path) {
    private fun file(account: String): Path {
        val hash = MessageDigest.getInstance("SHA-256").digest(account.toByteArray())
        return root.resolve(hash.joinToString("") { "%02x".format(it) } + ".session")
    }

    fun accounts(): List<String> {
        if (!Files.isDirectory(root)) return emptyList()
        return Files.newDirectoryStream(root, "*.session").use { files ->
            files.mapNotNull { path ->
                runCatching { decode(path).getString("account").takeIf { file(it) == path } }.getOrNull()
            }.sorted()
        }
    }

    fun erase(account: String) { Files.deleteIfExists(file(account)) }

    fun read(account: String): List<Cookie>? {
        val path = file(account)
        if (!Files.exists(path)) return null
        val obj = decode(path)
        if (obj.getString("account") != account) throw IOException("本地会话与账号不匹配")
        val array = obj.getJSONArray("cookies")
        return (0 until array.length()).map { i ->
            val c = array.getJSONObject(i)
            Cookie.Builder().apply {
                name(c.getString("name")); value(c.getString("value")); path(c.getString("path"))
                if (c.getBoolean("hostOnly")) hostOnlyDomain(c.getString("domain")) else domain(c.getString("domain"))
                if (c.getBoolean("secure")) secure()
                if (c.getBoolean("httpOnly")) httpOnly()
                if (c.getBoolean("persistent")) expiresAt(c.getLong("expiry"))
            }.build()
        }.filter { it.expiresAt > System.currentTimeMillis() }
    }

    private fun decode(path: Path): JSONObject {
        if (Files.size(path) > 8 * 1024 * 1024) throw IOException("本地会话文件损坏")
        val plain = WindowsDataProtection.unprotect(Files.readAllBytes(path))
        try { return JSONObject(String(plain, Charsets.UTF_8)) } finally { plain.fill(0) }
    }

    fun write(account: String, cookies: List<Cookie>) {
        val array = JSONArray()
        for (cookie in cookies) array.put(JSONObject().apply {
            put("name", cookie.name); put("value", cookie.value); put("domain", cookie.domain)
            put("path", cookie.path); put("hostOnly", cookie.hostOnly); put("secure", cookie.secure)
            put("httpOnly", cookie.httpOnly); put("persistent", cookie.persistent); put("expiry", cookie.expiresAt)
        })
        val plain = JSONObject().put("account", account).put("cookies", array).toString().toByteArray()
        val cipher = try { WindowsDataProtection.protect(plain) } finally { plain.fill(0) }
        Files.createDirectories(root)
        val temp = Files.createTempFile(root, "save-", ".tmp")
        try {
            Files.write(temp, cipher)
            Files.move(temp, file(account), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally { Files.deleteIfExists(temp) }
    }
}
