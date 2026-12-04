package one.buct.desktop.identity

import com.buct.course.academic.AcademicGrade
import com.buct.course.academic.AcademicScheduleEntry
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import java.io.IOException
import java.nio.CharBuffer
import java.nio.file.Path
import java.security.KeyFactory
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import java.util.concurrent.atomic.AtomicBoolean
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

private val gmis = "https://gmis.buct.edu.cn/".toHttpUrl()

/** Graduate GMIS has its own identity and captcha. A GMIS request never receives undergraduate cookies. */
class GraduateIdentity internal constructor(root: Path, private val base: OkHttpClient) {
    constructor(root: Path) : this(root, OkHttpClient())
    private val vault = AccountVault(root.resolve("graduate-sessions"))
    private class Attempt(val connection: AccountConnection, val remember: Boolean) {
        val busy = AtomicBoolean(false)
        @Volatile var cipherText = ""
    }
    @Volatile private var active: AccountConnection? = null
    @Volatile private var pending: Attempt? = null
    @Synchronized fun accounts() = (vault.accounts() + listOfNotNull(active?.account)).distinct().sorted()

    @Synchronized fun cancelLogin() {
        pending?.let { it.cipherText = ""; it.connection.revoke() }
        pending = null
    }
    @Synchronized fun deactivate() { cancelLogin(); active?.revoke(); active = null }
    @Synchronized fun signOut(account: String) {
        if (pending?.connection?.account == account) cancelLogin()
        if (active?.account == account) { active?.revoke(); active = null }
        vault.erase(account)
    }
    @Synchronized fun restore(account: String): Boolean {
        if (active?.account == account) return true
        deactivate()
        val cookies = vault.read(account) ?: return false
        val jar = AccountCookies(cookies)
        if (jar.loadForRequest(gmis.resolve("student/")!!).isEmpty()) return false
        jar.persistWith { vault.write(account,it) }
        active = AccountConnection(account,jar,base)
        return true
    }

    fun login(account: String, password: CharArray, remember: Boolean): LoginStep.PasswordCaptcha {
        try {
            val id = account.trim()
            require(id.isNotBlank() && id.length <= 128 && id.none(Char::isISOControl) && password.isNotEmpty()) { "请输入研究生账号和密码" }
            val attempt = synchronized(this) {
                cancelLogin()
                Attempt(AccountConnection(id,AccountCookies(),base), remember).also { pending = it }
            }
            try {
                val page = text(attempt.connection, "home/stulogin")
                val pem = Jsoup.parse(page).selectFirst("#pubkey,input[name=pubkey]")?.attr("value")
                    ?.replace("-----BEGIN PUBLIC KEY-----","")?.replace("-----END PUBLIC KEY-----","")?.replace(Regex("\\s"),"")
                    ?.takeIf { it.isNotEmpty() } ?: throw IOException("研究生登录页面缺少学校公钥")
                val key = KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(Base64.getDecoder().decode(pem)))
                val encoder = Charsets.UTF_8.encode(CharBuffer.wrap(password))
                val plain = ByteArray(encoder.remaining()).also { encoder.get(it) }
                try {
                    val cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding")
                    cipher.init(Cipher.ENCRYPT_MODE,key)
                    attempt.cipherText = Base64.getEncoder().encodeToString(cipher.doFinal(plain))
                } finally { plain.fill(0); if (encoder.hasArray()) encoder.array().fill(0) }
                return image(attempt)
            } catch (e: Exception) {
                synchronized(this) { if (pending === attempt) cancelLogin() }
                throw e
            }
        } finally { password.fill('\u0000') }
    }

    fun refreshCaptcha() = image(pending ?: throw SessionExpiredException("请重新登录研究生系统"))
    private fun image(attempt: Attempt): LoginStep.PasswordCaptcha {
        val r = Request.Builder().url(gmis.resolve("home/verificationcode?codetype=stucode&t=${System.currentTimeMillis()}")!!)
            .header("Referer",gmis.resolve("home/stulogin").toString()).build()
        attempt.connection.client.newCall(r).execute().use { response ->
            if (!response.isSuccessful) throw IOException("研究生系统未提供验证码，请检查校园网或校方 VPN")
            val bytes = response.limitedBytes(2L * 1024 * 1024)
            val looksImage = bytes.size >= 8 && (bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() ||
                bytes[0] == 0xff.toByte() && bytes[1] == 0xd8.toByte() || String(bytes,0,3,Charsets.US_ASCII) == "GIF")
            if (!looksImage || pending !== attempt) throw IOException("研究生验证码不可用，请重新登录")
            return LoginStep.PasswordCaptcha(bytes)
        }
    }

    fun submitCaptcha(code: String): LoginStep {
        val attempt = pending ?: throw SessionExpiredException("请重新开始研究生登录")
        require(code.isNotBlank() && code.length <= 32) { "请输入图形验证码" }
        if (!attempt.busy.compareAndSet(false,true)) throw IOException("研究生登录请求正在进行")
        try {
            val c = attempt.connection
            check(attempt.cipherText.isNotBlank()) { "请重新开始研究生登录" }
            val payload = JSONObject().put("UserId",c.account).put("Password",attempt.cipherText)
                .put("VeriCode",code.trim()).put("url","").put("city","")
            val form = FormBody.Builder().add("json",payload.toString()).build()
            val login = text(c,"home/stulogin_do",form, referer = "home/stulogin", allowStudentRedirect = true)
            if (login.isNotBlank()) {
                val result = decode(login) as? JSONObject ?: throw IOException("研究生认证结果无法识别")
                val flag = result.optString("jg",result.optString("success",result.optString("code")))
                if (flag.lowercase() !in setOf("1","true","200","0")) {
                    val msg = listOf("msg","message","error","errmsg").joinToString(" ") { result.optString(it) }
                    if (msg.contains("验证码") || msg.contains("captcha",true)) return image(attempt)
                    throw IOException("研究生系统未接受账号或密码")
                }
            }
            val profile = rows(decode(text(c,"student/default/getxscardinfo?_=${System.currentTimeMillis()}")))
            if (profile.optJSONObject(0)?.optString("xh")?.trim() != c.account)
                throw IOException("研究生系统未确认当前登录学号")
            synchronized(this) {
                if (pending !== attempt || c.jar.revoked) throw SessionExpiredException()
                active?.revoke(); active = null
                if (attempt.remember) c.jar.persistWith { vault.write(c.account,it) } else vault.erase(c.account)
                attempt.cipherText = ""; active = c; pending = null
            }
            return LoginStep.SignedIn(c.account)
        } catch (e: Exception) {
            synchronized(this) { if (pending === attempt) cancelLogin() }
            throw e
        } finally { attempt.busy.set(false) }
    }

    private fun text(c: AccountConnection, path: String, body: FormBody? = null,
                     referer: String = "student/default/index", allowStudentRedirect: Boolean = false): String {
        val r = Request.Builder().url(gmis.resolve(path)!!).header("X-Requested-With","XMLHttpRequest")
            .header("Referer",gmis.resolve(referer).toString()).apply { if (body != null) post(body) }.build()
        c.client.newCall(r).execute().use { response ->
            if (response.isRedirect && allowStudentRedirect && response.code in setOf(301,302,303)) {
                val next = response.header("Location")?.let(response.request.url::resolve)
                if (next != null && next.isHttps && next.port == 443 && next.host == gmis.host &&
                    next.username.isEmpty() && next.password.isEmpty() && next.encodedPath.startsWith("/student/")) return ""
            }
            if (response.isRedirect || response.code in setOf(401,403,901)) throw SessionExpiredException("研究生会话失效或无权限")
            if (!response.isSuccessful) throw IOException("研究生系统返回错误（${response.code}），请检查校园网或学校 VPN")
            return response.limitedBytes(8L * 1024 * 1024).toString(response.body?.contentType()?.charset(Charsets.UTF_8) ?: Charsets.UTF_8)
        }
    }

    private fun decode(raw: String): Any {
        val trimmed = raw.trim()
        if (trimmed.startsWith("{")) return JSONObject(trimmed)
        if (trimmed.startsWith("[")) return JSONArray(trimmed)
        if (trimmed.startsWith("<")) throw SessionExpiredException("研究生系统返回登录页或页面已变化")
        // Some GMIS versions wrap read responses using this published protocol encoding.
        val decoded = runCatching {
            val cipher = Cipher.getInstance("AES/ECB/PKCS5Padding")
            cipher.init(Cipher.DECRYPT_MODE,SecretKeySpec("southsoft12345!#".toByteArray(),"AES"))
            cipher.doFinal(Base64.getMimeDecoder().decode(trimmed)).toString(Charsets.UTF_8).trim()
        }.getOrElse { throw IOException("研究生系统返回了无法识别的数据") }
        return if (decoded.startsWith("[")) JSONArray(decoded) else JSONObject(decoded)
    }

    private fun rows(value: Any): JSONArray = when (value) {
        is JSONArray -> value
        is JSONObject -> listOf("data","rows","list").firstNotNullOfOrNull { value.optJSONArray(it) }
            ?: throw IOException("研究生系统列表格式已变化")
        else -> throw IOException("研究生系统列表无法识别")
    }

    private fun <T> read(account: String, action: (AccountConnection) -> T): T {
        val c = active?.takeIf { it.account == account } ?: throw SessionExpiredException()
        val value = action(c)
        if (active !== c || c.jar.revoked) throw SessionExpiredException("已切换研究生账号")
        return value
    }

    fun schedule(account: String, year: Int, semester: Int): List<AcademicScheduleEntry> = read(account) { c ->
        require(year in 1900..2199 && semester in 1..3)
        val catalog = rows(decode(text(c,"student/default/bindterm?_=${System.currentTimeMillis()}")))
        val yearPattern = Regex("""(\d{4})\s*-\s*(\d{4})""")
        val term = (0 until catalog.length()).mapNotNull { catalog.optJSONObject(it) }.firstOrNull { row ->
            val name = row.optString("termname")
            val years = yearPattern.find(name)?.groupValues
            val part = when { "秋" in name -> 1; "春" in name -> 2; "夏" in name || "小学期" in name -> 3; else -> null }
            years != null && years[1] == year.toString() && years[2] == (year+1).toString() && part == semester
        }?.optString("termcode")?.takeIf(String::isNotBlank) ?: throw IOException("研究生系统未提供该学期")
        val form = FormBody.Builder().add("kblx","xs").add("termcode",term).build()
        val grid = rows(decode(text(c,"student/pygl/py_kbcx_ew",form,"student/pygl/py_kbcx")))
        val entries = mutableListOf<AcademicScheduleEntry>()
        val full = Regex("""^(.+?)\s*\[([^\]]+)]\s*(.*?)\s*\[([^\]]+)]\s*$""")
        val partial = Regex("""^(.+?)\s*\[([^\]]+)]\s*(.*)$""")
        for (i in 0 until grid.length()) {
            val row = grid.getJSONObject(i)
            val period = Regex("\\d+").find(row.optString("mc"))?.value?.toIntOrNull() ?: continue
            for (day in 1..7) for (part in row.optString("z$day").split(Regex("(?i)<br\\s*/?>"))) {
                val line = Jsoup.parseBodyFragment(part).text().trim()
                if (line.isBlank() || line == "null") continue
                val match = full.matchEntire(line) ?: partial.matchEntire(line)
                val g = match?.groupValues.orEmpty()
                entries += AcademicScheduleEntry(g.getOrNull(1)?.trim() ?: line,g.getOrNull(3).orEmpty().trim(),
                    g.getOrNull(4).orEmpty().trim(),day,period,period,g.getOrNull(2).orEmpty().trim())
            }
        }
        entries.groupBy { listOf(it.day,it.name,it.teacher,it.location,it.weeks) }.values.flatMap { same ->
            val merged = mutableListOf<AcademicScheduleEntry>()
            for (entry in same.sortedBy { it.startPeriod }) {
                val prev = merged.lastOrNull()
                if (prev != null && entry.startPeriod <= prev.endPeriod+1) merged[merged.lastIndex] = prev.copy(endPeriod = maxOf(prev.endPeriod,entry.endPeriod))
                else merged.add(entry)
            }
            merged
        }.sortedWith(compareBy({it.day},{it.startPeriod},{it.name}))
    }

    /** The GMIS endpoint returns the full academic record without a semester filter. */
    fun grades(account: String): List<AcademicGrade> = read(account) { c ->
        val data = decode(text(c,"student/pygl/xscjcx_list?_=${System.currentTimeMillis()}",referer="student/pygl/xscjcx")) as? JSONObject
            ?: throw IOException("研究生成绩格式已变化")
        val groups = mapOf("xwklist" to "学位课","fxwklist" to "非学位课","hjcjlist" to "环节")
        if (groups.keys.none { data.optJSONArray(it) != null }) throw IOException("研究生系统未返回成绩列表")
        groups.flatMap { (key,type) ->
            val records = data.optJSONArray(key) ?: JSONArray()
            (0 until records.length()).map { i ->
                val row = records.getJSONObject(i)
                val name = row.optString("kcmc").trim()
                if (name.isEmpty()) throw IOException("研究生成绩记录缺少课程名")
                AcademicGrade(name,row.optString("cj"),row.optString("kcxf"),row.optString("jd"),type,
                    code=row.optString("kcbh"),sectionId=row.optString("bjid"))
            }
        }
    }
}
