package one.buct.desktop.campus

import com.buct.one.data.source.jwnotice.JwNoticeParser
import com.buct.one.data.source.mail.MailParser
import com.buct.one.data.source.portal.PortalParser
import com.buct.one.data.source.theol.TheolParser
import com.buct.one.data.source.tygl.TyglParser
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import java.io.OutputStream
import java.security.MessageDigest
import java.time.LocalDate
import java.time.ZoneId
import java.util.HexFormat

private const val TASK_ORIGIN = "https://course.buct.edu.cn"
private const val TASK_HOME = "/meol/jpk/course/layout/newpage/index.jsp"
private const val TASK_VIEW = "/meol/common/hw/student/hwtask.view.jsp"
private val taskGroup = Regex("(homework|test)-([1-9][0-9]{0,18})")
private val taskNumber = Regex("[1-9][0-9]{0,18}")

/** Revalidate the account-scoped row against its selected course before passing a URL to the browser. */
internal fun schoolHomeworkBrowserPage(row: CampusRow, courseKey: String): java.net.URI? {
    val (kind, course) = taskGroup.matchEntire(courseKey)?.destructured ?: return null
    val homework = row.id.substringAfter(':', "")
    val individual = kind == "homework" && taskNumber.matches(homework) && row.id == "$courseKey:$homework"
    if (row.id.isNotEmpty() && row.id != courseKey && !individual) return null
    val paths = buildList {
        add("$TASK_HOME?courseId=$course")
        if (individual) add("$TASK_VIEW?hwtid=$homework")
    }
    val path = paths.firstOrNull { row.officialUrl == "$TASK_ORIGIN$it" || row.officialUrl == "$TASK_ORIGIN:443$it" }
    return path?.let { java.net.URI.create("$TASK_ORIGIN$it") }
}

class LiveCampusProvider(client: OkHttpClient) : CampusProvider {
    private val http = CampusTransport(client)
    private val card = CardActivity(client)
    private val network = CampusTransport(client.newBuilder().cookieJar(okhttp3.CookieJar.NO_COOKIES).build())
    private val courseLock = Any()
    override fun loginCard(account: String, password: CharArray) = card.login(account, password)
    override fun list(module: CampusModule): List<CampusRow> = when (module) {
        CampusModule.COURSES, CampusModule.TASKS -> synchronized(courseLock) { courses(module) }
        CampusModule.MAIL -> inbox()
        CampusModule.NOTICES -> notices()
        CampusModule.LIBRARY, CampusModule.CALENDAR -> portal(module)
        CampusModule.SPORTS, CampusModule.FITNESS -> sports(module)
        CampusModule.SECOND_CLASS -> secondClass(http)
        CampusModule.PRACTICE -> practice(http)
        CampusModule.CARD -> card.transactions()
        CampusModule.ELECTRICITY -> throw CampusUnavailable("电费查询需要学校核准的网关和宿舍绑定授权。现有第三方网关无法确认绑定，暂不能同步")
        CampusModule.NETWORK_FEES -> networkStatus(network)
        CampusModule.NEWS -> portalNews(http)
        CampusModule.WEBVPN -> listOf(http.webVpnStatus(), webVpnBrowserEntry())
    }

    override fun detail(module: CampusModule, id: String): List<CampusRow> = when (module) {
        CampusModule.COURSES -> synchronized(courseLock) { courseItems(id).map { it.row } }
        CampusModule.TASKS -> synchronized(courseLock) { taskDetail(id) }
        CampusModule.MAIL -> mailDetail(id)
        CampusModule.NEWS -> listOf(portalNewsDetail(http, id))
        else -> super.detail(module, id)
    }

    private fun courses(module: CampusModule): List<CampusRow> {
        http.openSession("https://$COURSE/meol/homepage/common/sso_login.jsp", setOf(COURSE))
        val tasks = module == CampusModule.TASKS
        val path = if (tasks) "interaction_reminder_v8.jsp" else "course_list.jsp"
        val page = http.get("https://$COURSE/meol/welcomepage/student/$path", setOf(COURSE))
        if (TheolParser.isPermissionDeniedOrExpired(page.text)) expired()
        val rows = if (tasks) {
            val (homework, tests) = TheolParser.parsePendingCourses(page.text)
            (homework + tests).filter { it.lid.matches(Regex("[1-9][0-9]{0,18}")) }.map {
                CampusRow(it.courseName, if (it.type == "homework") "有待提交作业" else "有待完成测验", id = "${it.type}-${it.lid}",
                    officialUrl = "https://$COURSE/meol/jpk/course/layout/newpage/index.jsp?courseId=${it.lid}")
            }
        } else {
            TheolParser.parseCatalogCourses(page.text, page.url.toString()).map { CampusRow(it.courseName, "在线课程", it.lid) }
        }
        if (rows.isEmpty()) requireKnownEmpty(page.text, if (tasks) TASK_EMPTY else COURSE_EMPTY)
        return rows
    }

    private fun taskDetail(key: String): List<CampusRow> {
        val match = taskGroup.matchEntire(key) ?: throw CampusUnavailable("无效的课程标识")
        val (kind, id) = match.destructured
        val hosts = setOf(COURSE)
        val home = "https://$COURSE/meol/jpk/course/layout/newpage/index.jsp?courseId=$id"
        http.openSession("https://$COURSE/meol/homepage/common/sso_login.jsp", hosts)
        if (kind == "homework") {
            val reminder = http.get("https://$COURSE/meol/welcomepage/student/interaction_reminder_v8.jsp", hosts)
            if (TheolParser.isPermissionDeniedOrExpired(reminder.text)) expired()
            if (TheolParser.parsePendingCourses(reminder.text).first.none { it.lid == id }) {
                return listOf(CampusRow("打开学校课程首页", "当前账号的学校待办清单未列出该课程的作业", id = key, officialUrl = home))
            }
        }
        val course = http.get(home, hosts)
        if (TheolParser.isPermissionDeniedOrExpired(course.text)) expired()
        if (kind == "test") {
            val page = http.get(TheolParser.buildTestListUrl(id), hosts)
            if (TheolParser.isPermissionDeniedOrExpired(page.text)) expired()
            val items = TheolParser.parseTestList(page.text, id, "")
            if (items.isEmpty()) requireKnownEmpty(page.text, TASK_EMPTY + "暂无测验")
            return items.map { CampusRow(it.title, listOf(it.status, it.endTime).filter(String::isNotBlank).joinToString(" · "), officialUrl = home) }
        }
        val target = "https://$COURSE/meol/common/hw/student/hwtask.jsp?tagbug=client&strStyle=new03"
        val page = http.execute(Request.Builder().url(target).header("Referer", home).build(), hosts)
        if (TheolParser.isPermissionDeniedOrExpired(page.text)) expired()
        val doc = Jsoup.parse(page.text, page.url.toString())
        val items = TheolParser.parseHomeworkPage(doc, target, id, "", System.currentTimeMillis())
        if (items.isEmpty()) requireKnownEmpty(page.text, TASK_EMPTY + "暂无数据")
        // The Android parser can synthesize a detail URL or upgrade HTTP. Only use links present on the HTTPS page.
        val listUri = java.net.URI.create(target)
        val listed = doc.select("table.valuelist a[href]:not([disabled])").asSequence()
            .filterNot { it.attr("aria-disabled").equals("true", true) || it.className().contains("disabled", true) }
            .mapNotNull { runCatching { listUri.resolve(it.attr("href")).toASCIIString() }.getOrNull() }
            .toHashSet()
        return items.map { item ->
            val info = listOf(item.status, item.deadline).filter(String::isNotBlank).joinToString(" · ")
            val fallback = CampusRow(item.title, info, id = key, officialUrl = home)
            if (item.lid != id || !taskNumber.matches(item.hwtid)) return@map fallback
            val row = fallback.copy(id = "$key:${item.hwtid}")
            val candidates = listOfNotNull(item.submitHref.takeIf { item.canSubmit }, item.detailHref)
            val individual = candidates.asSequence().filter { it in listed }.mapNotNull { href ->
                schoolHomeworkBrowserPage(row.copy(officialUrl = href), key)
            }.firstOrNull { it.rawPath == TASK_VIEW }
            if (individual == null) fallback else row.copy(officialUrl = individual.toASCIIString())
        }
    }

    private data class CourseItem(val row: CampusRow, val link: HttpUrl? = null, val referer: HttpUrl? = null)

    private fun courseItems(detailId: String): List<CourseItem> {
        val trail = detailId.split(':')
        require(trail.size in 1..9 && trail.drop(1).all { it.matches(Regex("[0-9a-f]{32}")) } && trail.distinct().size == trail.size)
        val id = trail.first()
        require(id.matches(Regex("[1-9][0-9]{0,18}")))
        http.openSession("https://$COURSE/meol/homepage/common/sso_login.jsp", setOf(COURSE))
        val page = http.get("https://$COURSE/meol/jpk/course/layout/newpage/index.jsp?courseId=$id", setOf(COURSE))
        if (TheolParser.isPermissionDeniedOrExpired(page.text)) expired()
        val doc = Jsoup.parse(page.text, page.url.toString())
        val units = TheolParser.parseCourseUnits(page.text, page.url.toString()).map { CourseItem(CampusRow(it.title, "课程单元")) }
        val entries = TheolParser.discoverResourceEntryUrls(doc, page.url.toString()).mapNotNull {
            runCatching { it.toHttpUrl() }.getOrNull()
        }.filter { validResourcePage(it, id) }.distinct().take(3)
        var parent = id
        var items = entries.flatMap { listResources(it, id, parent) }.distinctBy { it.link }
        if (trail.size == 1) {
            if (units.isEmpty() && items.isEmpty() && doc.selectFirst("#menu") == null) throw CampusUnavailable("未识别这门课程的教学栏目")
            return units + items
        }
        for (token in trail.drop(1)) {
            parent += ":$token"
            val folder = items.firstOrNull { it.row.id == parent }?.link ?: throw CampusUnavailable("目录已变更，或不在当前课程授权范围内")
            items = listResources(folder, id, parent)
        }
        return items
    }

    private fun listResources(entry: HttpUrl, course: String, parent: String): List<CourseItem> {
        val page = resourcePage(entry, course)
        val trail = parent.split(':')
        return TheolParser.parseResourceList(page.text, page.url.toString(), course, "").items.mapNotNull { item ->
            val link = runCatching { item.url.toHttpUrl() }.getOrNull() ?: return@mapNotNull null
            if (item.isFolder && !validResourcePage(link, course)) return@mapNotNull null
            if (!item.isFolder && !validCourseFile(link, course)) return@mapNotNull null
            val hash = MessageDigest.getInstance("SHA-256").digest(link.toString().toByteArray())
            val token = HexFormat.of().formatHex(hash, 0, 16)
            if (token in trail) return@mapNotNull null
            val description = listOf(if (item.isFolder) "目录" else "课程文件", item.sizeText, item.updatedAt)
                .filter(String::isNotBlank).joinToString(" · ")
            val row = if (item.isFolder) {
                if (trail.size >= 9) CampusRow(item.name, "目录 · 已达展开深度限制")
                else CampusRow(item.name, description, id = "$parent:$token")
            } else {
                val ext = item.fileExt.takeIf { it.matches(Regex("[a-zA-Z0-9]{1,7}")) }
                val suggested = if (ext != null && !item.name.endsWith(".$ext", true)) "${item.name}.$ext" else item.name
                CampusRow(item.name, description, attachmentPart = token, suggestedFileName = safeFilename(suggested))
            }
            CourseItem(row, link, page.url)
        }
    }

    override fun courseResource(parent: String, id: String, output: OutputStream, progress: (Long, Long?) -> Unit) {
        synchronized(courseLock) {
            val item = courseItems(parent).firstOrNull { it.row.attachmentPart == id && id.isNotEmpty() }
                ?: throw CampusUnavailable("文件已变更，或不在当前课程目录内")
            http.downloadCourse(checkNotNull(item.link), checkNotNull(item.referer), output, progress)
        }
    }

    private fun resourcePage(entry: HttpUrl, course: String): CampusResponse {
        var next = entry
        repeat(5) {
            val result = http.execute(Request.Builder().url(next).build(), setOf(COURSE),
                authNavigation = true, htmlRedirects = false, allowedPath = { validResourcePage(it, course) })
            if (TheolParser.isPermissionDeniedOrExpired(result.text)) expired()
            val redirect = TheolParser.extractResourceRedirectUrl(Jsoup.parse(result.text, result.url.toString()), result.url.toString())
                ?.let { runCatching { it.toHttpUrl() }.getOrNull() }?.takeIf { validResourcePage(it, course) }
            if (redirect == null || redirect == next) return result
            next = redirect
        }
        throw CampusUnavailable("课程资源页面跳转次数过多")
    }

    private fun mailSid(): String {
        val service = "https://mailuser.buct.edu.cn/buct/api/login"
        val mailHost = "mailh.qiye.163.com"
        val bridge = http.openSession(http.cas(service), setOf("mailuser.buct.edu.cn", mailHost)) {
            it.host == mailHost && !it.queryParameter("sid").isNullOrBlank()
        }
        return bridge.url.queryParameter("sid")?.takeIf { bridge.url.host == mailHost && it.isNotBlank() } ?: expired()
    }

    private fun mailRpc(operation: String, payload: JSONObject): String {
        val mailHost = "mailh.qiye.163.com"
        val sid = mailSid()
        val uri = "https://$mailHost/js6/s".toHttpUrl().newBuilder()
            .addQueryParameter("_host", mailHost).addQueryParameter("func", operation).addQueryParameter("sid", sid)
            .addQueryParameter("p", "web").addQueryParameter("_appName", "sirius-web").addQueryParameter("_version", "1.67.0")
        if (operation == "mbox:readMessage") uri.addQueryParameter("l", "read").addQueryParameter("supportTNEF", "true")
        val req = Request.Builder().url(uri.build()).header("Origin", "https://$mailHost")
            .header("Referer", "https://$mailHost/static/sirius-web/").header("Accept", "application/json")
            .post(payload.toString().toRequestBody(JSON_TYPE)).build()
        val raw = http.execute(req, setOf(mailHost)).text
        val (ok, code) = MailParser.checkRpcCode(raw)
        if (!ok) {
            if (MailParser.isSessionErrorCode(code)) expired()
            throw CampusUnavailable("校园邮箱未能返回所请求的数据")
        }
        return raw
    }

    private fun inbox(): List<CampusRow> {
        val payload = JSONObject().put("fid", 1).put("start", 0).put("limit", 30).put("summaryWindowSize", 30)
            .put("order", "date").put("desc", true).put("returnTotal", true).put("returnTid", true)
            .put("returnTag", true).put("returnAttachments", true).put("skipLockedFolders", false).put("filter", JSONObject())
        val raw = mailRpc("mbox:listMessages", payload)
        val count = JSONObject(raw).getJSONArray("var").length()
        val messages = MailParser.parseMessageList(raw).messages
        require(count == 0 || messages.isNotEmpty())
        return messages.map {
            CampusRow(it.subject, listOf(if (it.isRead) "已读" else "未读", it.fromName, it.sentDate).filter(String::isNotBlank).joinToString(" · "), it.id)
        }
    }

    private fun mailDetail(id: String): List<CampusRow> {
        val payload = JSONObject().put("id", id).put("level", 32).put("mode", "html").put("markRead", false)
            .put("returnHeaders", JSONObject().put("Resent-From", "A").put("Sender", "A"))
        val detail = MailParser.parseMessageDetail(id, mailRpc("mbox:readMessage", payload), System.currentTimeMillis())
        val body = detail.textContent.ifBlank { Jsoup.parse(detail.htmlContent).text() }
        return listOf(CampusRow(detail.subject, body)) + detail.attachments.map { file ->
            val name = safeFilename(file.filename)
            CampusRow(name, "附件 · ${file.sizeBytes} 字节", attachmentPart = file.partId, suggestedFileName = name)
        }
    }

    override fun setMailRead(id: String, read: Boolean) {
        val payload = JSONObject().put("ids", JSONArray().put(id))
            .put("attrs", JSONObject().put("flags", JSONObject().put("read", read)))
        mailRpc("mbox:updateMessageInfos", payload)
    }

    override fun attachment(id: String, part: String, output: OutputStream, progress: (Long, Long?) -> Unit) {
        val url = "https://mailh.qiye.163.com/js6/s".toHttpUrl().newBuilder()
            .addQueryParameter("_host", "mailh.qiye.163.com").addQueryParameter("func", "mbox:getMessageData")
            .addQueryParameter("sid", mailSid()).addQueryParameter("mode", "download").addQueryParameter("part", part)
            .addQueryParameter("mid", id).addQueryParameter("_appName", "sirius-web").addQueryParameter("trigger_type", "user_click").build()
        http.downloadMail(url, output, progress)
    }

    private fun notices(): List<CampusRow> {
        val base = "https://jwglxt.buct.edu.cn"
        val hosts = setOf("jwglxt.buct.edu.cn")
        http.openSession(http.cas("$base/sso/jziotlogin"), hosts)
        val form = FormBody.Builder().add("flag", "1").add("queryModel.showCount", "30").add("queryModel.currentPage", "1")
            .add("queryModel.sortName", "cjsj").add("queryModel.sortOrder", "desc").add("time", "0").build()
        val req = Request.Builder().url("$base/jwglxt/xtgl/index_cxDbsy.html?doType=query")
            .header("Referer", "$base/jwglxt/xtgl/index_initMenu.html").header("Origin", base)
            .header("X-Requested-With", "XMLHttpRequest").post(form).build()
        val raw = http.execute(req, hosts).text
        val count = JSONObject(raw).getJSONArray("items").length()
        val reminders = JwNoticeParser.parseRemindersPage(raw).second
        require(count == 0 || reminders.isNotEmpty())
        return reminders.map { CampusRow(it.title, listOf(it.createdAt, Jsoup.parse(it.content).text()).filter(String::isNotBlank).joinToString(" · ")) }
    }

    private fun portal(module: CampusModule): List<CampusRow> {
        val base = "https://i.buct.edu.cn"
        val hosts = setOf("i.buct.edu.cn")
        http.openSession("$base/", hosts)
        if (module == CampusModule.LIBRARY) {
            val raw = http.get("$base/_web/fusionportal/getYktOrBook.jsp?page=1&rows=50&type=book&_p=$PORTAL_CTX", hosts).text
            val data = JSONObject(raw).getJSONObject("data")
            val count = data.optJSONArray("list")?.length() ?: data.getInt("count").also { require(it == 0) }
            val books = PortalParser.parseBorrowedBooks(raw).books
            require(count == 0 || books.isNotEmpty())
            return books.map { CampusRow(it.title, "借阅 ${it.borrowDate} · 到期 ${it.dueDate}") }
        }
        val date = LocalDate.now(ZoneId.of("Asia/Shanghai"))
        val raw = http.get("$base/_web/fusionportal/getJxz.jsp?currentDate=$date&_p=$PORTAL_CTX", hosts).text
        val count = JSONObject(raw).getJSONObject("data").getJSONArray("retStr").length()
        val calendar = PortalParser.parseJxzResponse(raw)
        require(count == 0 || calendar.terms.isNotEmpty())
        return calendar.terms.map { CampusRow("${it.academicYear} 学年 · 第 ${it.semester} 学期",
            "${it.beginDate} — ${it.endDate}" + if (it.isCurrent && calendar.currentTeachingWeek > 0) " · 第 ${calendar.currentTeachingWeek} 周" else "") }
    }

    private fun sports(module: CampusModule): List<CampusRow> {
        val host = "tygl.buct.edu.cn"
        val hosts = setOf(host)
        http.openSession("https://$host/", hosts)
        val pe = module == CampusModule.SPORTS
        val title = if (pe) "stu_pe_score" else "stu_ht_score"
        val html = http.get("https://$host/main.php?module=stu&title=$title", hosts).text
        if (!TyglParser.isAuthenticatedPage(html)) expired()
        if (pe) {
            if (Jsoup.parse(html).selectFirst("table#searchtermresults") == null) throw CampusUnavailable("未识别体育成绩表")
            return TyglParser.parsePeScorePage(html).map {
                CampusRow(it.courseName, listOf(it.academicYear, it.term, it.actualScore, it.termScore, it.statusMessage).filter(String::isNotBlank).joinToString(" · "))
            }
        }
        val report = TyglParser.parseFitnessPage(html).second ?: run { requireKnownEmpty(html, listOf("暂无", "暂无数据")); return emptyList() }
        return listOf(CampusRow(report.yearLabel.ifBlank { "体测总评" }, listOf(report.totalScoreText, report.level).filter(String::isNotBlank).joinToString(" · "))) +
            report.items.map { CampusRow(it.name, listOf(it.rawResult, it.scoreText, it.level).filter(String::isNotBlank).joinToString(" · ")) }
    }

    companion object {
        internal val JSON_TYPE = "application/json; charset=utf-8".toMediaType()
        private const val COURSE = "course.buct.edu.cn"
        private const val PORTAL_CTX = "YXM9MiZ0PTYmZD0xMTYmcD0xJmY9MzAmbT1OJg__"
        private val TASK_EMPTY = listOf("暂无待办", "暂无待提交", "没有待提交", "暂无待完成", "没有待完成", "暂无作业", "0门课程", "0 门课程")
        private val COURSE_EMPTY = listOf("暂无课程", "没有课程", "无课程", "暂无数据")
        private val RESOURCE_PATHS = setOf("/meol/common/script/listview.jsp", "/meol/common/script/courseresource.jsp",
            "/meol/jpk/course/course_column_preview_transfer.jsp", "/meol/jpk/course/colurlstuview.do")
        private val RESOURCE_PARAMS = setOf("folderid", "lid", "groupid", "columnid", "courseid", "tagbug", "strstyle", "acttype", "page", "menuid")
        private fun courseLink(url: HttpUrl, course: String) = url.host == COURSE && url.isHttps && url.port == 443 &&
            url.username.isEmpty() && url.password.isEmpty() &&
            url.queryParameterNames.filter { it.equals("lid", true) || it.equals("courseId", true) }
                .all { url.queryParameterValues(it).all { value -> value == course } }
        private fun validResourcePage(url: HttpUrl, course: String) = courseLink(url, course) && url.encodedPath.lowercase() in RESOURCE_PATHS &&
            url.queryParameterNames.all { it.lowercase() in RESOURCE_PARAMS } &&
            url.queryParameterNames.filter { it.equals("acttype", true) }.all { url.queryParameterValues(it).all { value -> value == "enter" } }
        private fun validCourseFile(url: HttpUrl, course: String) = courseLink(url, course) &&
            url.encodedPath == "/meol/common/script/download.jsp" &&
            url.queryParameterNames.all { it in setOf("fileid", "resid", "lid") } &&
            url.queryParameterNames.any { it == "fileid" || it == "resid" } &&
            (0 until url.querySize).all { url.queryParameterValue(it)?.matches(Regex("[0-9]{1,19}")) == true }
        private fun safeFilename(raw: String): String {
            val leaf = raw.replace(92.toChar(), '/').substringAfterLast('/').take(120)
                .map { if (it.code < 32 || it in "<>:\"|?*") '_' else it }.joinToString("").trim(' ', '.')
            val reserved = Regex("(?i)(CON|PRN|AUX|NUL|COM[1-9]|LPT[1-9])")
            return if (leaf.isBlank() || reserved.matches(leaf.substringBefore('.'))) "attachment.bin" else leaf
        }
        private fun expired(): Nothing = throw CampusUnavailable("学校业务会话已过期，请重新登录")
        private fun requireKnownEmpty(html: String, markers: List<String>) {
            if (markers.none(Jsoup.parse(html).text()::contains)) throw CampusUnavailable("学校返回的页面结构无法识别，保留上次数据")
        }
    }
}
