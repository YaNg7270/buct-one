package one.buct.desktop.campus

import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.nio.CharBuffer
import java.security.KeyFactory
import java.security.SecureRandom
import java.security.interfaces.RSAPublicKey
import java.security.spec.X509EncodedKeySpec
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

/** Network attachment is an observation about this connection, not an identity or billing assertion. */
internal fun networkStatus(http: CampusTransport): List<CampusRow> {
    val host = "tree.buct.edu.cn"
    val url = "https://$host/cgi-bin/rad_user_info".toHttpUrl().newBuilder()
        .addQueryParameter("callback", "buctDesktopStatus").addQueryParameter("_", System.currentTimeMillis().toString()).build()
    val raw = try {
        http.execute(Request.Builder().url(url).header("Referer", "https://$host/").build(), setOf(host)).text
    } catch (e: java.io.IOException) {
        if (e is CampusUnavailable) throw e
        throw CampusUnavailable("当前设备未能直连校园网认证服务。可在连接 BUCT 校园网后重试，或打开学校自服务查看网费。")
    }
    return listOf(networkAttachmentStatus(raw))
}

internal fun networkAttachmentStatus(raw: String): CampusRow {
    val trimmed = raw.trim()
    val value = if (trimmed.startsWith("{") && trimmed.endsWith("}")) trimmed else
        networkCallback.matchEntire(trimmed)?.groupValues?.get(1) ?: throw CampusUnavailable("校园网未返回可识别的在线状态")
    val status = when (JSONObject(value).optString("error").trim().lowercase()) {
        "ok" -> "当前网络连接已通过校园网认证"
        "not_online_error", "not_online", "offline" -> "当前网络连接未登录校园网"
        else -> throw CampusUnavailable("校园网未返回可识别的在线状态")
    }
    return CampusRow(status, "仅显示当前网络的连接状态，不包含个人账单或账户余额")
}

private val networkCallback = Regex("""buctDesktopStatus\s*\(\s*(\{.*\})\s*\)\s*;?""", RegexOption.DOT_MATCHES_ALL)

/** Separate, memory-only card session. A card query requires a successful explicit password grant. */
internal class CardActivity(client: OkHttpClient) {
    private val cookies = ArrayList<Cookie>()
    private val jar = object : CookieJar {
        override fun saveFromResponse(url: HttpUrl, incoming: List<Cookie>) {
            if (url.host != HOST) return
            synchronized(cookies) {
                for (cookie in incoming.filter { it.domain == HOST && it.name == "webportal" }) {
                    cookies.removeAll { it.name == cookie.name && it.path == cookie.path }
                    if (cookie.expiresAt > System.currentTimeMillis()) cookies.add(cookie)
                }
            }
        }
        override fun loadForRequest(url: HttpUrl): List<Cookie> = synchronized(cookies) {
            if (url.host != HOST || !url.isHttps) emptyList() else cookies.filter { it.matches(url) && it.expiresAt > System.currentTimeMillis() }
        }
    }
    private val http = CampusTransport(client.newBuilder().cookieJar(jar).build())
    private var holder: String? = null

    @Synchronized fun login(account: String, password: CharArray) {
        holder = null
        synchronized(cookies) { cookies.clear() }
        try {
            require(account.isNotBlank() && password.isNotEmpty())
            val init = http.execute(Request.Builder().url("$BASE/index").build(), setOf(HOST), allowLoginForm = true)
            if (jar.loadForRequest("$BASE/business/loginWebUser".toHttpUrl()).isEmpty()) throw CampusUnavailable("校园卡未建立安全会话")
            val raw = Regex("""rasPublicKey['"]\s*,\s*['"]([^'"]+)['"]""").find(init.text)?.groupValues?.get(1)
                ?: throw CampusUnavailable("校园卡登录页未返回会话公钥")
            val encoded = raw.replace("\\/", "/").replace("-----BEGIN PUBLIC KEY-----", "").replace("-----END PUBLIC KEY-----", "")
            val pub = KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(Base64.getMimeDecoder().decode(encoded))) as RSAPublicKey
            if (pub.modulus.bitLength() < 2048) throw CampusUnavailable("校园卡服务的会话公钥未达到当前密钥长度要求")
            val plain = passwordJson(account, password)
            val key = ByteArray(16) { ALPHABET[random.nextInt(ALPHABET.length)].code.toByte() }
            val envelope = try {
                // The official form expects this per-request envelope inside platform-validated TLS.
                val aes = Cipher.getInstance("AES/ECB/PKCS5Padding").apply { init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES")) }
                val rsa = Cipher.getInstance("RSA/ECB/PKCS1Padding").apply { init(Cipher.ENCRYPT_MODE, pub) }
                JSONObject().put("data", Base64.getEncoder().encodeToString(aes.doFinal(plain)))
                    .put("aesKey", Base64.getEncoder().encodeToString(rsa.doFinal(key)))
            } finally { plain.fill(0); key.fill(0) }
            if (!post("/business/loginWebUser", envelope).optBoolean("success")) throw CampusUnavailable("校园卡认证失败，请核对当前持卡人口令")
            holder = account
        } finally {
            password.fill(0.toChar())
            if (holder == null) synchronized(cookies) { cookies.clear() }
        }
    }

    @Synchronized fun transactions(): List<CampusRow> {
        val account = holder ?: throw CampusUnavailable("请先用当前账号的校园卡口令完成持卡人认证")
        if (jar.loadForRequest("$BASE/business/thirdQuerSelfTrade".toHttpUrl()).isEmpty()) {
            holder = null
            throw CampusUnavailable("校园卡会话已过期，请重新认证")
        }
        val end = LocalDate.now(ZONE)
        val body = JSONObject().put("idserial", account).put("starttime", end.minusDays(29).toString())
            .put("endtime", end.toString()).put("datetype", "1").put("tradetype", "-1").put("pageNumber", 0).put("pageSize", 20)
        val reply = post("/business/thirdQuerSelfTrade", body)
        if (!reply.optBoolean("success")) {
            val code = reply.optString("message").trim()
            if (code.equals("WEB20006", ignoreCase = true)) return emptyList()
            if (code.equals("WEB20004", ignoreCase = true)) {
                holder = null
                synchronized(cookies) { cookies.clear() }
                throw CampusUnavailable("校园卡会话已过期，请使用校园卡口令重新认证")
            }
            throw CampusUnavailable("未能读取本人校园卡流水，请检查持卡人认证")
        }
        val result = reply.optJSONObject("resultData") ?: throw CampusUnavailable("校园卡响应缺少流水信息")
        val entries = result.optJSONArray("rows")
        val rows = (0 until (entries?.length() ?: 0)).map { i ->
            val row = entries?.optJSONObject(i) ?: throw CampusUnavailable("校园卡返回了不可识别的流水")
            fun field(key: String) = if (row.isNull(key)) "" else row.optString(key).trim()
            if (listOf("txamt", "txdate", "balance", "mername", "summary", "txname").all { field(it).isEmpty() }) {
                throw CampusUnavailable("校园卡返回了缺少明细的流水")
            }
            val title = field("mername").ifBlank { field("txname") }.ifBlank { field("summary") }.ifBlank { "校园卡交易" }
            val rawDate = field("txdate")
            val date = rawDate.toLongOrNull()?.let {
                val instant = if (it in 1_000_000_000..9_999_999_999) Instant.ofEpochSecond(it) else Instant.ofEpochMilli(it)
                DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZONE).format(instant)
            } ?: rawDate
            fun amount(key: String) = row.optString(key).toBigDecimalOrNull()?.movePointLeft(2)?.toPlainString()
            val parts = listOfNotNull(date.ifBlank { null }, amount("txamt")?.let { "交易 $it 元" }, amount("balance")?.let { "交易后余额 $it 元" })
            CampusRow(title, parts.joinToString(" · "))
        }
        verifyFirstPage(result, "rows", "total", rows.size, "校园卡流水")
        return rows
    }

    private fun post(path: String, payload: JSONObject): JSONObject {
        val request = Request.Builder().url("$BASE$path").header("Origin", BASE).header("Referer", "$BASE/index")
            .header("X-Requested-With", "XMLHttpRequest").post(payload.toString().toRequestBody(LiveCampusProvider.JSON_TYPE)).build()
        return JSONObject(http.execute(request, setOf(HOST)).text)
    }

    private fun passwordJson(account: String, password: CharArray): ByteArray {
        val builder = StringBuilder().append("{\"username\":").append(JSONObject.quote(account)).append(",\"password\":\"")
        password.forEach { ch ->
            when {
                ch == '"' || ch.code == 92 -> builder.append(92.toChar()).append(ch)
                ch.code < 32 -> builder.append(92.toChar()).append('u').append(ch.code.toString(16).padStart(4, '0'))
                else -> builder.append(ch)
            }
        }
        builder.append("\",\"orgid\":\"2\",\"organcode\":\"11111\",\"type\":\"idserial\"}")
        return try {
            val buffer = Charsets.UTF_8.encode(CharBuffer.wrap(builder))
            ByteArray(buffer.remaining()).also { buffer.get(it); if (buffer.hasArray()) buffer.array().fill(0) }
        } finally { for (i in builder.indices) builder.setCharAt(i, 0.toChar()) }
    }

    companion object {
        private const val HOST = "ecard.buct.edu.cn"
        private const val BASE = "https://$HOST"
        private const val ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789"
        private val random = SecureRandom()
        private val ZONE = ZoneId.of("Asia/Shanghai")
    }
}
