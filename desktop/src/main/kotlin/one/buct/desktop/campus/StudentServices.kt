package one.buct.desktop.campus

import com.buct.one.data.source.scs.ScsParser
import com.buct.one.data.source.sjcx.SjcxParser
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.security.KeyFactory
import java.security.SecureRandom
import java.security.interfaces.RSAPublicKey
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import java.util.HexFormat
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

internal fun secondClass(http: CampusTransport): List<CampusRow> {
    val apiHost = "eapi.buct.edu.cn"
    val api = "https://$apiHost"
    val target = "scs.buct.edu.cn"
    val service = "https://$target/commonLogin"
    val reply = http.openSession(http.cas(service), setOf(target, "portal.buct.edu.cn")) {
        it.host == target && it.encodedPath == "/commonLogin" && !it.queryParameter("ticket").isNullOrBlank()
    }
    val ticket = reply.url.queryParameter("ticket")?.takeIf { reply.url.host == target } ?: throw CampusUnavailable("未能建立第二课堂会话")
    val login = "$api/sys/casLogin".toHttpUrl().newBuilder().addQueryParameter("ticket", ticket).build()
    fun request() = Request.Builder().header("App-source", "yfdop").header("App-Version", "1.0.0").header("Device-Id", "buct-one-desktop")
    val granted = http.execute(request().url(login).build(), setOf(apiHost)).text
    val token = ScsParser.parseStringDataResponse(granted).takeIf(String::isNotBlank) ?: throw CampusUnavailable("第二课堂未授权")
    val req = request().url("$api/tStudent/getLoginStudentAllScore").header("App-Token", token).build()
    val data = http.execute(req, setOf(apiHost)).text
    JSONObject(data).getJSONArray("data")
    return ScsParser.parseAllTermsScores(data).map { term ->
        val fields = listOf("总评" to term.totalScore, "德" to term.moral, "智" to term.academic,
            "体" to term.physical, "美" to term.aesthetics, "劳" to term.labor)
        CampusRow("${term.yearName} ${term.termName}".trim(), fields.mapNotNull { (label, value) -> value?.let { "$label $it" } }.joinToString(" · "))
    }
}

/** The platform issues a per-login RSA key after CAS. Only the fixed self-service read queries below are exposed. */
internal fun practice(http: CampusTransport): List<CampusRow> {
    val host = "sjcx.buct.edu.cn"
    val base = "https://$host"
    val hosts = setOf(host)
    val landing = http.openSession(http.cas("$base/buct/"), hosts) {
        it.host == host && it.fragment.orEmpty().startsWith("/product/cas?token=")
    }
    val token = landing.url.fragment.orEmpty().substringAfter("?token=", "").substringBefore('&').takeIf(String::isNotBlank)
        ?: throw CampusUnavailable("未能建立实践教学会话")
    fun request() = Request.Builder().header("Authorization", token).header("MenuId", "null")
        .header("Product", "null").header("Random", System.currentTimeMillis().toString())
    val empty = ByteArray(0).toRequestBody(null)
    val grant = request().url("$base/config/sys/login/permissions/cas/login").post(empty).build()
    val key = SjcxParser.parseCasLoginInfo(http.execute(grant, hosts).text).rsaPublicKeyBase64
    val pub = KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(Base64.getMimeDecoder().decode(key))) as RSAPublicKey
    if (pub.modulus.bitLength() < 2048) throw CampusUnavailable("实践教学会话密钥长度不受支持")
    val random = SecureRandom()
    val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"
    val page = JSONObject().put("currentPage", 1).put("pageSize", 100)
    fun read(path: String, setup: Boolean = false): String {
        val nonce = ByteArray(32) { alphabet[random.nextInt(alphabet.length)].code.toByte() }
        val canonical = if (setup) "menuId=9900" else "currentPage=1pageSize=100"
        val request = try {
            val hmac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(nonce, "HmacSHA256")) }
            val signature = HexFormat.of().withUpperCase().formatHex(hmac.doFinal(canonical.toByteArray()))
            val cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding").apply { init(Cipher.ENCRYPT_MODE, pub) }
            request().url("$base$path").header("Xtsign", signature).header("Cnonce", Base64.getEncoder().encodeToString(cipher.doFinal(nonce)))
                .post(if (setup) empty else page.toString().toRequestBody(LiveCampusProvider.JSON_TYPE)).build()
        } finally { nonce.fill(0) }
        val raw = http.execute(request, hosts).text
        val json = JSONObject(raw)
        if (json.optInt("code") != 200) throw CampusUnavailable("实践教学服务未授权或未返回数据")
        if (!setup) json.getJSONObject("data").getJSONArray("list")
        return raw
    }
    read("/config/sys/menu/listStuMenuByProduct?menuId=9900", setup = true)
    val reports = SjcxParser.parseExperimentReports(read("/fteach/teach/report/listStuReportPage"))
    val schedule = SjcxParser.parseExperimentSchedules(read("/fteach/teach/timeTable/listStuTimePage"))
    val scores = SjcxParser.parseExperimentScores(read("/fteach/teach/score/listStuScorePage"))
    return reports.map { CampusRow(it.expName, "实验报告 · ${it.courseName} · ${it.stateLabel}") } +
        schedule.map { CampusRow(it.expName, "实验课表 · ${it.weekDayLabel} ${it.jcText} · ${it.roomName}") } +
        scores.map { CampusRow(it.expName, "实验成绩 · ${it.courseName} · ${it.totalScore}") }
}
