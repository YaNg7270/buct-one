package one.buct.desktop.campus

import com.buct.one.data.source.scs.ScsParser
import com.buct.one.data.source.sjcx.SjcxParser
import com.buct.one.data.source.tygl.TyglParser
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import org.jsoup.Jsoup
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
    val loginRequest = request().url(login).build()
    val granted = http.campusRead(loginRequest) { http.execute(loginRequest, setOf(apiHost)) }.text
    val token = ScsParser.parseStringDataResponse(granted).takeIf(String::isNotBlank) ?: throw CampusUnavailable("第二课堂未授权")
    val req = request().url("$api/tStudent/getLoginStudentAllScore").header("App-Token", token).build()
    return secondClassScores(http.campusRead(req) { http.execute(req, setOf(apiHost)) }.text)
}

internal fun secondClassScores(data: String): List<CampusRow> {
    val years = JSONObject(data).optJSONArray("data") ?: throw CampusUnavailable("第二课堂未返回学年成绩列表")
    for (i in 0 until years.length()) {
        val terms = years.optJSONObject(i)?.optJSONArray("terms") ?: throw CampusUnavailable("第二课堂学年缺少学期成绩")
        for (j in 0 until terms.length()) {
            val term = terms.optJSONObject(j)
            if (term == null || listOf("id", "mc", "totalScore", "studentScore").none { !term.isNull(it) }) {
                throw CampusUnavailable("第二课堂学期成绩格式无法识别")
            }
        }
    }
    return ScsParser.parseAllTermsScores(data).map { term ->
        val fields = listOf("总评" to term.totalScore, "德" to term.moral, "智" to term.academic,
            "体" to term.physical, "美" to term.aesthetics, "劳" to term.labor)
        val scores = fields.mapNotNull { (label, value) -> value?.let { "$label $it" } }
        CampusRow("${term.yearName} ${term.termName}".trim().ifBlank { "学期成绩" }, scores.joinToString(" · ").ifBlank { "学校尚未公布该学期分数" })
    }
}

internal fun sportRows(module: CampusModule, html: String): List<CampusRow> {
    if (!TyglParser.isAuthenticatedPage(html)) throw CampusUnavailable("体育系统没有返回已登录的成绩页面")
    val doc = Jsoup.parse(html)
    if (module == CampusModule.SPORTS) {
        val table = doc.selectFirst("table#searchtermresults") ?: throw CampusUnavailable("未识别体育成绩表")
        val scores = TyglParser.parsePeScorePage(html)
        if (scores.isEmpty()) {
            val hasRows = table.select("tr").any { row ->
                val cells = row.select("td")
                cells.isNotEmpty() && cells.first()?.text() != "学年" && row.text().isNotBlank()
            }
            val emptyText = table.select("td").any { it.text().trim() in sportEmptyText }
            val hasHeader = table.select("tr").any { it.text().contains("学年") && it.text().contains("学期") && it.text().contains("课程") }
            if (!emptyText && (hasRows || !hasHeader)) throw CampusUnavailable("学校体育成绩表没有返回可识别的课程或空表")
        }
        return scores.map { CampusRow(it.courseName, listOf(it.academicYear, it.term, it.actualScore, it.termScore, it.statusMessage).filter(String::isNotBlank).joinToString(" · ")) }
    }
    val record = TyglParser.parseFitnessPage(html).second
    if (record == null) {
        val explicitlyEmpty = doc.select("#mainContent, table.table_bg td").any { it.ownText().trim() in sportEmptyText || it.text().trim() in sportEmptyText }
        if (!explicitlyEmpty) throw CampusUnavailable("学校体测页面没有返回可识别的测评或无记录说明")
        return emptyList()
    }
    return listOf(CampusRow(record.yearLabel.ifBlank { "体测总评" }, listOf(record.totalScoreText, record.level).filter(String::isNotBlank).joinToString(" · "))) +
        record.items.map { CampusRow(it.name, listOf(it.rawResult, it.scoreText, it.level).filter(String::isNotBlank).joinToString(" · ")) }
}

private val sportEmptyText = setOf("暂无", "暂无数据", "暂无成绩", "暂无记录", "无成绩记录", "暂无体育成绩", "暂无体测成绩")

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
        return raw
    }
    read("/config/sys/menu/listStuMenuByProduct?menuId=9900", setup = true)
    val reports = practiceRows(read("/fteach/teach/report/listStuReportPage"), "实验报告", nested = true) { raw ->
        SjcxParser.parseExperimentReports(raw).map { CampusRow(it.expName, "实验报告 · ${it.courseName} · ${it.stateLabel}") }
    }
    val schedule = practiceRows(read("/fteach/teach/timeTable/listStuTimePage"), "实验课表", nested = false) { raw ->
        SjcxParser.parseExperimentSchedules(raw).map { CampusRow(it.expName.ifBlank { it.courseName }, "实验课表 · ${it.weekDayLabel} ${it.jcText} · ${it.roomName}") }
    }
    val scores = practiceRows(read("/fteach/teach/score/listStuScorePage"), "实验成绩", nested = true) { raw ->
        SjcxParser.parseExperimentScores(raw).map { CampusRow(it.expName, "实验成绩 · ${it.courseName} · ${it.totalScore.ifBlank { "暂未公布" }}") }
    }
    return reports + schedule + scores
}

internal fun practiceRows(raw: String, label: String, nested: Boolean, parse: (String) -> List<CampusRow>): List<CampusRow> {
    val data = JSONObject(raw).optJSONObject("data") ?: throw CampusUnavailable("${label}未返回分页数据")
    val list = data.optJSONArray("list") ?: throw CampusUnavailable("${label}未返回明细数组")
    // The report and score APIs count courses, which may each have zero experiments.
    var records = 0
    for (i in 0 until list.length()) {
        val item = list.optJSONObject(i) ?: throw CampusUnavailable("${label}的明细格式不完整")
        records += if (nested) item.optJSONArray("course_exp")?.length() ?: throw CampusUnavailable("${label}缺少课程实验明细") else 1
    }
    val rows = parse(raw)
    verifyFirstPage(data, "list", "total", list.length(), label)
    if (records > 0 && rows.isEmpty()) throw CampusUnavailable("${label}有记录但无法解析，请在学校实践教学平台查看")
    return rows
}
