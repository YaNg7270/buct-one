package com.buct.course.academic

import okhttp3.HttpUrl
import org.jsoup.Jsoup

internal sealed interface LegacyProfileResult {
    class Verified(val name: String, val id: String) : LegacyProfileResult
    class NeedsMenu(val name: String) : LegacyProfileResult
    class Rejected(val message: String) : LegacyProfileResult
}

internal fun validLegacyProfileOrigin(schoolId: String, url: HttpUrl): Boolean =
    url.username.isEmpty() && url.password.isEmpty() && url.fragment == null &&
        (schoolId != "buct" || (url.isHttps && url.host == "jwglxt.buct.edu.cn" && url.port == 443))

internal fun validateLegacyProfile(
    expectedUrl: HttpUrl, actualUrl: HttpUrl, status: Int, redirected: Boolean, html: String,
    expectedId: String, priorName: String? = null
): LegacyProfileResult {
    if (status !in 200..299) return LegacyProfileResult.Rejected("教务资料页返回 HTTP $status，请重新验证")
    if (redirected || actualUrl.scheme != expectedUrl.scheme || actualUrl.host != expectedUrl.host ||
        actualUrl.port != expectedUrl.port || actualUrl.encodedPath != expectedUrl.encodedPath ||
        actualUrl.username.isNotEmpty() || actualUrl.password.isNotEmpty() || actualUrl.fragment != null) {
        return LegacyProfileResult.Rejected("教务资料页发生跳转，请重新登录")
    }

    val doc = Jsoup.parse(html)
    doc.select("template,noscript,pre,code").remove()
    val immediateRedirect = Regex("""(?i)^\s*(?:(?:window|top|parent|self|document)\.)?location(?:\.href\s*=|\s*=|\.(?:replace|assign)\s*\()""")
    val redirects = doc.select("script").any { immediateRedirect.containsMatchIn(it.data()) }
    doc.select("script,style").remove()
    if (redirects || AcademicHtml.isLoginPage(doc.html()) || doc.selectFirst(
            "meta[http-equiv=refresh],form[action*=login_slogin],form[action$=/login],form#fm1,#login-page-flowkey"
        ) != null) return LegacyProfileResult.Rejected("教务系统要求重新登录")

    val parsed = parseName(doc)
    val name = parsed.first.ifBlank {
        doc.selectFirst("span[name=xm],div[name=xm],.student-name")?.text()?.trim().orEmpty()
    }
    val ids = doc.select("input[name=xh],input[name=studentId],#studentId,#sessionUserKey,span[name=xh],div[name=xh],.student-id,#xh,.user-id")
        .map { it.attr("value").ifBlank { it.text() }.trim() }
        .plus(parsed.second).filter(String::isNotBlank).distinct()
    if (ids.size > 1 || (expectedId.isNotBlank() && ids.isNotEmpty() && ids.singleOrNull() != expectedId)) {
        return LegacyProfileResult.Rejected("教务资料与本次登录账号不一致")
    }
    val id = ids.singleOrNull().orEmpty()
    if (priorName != null) {
        val sessionId = doc.selectFirst("input#sessionUserKey")?.attr("value")?.trim()
        if (sessionId.isNullOrBlank() || sessionId != id || (name.isNotEmpty() && name != priorName))
            return LegacyProfileResult.Rejected("教务首页未能确认资料所属的账号")
        return LegacyProfileResult.Verified(priorName, id)
    }

    val profileNameField = doc.selectFirst(
        ".index_grxx .media-heading,.index_grxx .user-name,input[name=xm],span[name=xm],div[name=xm],.student-name,[name=studentName],#studentName,#xhxm"
    ) != null || doc.select(".media-heading,.user-name").any { it.text().trim().endsWith("学生") || it.text().trim().endsWith("同学") } ||
        (id.isNotBlank() && doc.selectFirst("input[name=xh],input[name=studentId],.student-id,#xh") != null &&
            doc.selectFirst("h4.media-heading,.user-name") != null) ||
        doc.select(".middletopdwxxtit").any { it.text().replace(" ", "").trimEnd('：', ':') == "学生姓名" } ||
        (id.isNotEmpty() && doc.select(".infoContentTitle,.userInfo,.user-info").any { it.text().contains(id) && it.text().contains(name) })
    if (name.isNotBlank() && profileNameField) {
        if (id.isNotBlank()) return LegacyProfileResult.Verified(name, id)
        // Some customized Zhengfang profiles display only the student's name. Read the same session's menu once.
        return LegacyProfileResult.NeedsMenu(name)
    }
    return LegacyProfileResult.Rejected("未在教务资料页识别到可验证的学生身份")
}
