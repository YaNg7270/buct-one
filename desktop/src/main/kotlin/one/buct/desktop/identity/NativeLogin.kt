package one.buct.desktop.identity

import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import java.io.IOException
import java.nio.CharBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

internal fun Response.limitedBytes(limit: Long): ByteArray {
    val source = body?.source() ?: throw IOException("学校返回空响应")
    if (source.request(limit + 1)) throw IOException("学校响应超出读取上限")
    return source.readByteArray()
}

/** The original Android native flow is BuctSsoLoginManager. Keep passwords at the portal origin. */
internal class NativeLogin(val connection: AccountConnection, val remember: Boolean) {
    val busy = AtomicBoolean(false)
    private enum class Phase { START, PASSWORD_IMAGE, SMS_IMAGE, SMS_CODE, DONE }
    private var phase = Phase.START
    val canRetry get() = phase in setOf(Phase.PASSWORD_IMAGE, Phase.SMS_IMAGE, Phase.SMS_CODE)
    private val loginUrl = portal.resolve("login")!!.newBuilder()
        .addQueryParameter("service", teaching.resolve("/sso/jziotlogin").toString()).build()
    private val csrfKey = buildString {
        val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789"
        val rng = SecureRandom()
        repeat(32) { append(alphabet[rng.nextInt(alphabet.length)]) }
    }
    private val csrfValue = Base64.getEncoder().encodeToString(csrfKey.toByteArray()).let { value ->
        val half = value.length / 2
        MessageDigest.getInstance("MD5").digest((value.take(half) + value + value.drop(half)).toByteArray())
            .joinToString("") { "%02x".format(it) }
    }
    private val device = UUID.randomUUID().toString().replace("-", "")
    private var password = CharArray(0)
    private var flow = ""
    private var key = ""
    private var phoneHint = ""
    private fun get(url: HttpUrl) = Request.Builder().url(url)
        .header("User-Agent", "BUCT-One-Desktop/1.0")
        .header("Accept-Language", "zh-CN,zh;q=0.9")

    private fun api(url: HttpUrl) = get(url).header("Origin", portal.toString().trimEnd('/'))
        .header("Referer", portal.resolve("login").toString())
        .header("Accept", "application/json, text/plain, */*")
        .header("sid-language", "zh_CN")
        .header("X-Requested-With", "XMLHttpRequest")
        .header("Csrf-Key", csrfKey).header("Csrf-Value", csrfValue).header("Device-Id", device)

    private fun request(req: Request): Response = try {
        connection.client.newCall(req).execute()
    } catch (_: IOException) { throw IOException("无法连接学校或安全验证未通过，请检查网络") }

    private fun text(response: Response): String = response.limitedBytes(2L * 1024 * 1024)
        .toString(response.body?.contentType()?.charset(Charsets.UTF_8) ?: Charsets.UTF_8)

    private fun field(doc: Document, id: String): String = doc.getElementById(id)?.let {
        it.attr("value").ifBlank { it.text() }
    }.orEmpty()

    fun start(secret: CharArray): LoginStep {
        password = secret.copyOf()
        var url = loginUrl
        for (hop in 0..8) {
            request(get(url).build()).use { response ->
                if (response.isRedirect) {
                    url = safeLocation(response, portalOnly = true)
                } else {
                    if (!response.isSuccessful) throw IOException("无法打开学校登录页（${response.code}）")
                    val doc = Jsoup.parse(text(response))
                    flow = field(doc, "login-page-flowkey")
                    key = field(doc, "login-croypto")
                    if (flow.isBlank() || key.isBlank()) throw IOException("学校登录页面已变更，缺少认证参数")
                    return postPassword("")
                }
            }
        }
        throw IOException("学校登录跳转次数过多")
    }

    fun submitCaptcha(code: String): LoginStep {
        check(phase == Phase.PASSWORD_IMAGE) { "当前未要求密码图形验证码" }
        require(code.isNotBlank() && code.length <= 32) { "请输入图形验证码" }
        return postPassword(code.trim())
    }

    private fun postPassword(captcha: String): LoginStep {
        val body = FormBody.Builder().add("type", "UsernamePassword").add("_eventId", "submit")
            .add("username", connection.account).add("password", encrypt(password)).add("croypto", key)
            .add("execution", flow).add("captcha_code", captcha)
            .add("captcha_payload", encrypt(charArrayOf('{','}'))).add("geolocation", "").build()
        return handleSubmission(get(loginUrl).header("Referer", loginUrl.toString()).post(body).build())
    }

    private fun encrypt(chars: CharArray): String {
        val raw = Base64.getDecoder().decode(key)
        val encoded = Charsets.UTF_8.encode(CharBuffer.wrap(chars))
        val bytes = ByteArray(encoded.remaining()).also { encoded.get(it) }
        try {
            val cipher = Cipher.getInstance("AES/ECB/PKCS5Padding")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(raw, "AES"))
            return Base64.getEncoder().encodeToString(cipher.doFinal(bytes))
        } finally {
            raw.fill(0); bytes.fill(0)
            if (encoded.hasArray()) encoded.array().fill(0)
        }
    }

    private fun handleSubmission(req: Request): LoginStep {
        request(req).use { r ->
            if (r.code in setOf(301, 302, 303)) return finishTicket(safeLocation(r))
            if (!r.isSuccessful) throw IOException("学校未接受本次登录（${r.code}）")
            val doc = Jsoup.parse(text(r))
            field(doc, "login-page-flowkey").ifBlank { doc.selectFirst("input[name=execution]")?.attr("value").orEmpty() }
                .takeIf(String::isNotBlank)?.let { flow = it }
            field(doc, "login-croypto").takeIf(String::isNotBlank)?.let { key = it }
            val sms = field(doc, "sso-second").equals("true", true) &&
                field(doc, "current-login-type").let { it.isEmpty() || it.equals("smsLogin", true) }
            if (sms || doc.getElementById("smsNoPhoneloginForm") != null || doc.text().contains("二次身份验证")) {
                if (phase == Phase.SMS_CODE) throw IOException("短信验证码未通过，请重新输入")
                password.fill('\u0000'); password = CharArray(0)
                val digits = field(doc, "phone-number").filter(Char::isDigit)
                phoneHint = if (digits.length >= 4) "尾号 " + digits.takeLast(4) else "学校绑定手机"
                phase = Phase.SMS_IMAGE
                return refreshCaptcha()
            }
            val error = field(doc, "login-error-code")
            if (error == "1320007" || field(doc, "captcha-url").isNotBlank() || field(doc, "recaptchaVendor") == "system") {
                phase = Phase.PASSWORD_IMAGE
                return refreshCaptcha()
            }
            phase = Phase.DONE
            throw IOException(when (error) {
                "1030027", "1030031" -> "学校未接受账号或密码"
                "1030028" -> "学校提示该账号已锁定"
                else -> "学校未确认登录，可能需要在官方入口完成其他验证"
            })
        }
    }

    fun refreshCaptcha(): LoginStep {
        val secondary = phase == Phase.SMS_IMAGE || phase == Phase.SMS_CODE
        check(secondary || phase == Phase.PASSWORD_IMAGE) { "当前没有图形验证码" }
        val imageRequest = if (secondary) {
            val path = "/sso-extend/protected/api/aggregate/sms/publicNoToken/generate"
            val body = JSONObject().put("phone", connection.account).put("type", "DEFAULT")
            api(portal.resolve(path)!!).post(body.toString().toRequestBody(json)).build()
        } else get(portal.resolve("/api/captcha/generate/DEFAULT")!!).build()
        val img = request(imageRequest).use { r ->
            if (!r.isSuccessful) throw IOException("无法取得学校验证码")
            val bytes = r.limitedBytes(2L * 1024 * 1024)
            val image = bytes.size >= 8 && (bytes.take(3) == listOf(0xff.toByte(),0xd8.toByte(),0xff.toByte())
                || bytes.take(4) == listOf(0x89.toByte(),0x50.toByte(),0x4e.toByte(),0x47.toByte())
                || String(bytes, 0, 3, Charsets.US_ASCII) == "GIF")
            if (!image) throw IOException("学校返回的验证码格式无法识别")
            bytes
        }
        if (secondary) phase = Phase.SMS_IMAGE
        return if (secondary) LoginStep.SmsCaptcha(img, phoneHint) else LoginStep.PasswordCaptcha(img)
    }

    fun sendSms(captcha: String): LoginStep {
        check(phase == Phase.SMS_IMAGE) { "请先取得短信图形验证码" }
        require(captcha.isNotBlank() && captcha.length <= 32) { "请输入图形验证码" }
        val url = portal.resolve("/sso-extend/protected/api/aggregate/sms/publicNoToken/sendCheckCaptcha/DEFAULT/")!!
            .newBuilder().addPathSegment(captcha.trim()).addPathSegment(connection.account).addPathSegment("0008").build()
        request(api(url).build()).use { r ->
            val obj = if (r.isSuccessful) runCatching { JSONObject(text(r)) }.getOrNull() else null
            if (obj == null || (!obj.optBoolean("result") && obj.optInt("code", -1) != 200))
                throw IOException(when (obj?.optInt("code")) {
                    2180000, 1320009 -> "学校未接受图形验证码，请刷新后重试"
                    13001016, 13002022 -> "请遵守学校短信发送间隔，稍后重试"
                    else -> "学校未确认发送短信"
                })
        }
        phase = Phase.SMS_CODE
        return LoginStep.SmsCode(phoneHint)
    }

    fun submitSms(code: String): LoginStep {
        check(phase == Phase.SMS_CODE) { "请先发送短信验证码" }
        require(code.matches(Regex("[0-9]{4,10}"))) { "请输入短信验证码" }
        val body = JSONObject().put("phone", connection.account).put("token", code)
            .put("delete", false).put("trustDevice", false)
        val verify = api(portal.resolve("/linkid/protected/api/aggregate/sms/verify")!!)
            .post(body.toString().toRequestBody(json)).build()
        request(verify).use { r ->
            if (!r.isSuccessful || runCatching { JSONObject(text(r)).optInt("code") }.getOrNull() != 200)
                throw IOException("学校未接受短信验证码，请检查后重试")
        }
        val form = FormBody.Builder().add("username", connection.account).add("password", code)
            .add("type", "smsLogin").add("_eventId", "submit").add("execution", flow)
            .add("captcha_code", "").add("geolocation", "").add("trustDevice","false").build()
        return handleSubmission(get(loginUrl).header("Referer", loginUrl.toString()).post(form).build())
    }

    private fun safeLocation(response: Response, portalOnly: Boolean = false): HttpUrl {
        val url = response.header("Location")?.let(response.request.url::resolve)
        if (url == null || !url.isHttps || url.port != 443 || url.username.isNotEmpty() || url.password.isNotEmpty() ||
            (url.host != portal.host && (portalOnly || url.host != teaching.host))) throw IOException("学校跳转超出认证域名")
        return url
    }

    private fun finishTicket(first: HttpUrl): LoginStep {
        var url = first
        repeat(12) {
            request(get(url).build()).use { r ->
                if (r.isRedirect) url = safeLocation(r)
                else {
                    val doc = text(r)
                    val valid = r.isSuccessful && url.host == teaching.host &&
                        url.encodedPath.endsWith("/xtgl/index_initMenu.html") &&
                        !doc.contains("login_slogin") && !doc.contains("用户登录") &&
                        connection.jar.loadForRequest(teaching.resolve("/jwglxt/")!!).any { it.domain == teaching.host }
                    if (!valid) throw IOException("教务系统未确认登录，请重新登录")
                    phase = Phase.DONE
                    return LoginStep.SignedIn(connection.account)
                }
            }
        }
        throw IOException("学校登录跳转次数过多")
    }

    fun forgetFields() { password.fill('\u0000'); password = CharArray(0); key = ""; flow = ""; phase = Phase.DONE }
    private companion object { val json = "application/json;charset=UTF-8".toMediaType() }
}
