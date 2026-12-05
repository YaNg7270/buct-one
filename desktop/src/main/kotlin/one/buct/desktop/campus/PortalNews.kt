package one.buct.desktop.campus

import com.buct.one.data.model.PortalNewsColumn
import com.buct.one.data.source.portal.PortalParser
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import org.json.JSONObject
import org.jsoup.Jsoup
import java.net.URI
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.HexFormat

const val WEBVPN_LOGIN_URL = "https://w.buct.edu.cn/login"
internal fun webVpnBrowserEntry() = CampusRow("在浏览器打开学校 WebVPN", "使用统一身份认证登录，资源权限由学校分配。浏览器使用自己的登录状态。", officialUrl = WEBVPN_LOGIN_URL)

fun schoolInformationPage(module: CampusModule, row: CampusRow): URI? = when (module) {
    CampusModule.NEWS -> schoolArticleUri(row.officialUrl)
    CampusModule.NETWORK_FEES -> URI.create("https://tree.buct.edu.cn/")
    CampusModule.WEBVPN -> if (row.officialUrl == WEBVPN_LOGIN_URL) URI.create(WEBVPN_LOGIN_URL) else null
    else -> null
}

private fun schoolArticleUri(raw: String): URI? = raw.toHttpUrlOrNull()?.takeIf {
    it.isHttps && it.port == 443 && it.username.isEmpty() && it.password.isEmpty() && it.encodedQuery == null &&
        (it.host == "buct.edu.cn" || it.host.endsWith(".buct.edu.cn")) &&
        it.pathSegments.none { segment -> ';' in segment } &&
        it.encodedPath.substringAfterLast('.').lowercase() in setOf("htm", "html", "psp")
}?.newBuilder()?.fragment(null)?.build()?.toUri()

private val portalHosts = setOf("i.buct.edu.cn", "mnews.buct.edu.cn", "portal.buct.edu.cn", CAS_HOST)
private val portalUpgradeHosts = setOf("i.buct.edu.cn", "mnews.buct.edu.cn")
private val dateFormat = DateTimeFormatter.ofPattern("yyyy-MM-dd").withZone(ZoneId.of("Asia/Shanghai"))

internal fun openInformationPortal(http: CampusTransport) {
    val result = http.openSession("https://i.buct.edu.cn/", portalHosts, upgradeRedirectHosts = portalUpgradeHosts)
    if (result.url.host != "i.buct.edu.cn") throw CampusUnavailable("学校信息门户尚未完成登录，请在校园网或学校 WebVPN 中检查门户访问权限")
}

/** First-page responses can omit a list only when the server explicitly reports zero. */
internal fun verifyFirstPage(data: JSONObject, listKey: String, countKey: String, parsed: Int, label: String) {
    fun invalid(): Nothing = throw CampusUnavailable("${label}返回的数据不完整，请稍后重试或前往学校系统查看")
    val total = if (data.has(countKey)) data.opt(countKey)?.toString()?.toIntOrNull()?.takeIf { it >= 0 } ?: invalid() else null
    val list = data.optJSONArray(listKey)
    if (list == null) {
        if ((data.has(listKey) && !data.isNull(listKey)) || total != 0) invalid()
    } else if ((list.length() == 0 && total != null && total > 0) || (list.length() > 0 && parsed == 0)) {
        invalid()
    }
}

internal fun portalNews(http: CampusTransport): List<CampusRow> {
    openInformationPortal(http)
    return PortalNewsColumn.entries.flatMap { newsColumn(http, it) }
}

internal fun portalNewsDetail(http: CampusTransport, id: String): CampusRow {
    val column = PortalNewsColumn.entries.firstOrNull { id.startsWith(it.columnId + ":") } ?: throw CampusUnavailable("无效的资讯栏目")
    openInformationPortal(http)
    val article = newsColumn(http, column).firstOrNull { it.id == id } ?: throw CampusUnavailable("该资讯已移出栏目最近列表")
    return newsBody(article)
}

internal fun newsBody(row: CampusRow) = CampusRow(row.title, row.articleText, officialUrl = row.officialUrl)

private fun newsColumn(http: CampusTransport, column: PortalNewsColumn): List<CampusRow> {
    val url = "https://mnews.buct.edu.cn/mobile/getPortalArticleList16ByUser.rst?siteId=100000251&columnId=${column.columnId}&pageSize=15&beginIndex=0&scope=0"
    val request = Request.Builder().url(url).header("Accept", "application/json, text/javascript, */*; q=0.01")
        .header("Referer", "https://i.buct.edu.cn/_s2/students_sy/main.psp").build()
    val result = http.campusRead(request) {
        http.execute(request, portalHosts, authNavigation = true, htmlRedirects = false, upgradeRedirectHosts = portalUpgradeHosts)
    }
    if (result.url.host != "mnews.buct.edu.cn") throw CampusUnavailable("校内资讯未返回栏目内容，请检查校园网络与登录状态")
    val raw = result.text
    val start = raw.indexOf('{')
    val end = raw.lastIndexOf('}')
    if (start < 0 || end <= start || raw.trimStart().startsWith("<")) throw CampusUnavailable("校内资讯栏目未返回可识别的数据")
    val data = JSONObject(raw.substring(start, end + 1)).getJSONObject("data")
    val articles = PortalParser.parseNewsArticlesPage(column.columnId, raw).articles
    verifyFirstPage(data, "articles", "count", articles.size, column.label)
    return articles.map { article ->
        val digest = MessageDigest.getInstance("SHA-256").digest(article.id.toByteArray())
        val id = column.columnId + ":" + HexFormat.of().formatHex(digest, 0, 16)
        val date = article.publishTimestampMs.takeIf { it > 0 }?.let { dateFormat.format(Instant.ofEpochMilli(it)) }
        val body = plainText(article.content)
        val summary = plainText(article.summary)
        val text = body.ifBlank { if (summary.isEmpty()) "学校资讯列表未附正文或摘要。" else "校方提供的摘要\n\n$summary" }
        val public = schoolArticleUri(article.publicUrl)?.toString().orEmpty()
        CampusRow(article.title, listOfNotNull(column.label, article.sourceOrg.takeIf(String::isNotBlank), date).joinToString(" · "),
            id = id, officialUrl = public, articleText = text)
    }
}

private fun plainText(raw: String): String {
    if (!raw.contains('<')) return raw.trim()
    val document = Jsoup.parseBodyFragment(raw)
    document.select("script,style,iframe,form,noscript").remove()
    document.select("br").after("\n")
    document.select("p,div,li").forEach { it.appendText("\n") }
    return document.body().wholeText().lines().map(String::trim).filter(String::isNotEmpty).joinToString("\n")
}
