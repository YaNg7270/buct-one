package one.buct.desktop.campus

import com.buct.one.data.source.jwnotice.JwNoticeParser
import com.buct.one.data.source.mail.MailParser
import com.buct.one.data.source.portal.PortalParser
import com.buct.one.data.source.theol.TheolParser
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
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import java.util.HexFormat

private const val TASK_ORIGIN = "https://course.buct.edu.cn"
private const val THEOL_WELCOME = "$TASK_ORIGIN/meol/welcomepage/student/index.jsp"
private const val THEOL_SSO = "$TASK_ORIGIN/meol/homepage/common/sso_login.jsp"
private const val THEOL_REMINDER = "$TASK_ORIGIN/meol/welcomepage/student/interaction_reminder_v8.jsp"
private const val CAMPUS_BROWSER_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0.0.0 Safari/537.36"
private const val MAIL_HOST = "mailh.qiye.163.com"
private const val MAIL_BRIDGE = "https://mailuser.buct.edu.cn/buct/api/login"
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

class LiveCampusProvider internal constructor(client: OkHttpClient, private val nanoTime: () -> Long) : CampusProvider {
    constructor(client: OkHttpClient) : this(client, System::nanoTime)

    private val http = CampusTransport(client)
    private val card = CardActivity(client)
    private val network = CampusTransport(client.newBuilder().cookieJar(okhttp3.CookieJar.NO_COOKIES).build())
    private val courseLock = Any()
    private val courseCookies = client.cookieJar
    private var resourceContext: CourseResourceContext? = null
    private val mailLock = Any()
    private var activeMailSid: String? = null
    override fun loginCard(account: String, password: CharArray) = card.login(account, password)
    override fun list(module: CampusModule): List<CampusRow> = when (module) {
        CampusModule.COURSES, CampusModule.TASKS -> synchronized(courseLock) { courses(module) }
        CampusModule.MAIL -> inbox()
        CampusModule.NOTICES -> notices()
        CampusModule.LIBRARY, CampusModule.CALENDAR, CampusModule.CARD_BALANCE -> portal(module)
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
        openCourseSession()
        if (module == CampusModule.COURSES) {
            var confirmedEmpty = false
            for (path in listOf("/meol/welcomepage/student/course_list.jsp", "/meol/lesson/blen.student.lesson.list.jsp", "/meol/homepage/student/index.jsp")) {
                val page = try {
                    coursePage("$TASK_ORIGIN$path", THEOL_WELCOME)
                } catch (e: CampusUnavailable) {
                    if (e.httpStatus == 404 || e.httpStatus == 410) continue
                    throw e
                }
                val courses = TheolParser.parseCatalogCourses(page.text, page.url.toString())
                    .filter { taskNumber.matches(it.lid) }.map { CampusRow(it.courseName, "在线课程", it.lid) }
                if (courses.isNotEmpty()) return courses
                val text = Jsoup.parse(page.text).text()
                if (COURSE_EMPTY.any(text::contains)) confirmedEmpty = true
            }
            if (confirmedEmpty) return emptyList()
            throw CampusUnavailable("未识别学校课程目录，保留上次数据")
        }
        val page = coursePage(THEOL_REMINDER, THEOL_WELCOME)
        val (homework, tests) = TheolParser.parsePendingCourses(page.text)
        val rows = (homework + tests).filter { taskNumber.matches(it.lid) }.map {
            CampusRow(it.courseName, if (it.type == "homework") "有待提交作业" else "有待完成测验", id = "${it.type}-${it.lid}",
                officialUrl = "$TASK_ORIGIN$TASK_HOME?courseId=${it.lid}")
        }
        if (rows.isEmpty()) requireEmptyReminder(page.text)
        return rows
    }

    private fun coursePage(url: String, referer: String): CampusResponse {
        val request = Request.Builder().url(url).header("User-Agent", CAMPUS_BROWSER_UA).header("Referer", referer).build()
        val page = http.execute(request, setOf(COURSE))
        if (TheolParser.isPermissionDeniedOrExpired(page.text)) expired()
        return page
    }

    private fun openCourseSession() {
        resourceContext = null
        val landing = http.openSession(THEOL_SSO, setOf(COURSE, "portal.buct.edu.cn"), allowedPath = { url ->
            when (url.host) {
                COURSE -> url.encodedPath in setOf("/meol/homepage/common/sso_login.jsp", "/meol/welcomepage/student/index.jsp", "/meol/homepage/student/index.jsp", "/meol/personal.do")
                "portal.buct.edu.cn", CAS_HOST -> url.encodedPath in setOf("/login", "/cas/login")
                else -> false
            }
        })
        if (landing.url.host != COURSE) expired()
    }

    private fun taskDetail(key: String): List<CampusRow> {
        val match = taskGroup.matchEntire(key) ?: throw CampusUnavailable("无效的课程标识")
        val (kind, id) = match.destructured
        val home = "https://$COURSE/meol/jpk/course/layout/newpage/index.jsp?courseId=$id"
        openCourseSession()
        val reminder = coursePage(THEOL_REMINDER, THEOL_WELCOME)
        val pending = TheolParser.parsePendingCourses(reminder.text)
        if (pending.first.isEmpty() && pending.second.isEmpty()) requireEmptyReminder(reminder.text)
        val matching = if (kind == "homework") pending.first else pending.second
        if (matching.none { it.lid == id }) {
            return listOf(CampusRow("打开学校课程首页", "当前账号的学校待办清单未列出该项任务", id = key, officialUrl = home))
        }
        val course = coursePage(home, THEOL_WELCOME)
        if (kind == "test") {
            val page = coursePage(TheolParser.buildTestListUrl(id), home)
            val items = TheolParser.parseTestList(page.text, id, "")
            if (items.isEmpty()) requireKnownEmpty(page.text, TASK_EMPTY + "暂无测验")
            return items.map { CampusRow(it.title, listOf(it.status, it.endTime).filter(String::isNotBlank).joinToString(" · "), officialUrl = home) }
        }
        val homeworkPath = "/meol/common/hw/student/"
        val columns = Jsoup.parse(course.text).select("a[href], frame[src], iframe[src]").asSequence()
            .mapNotNull { course.url.resolve(it.attr(if (it.hasAttr("href")) "href" else "src")) }
            .filter { url -> courseLink(url, id) && url.fragment == null &&
                url.encodedPath in setOf("${homeworkPath}hwtask.jsp", "${homeworkPath}hwtask_blended.jsp") &&
                url.queryParameterNames.all { it in setOf("lid", "courseId", "tagbug", "strStyle") } }
            .distinct().take(3).toList()
        val fallback = "$TASK_ORIGIN${homeworkPath}hwtask.jsp?tagbug=client&strStyle=new03".toHttpUrl()
        for (column in (columns + fallback).distinct()) {
            val page = coursePage(column.toString(), home)
            val rows = homeworkRows(page, id, key, home)
            if (rows.isNotEmpty()) return rows
            if ((TASK_EMPTY + "暂无数据").any(Jsoup.parse(page.text).text()::contains)) return emptyList()
        }
        throw CampusUnavailable("学校未返回可识别的作业列表，保留上次数据")
    }

    private fun homeworkRows(page: CampusResponse, id: String, key: String, home: String): List<CampusRow> {
        val target = page.url.toString()
        val doc = Jsoup.parse(page.text, target)
        val items = TheolParser.parseHomeworkPage(doc, target, id, "", System.currentTimeMillis())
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

    private data class CourseResourceContext(
        val course: String, val session: String?, val openedAt: Long,
        val listings: MutableMap<String, List<CourseItem>> = linkedMapOf()
    )

    private fun courseSessionFingerprint(): String? {
        val sessionCookies = courseCookies.loadForRequest("$TASK_ORIGIN/meol/common/script/listview.jsp".toHttpUrl())
            .filter { it.name.equals("JSESSIONID", true) && it.value.isNotBlank() }
        if (sessionCookies.isEmpty()) return null
        val digest = MessageDigest.getInstance("SHA-256")
        for (cookie in sessionCookies.sortedBy { it.path }) {
            digest.update(cookie.path.toByteArray())
            digest.update(0)
            digest.update(cookie.value.toByteArray())
            digest.update(0)
        }
        return HexFormat.of().formatHex(digest.digest())
    }

    private fun currentResources(course: String): CourseResourceContext? = resourceContext?.takeIf {
        it.course == course && nanoTime() - it.openedAt in 0L until RESOURCE_CONTEXT_NANOS &&
            it.session != null && it.session == courseSessionFingerprint()
    }

    private fun courseTrail(detailId: String): List<String> {
        val trail = detailId.split(':')
        require(trail.size in 1..9 && trail.drop(1).all { RESOURCE_TOKEN.matches(it) } && trail.distinct().size == trail.size)
        require(taskNumber.matches(trail.first()))
        return trail
    }

    private fun courseItems(detailId: String): List<CourseItem> {
        val trail = courseTrail(detailId)
        val context = currentResources(trail.first())
        if (trail.size > 1 && context != null) {
            val folder = context.listings[detailId.substringBeforeLast(':')]?.firstOrNull { it.row.id == detailId }
            if (folder != null) return loadFolder(context, detailId, folder)
        }
        return rebuildDirectory(trail)
    }

    private fun loadFolder(context: CourseResourceContext, parent: String, folder: CourseItem): List<CourseItem> {
        val items = listResources(checkNotNull(folder.link), context.course, parent, checkNotNull(folder.referer))
        // A newly returned listing supersedes earlier authorization evidence from that subtree.
        context.listings.keys.removeAll { it.startsWith("$parent:") }
        context.listings[parent] = items
        return items
    }

    private fun rebuildDirectory(trail: List<String>): List<CourseItem> {
        val id = trail.first()
        openCourseSession()
        val page = coursePage("$TASK_ORIGIN$TASK_HOME?courseId=$id", THEOL_WELCOME)
        val doc = Jsoup.parse(page.text, page.url.toString())
        val units = TheolParser.parseCourseUnits(page.text, page.url.toString()).map { CourseItem(CampusRow(it.title, "课程单元")) }
        val entries = TheolParser.discoverResourceEntryUrls(doc, page.url.toString()).mapNotNull {
            runCatching { it.toHttpUrl() }.getOrNull()
        }.filter { validResourcePage(it, id) }.distinct().take(3).ifEmpty {
            listOf("$TASK_ORIGIN/meol/common/script/listview.jsp?groupid=4&lid=$id&folderid=0".toHttpUrl())
        }
        var parent = id
        var items = entries.flatMap { listResources(it, id, parent, page.url) }.distinctBy { it.link }
        val context = CourseResourceContext(id, courseSessionFingerprint(), nanoTime())
        context.listings[id] = items
        resourceContext = context
        if (trail.size == 1) {
            if (units.isEmpty() && items.isEmpty() && doc.selectFirst("#menu") == null) throw CampusUnavailable("未识别这门课程的教学栏目")
            return units + items
        }
        for (token in trail.drop(1)) {
            parent += ":$token"
            val folder = items.firstOrNull { it.row.id == parent } ?: throw CampusUnavailable("目录已变更，或不在当前课程授权范围内")
            items = loadFolder(context, parent, folder)
        }
        return items
    }

    private fun listResources(entry: HttpUrl, course: String, parent: String, referer: HttpUrl): List<CourseItem> {
        val page = resourcePage(entry, course, referer)
        val trail = parent.split(':')
        val parsed = TheolParser.parseResourceList(page.text, page.url.toString(), course, "")
        if (parsed.items.isEmpty() && Jsoup.parse(page.text).selectFirst("table.valuelist") == null) {
            requireKnownEmpty(page.text, listOf("暂无资料", "暂无资源", "暂无数据"))
        }
        return parsed.items.mapNotNull { item ->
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
            require(RESOURCE_TOKEN.matches(id))
            val trail = courseTrail(parent)
            val cached = currentResources(trail.first())?.listings?.get(parent)?.firstOrNull { it.row.attachmentPart == id }
            val item = cached ?: rebuildDirectory(trail).firstOrNull { it.row.attachmentPart == id }
                ?: throw CampusUnavailable("文件已变更，或不在当前课程目录内")
            http.downloadCourse(checkNotNull(item.link), checkNotNull(item.referer), output, progress)
        }
    }

    private fun resourcePage(entry: HttpUrl, course: String, referer: HttpUrl): CampusResponse {
        var next = entry
        var previous = referer
        repeat(5) {
            val result = try {
                http.execute(Request.Builder().url(next).header("User-Agent", CAMPUS_BROWSER_UA)
                    .header("Referer", previous.toString()).build(), setOf(COURSE),
                    authNavigation = true, htmlRedirects = false, allowedPath = { validResourcePage(it, course) })
            } catch (e: java.io.IOException) {
                if (e is CampusUnavailable && e.httpStatus == 429) throw CampusUnavailable(COURSE_RATE_LIMIT, 429)
                resourceContext = null
                throw e
            }
            if (result.text.contains("访问过于频繁")) {
                val doc = Jsoup.parse(result.text)
                if (doc.select("script:not([src])").any { it.data().contains("访问过于频繁") } ||
                    doc.body().text().let { it.length < 200 && it.contains("访问过于频繁") && it.contains("稍后再试") }) {
                    throw CampusUnavailable(COURSE_RATE_LIMIT, 429)
                }
            }
            if (TheolParser.isPermissionDeniedOrExpired(result.text)) {
                resourceContext = null
                expired()
            }
            val redirect = TheolParser.extractResourceRedirectUrl(Jsoup.parse(result.text, result.url.toString()), result.url.toString())
                ?.let { runCatching { it.toHttpUrl() }.getOrNull() }?.takeIf { validResourcePage(it, course) }
            if (redirect == null || redirect == next) return result
            previous = result.url
            next = redirect
        }
        throw CampusUnavailable("课程资源页面跳转次数过多")
    }

    private fun mailSid(): String = synchronized(mailLock) {
        activeMailSid?.let { return@synchronized it }
        val hosts = setOf("mailuser.buct.edu.cn", "entryhz.qiye.163.com", MAIL_HOST)
        val bridge = http.openSession(http.cas(MAIL_BRIDGE), hosts, allowedPath = { url ->
            when (url.host) {
                CAS_HOST -> url.encodedPath in setOf("/login", "/cas/login")
                "mailuser.buct.edu.cn" -> url.encodedPath == "/buct/api/login"
                "entryhz.qiye.163.com" -> url.encodedPath in setOf("/domain/oa/Entry", "/entry/door")
                MAIL_HOST -> url.encodedPath in setOf("/static/sirius-web/jump/index.html", "/js6/main.jsp") &&
                    url.queryParameterValues("sid").singleOrNull()?.isNotBlank() == true
                else -> false
            }
        }) {
            it.host == MAIL_HOST
        }
        val sid = bridge.url.queryParameter("sid")?.takeIf { bridge.url.host == MAIL_HOST && it.isNotBlank() } ?: expired()
        activeMailSid = sid
        sid
    }

    private fun mailRpc(operation: String, payload: JSONObject): String {
        val reading = operation == "mbox:listMessages" || operation == "mbox:readMessage"
        repeat(if (reading) 2 else 1) {
            val sid = mailSid()
            val uri = "https://$MAIL_HOST/js6/s".toHttpUrl().newBuilder()
                .addQueryParameter("_host", MAIL_HOST).addQueryParameter("func", operation).addQueryParameter("sid", sid)
                .addQueryParameter("p", "web").addQueryParameter("_appName", "sirius-web").addQueryParameter("_version", "1.67.0")
            if (operation == "mbox:readMessage") uri.addQueryParameter("l", "read").addQueryParameter("uid", "").addQueryParameter("supportTNEF", "true")
            val req = Request.Builder().url(uri.build()).header("Origin", "https://$MAIL_HOST")
                .header("Referer", "https://$MAIL_HOST/static/sirius-web/").header("Accept", "application/json")
                .header("User-Agent", CAMPUS_BROWSER_UA).header("Lingxi-Language", "zh")
                .post(payload.toString().toRequestBody(JSON_TYPE)).build()
            val raw = try {
                http.execute(req, setOf(MAIL_HOST)).text.trimStart('\uFEFF')
            } catch (error: java.io.IOException) {
                synchronized(mailLock) { if (activeMailSid == sid) activeMailSid = null }
                if (reading && error is CampusUnavailable && error.httpStatus == 401) return@repeat
                throw error
            }
            val (ok, code) = MailParser.checkRpcCode(raw)
            if (ok) return raw
            if (!MailParser.isSessionErrorCode(code)) throw CampusUnavailable("校园邮箱未能返回所请求的数据")
            synchronized(mailLock) { if (activeMailSid == sid) activeMailSid = null }
        }
        expired()
    }

    private fun inbox(): List<CampusRow> {
        val payload = JSONObject().put("fid", 1).put("start", 0).put("limit", 30).put("summaryWindowSize", 30)
            .put("order", "date").put("desc", true).put("returnTotal", true).put("returnTid", true)
            .put("returnTag", true).put("returnAttachments", true).put("skipLockedFolders", false).put("filter", JSONObject())
        val raw = mailRpc("mbox:listMessages", payload)
        val count = JSONObject(raw).optJSONArray("var")?.length() ?: throw CampusUnavailable("校园邮箱未返回收件箱列表")
        val page = MailParser.parseMessageList(raw)
        if (page.messages.size != count || (count == 0 && page.total > 0)) throw CampusUnavailable("校园邮箱列表不完整，保留上次数据")
        return page.messages.map {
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
        val url = "https://$MAIL_HOST/js6/s".toHttpUrl().newBuilder()
            .addQueryParameter("_host", MAIL_HOST).addQueryParameter("func", "mbox:getMessageData")
            .addQueryParameter("sid", mailSid()).addQueryParameter("mode", "download").addQueryParameter("part", part)
            .addQueryParameter("mid", id).addQueryParameter("email", "").addQueryParameter("_appName", "sirius-web").addQueryParameter("trigger_type", "user_click").build()
        http.downloadMail(url, output, progress)
    }

    private fun notices(): List<CampusRow> {
        val base = "https://jwglxt.buct.edu.cn"
        val hosts = setOf("jwglxt.buct.edu.cn")
        http.openSession(http.cas("$base/sso/jziotlogin"), hosts + "portal.buct.edu.cn", upgradeRedirectHosts = hosts)
        val form = FormBody.Builder().add("flag", "1").add("queryModel.showCount", "30").add("queryModel.currentPage", "1")
            .add("queryModel.sortName", "cjsj").add("queryModel.sortOrder", "desc").add("time", "0").build()
        val req = Request.Builder().url("$base/jwglxt/xtgl/index_cxDbsy.html?doType=query")
            .header("Referer", "$base/jwglxt/xtgl/index_initMenu.html").header("Origin", base)
            .header("Accept", "application/json, text/javascript, */*; q=0.01")
            .header("X-Requested-With", "XMLHttpRequest").post(form).build()
        val raw = http.execute(req, hosts).text
        val response = JSONObject(raw)
        val reminders = JwNoticeParser.parseRemindersPage(raw).second
        verifyFirstPage(response, "items", if (response.has("totalResult")) "totalResult" else "totalCount", reminders.size, "教务提醒")
        return reminders.map { CampusRow(it.title, listOf(it.createdAt, Jsoup.parse(it.content).text()).filter(String::isNotBlank).joinToString(" · ")) }
    }

    private fun portal(module: CampusModule): List<CampusRow> {
        val base = "https://i.buct.edu.cn"
        val hosts = setOf("i.buct.edu.cn")
        openInformationPortal(http)
        fun query(path: String): String {
            val request = Request.Builder().url(base + path)
                .header("Accept", "application/json, text/javascript, */*; q=0.01")
                .header("Referer", "$base/_s2/students_sy/main.psp")
                .header("X-Requested-With", "XMLHttpRequest").build()
            return http.execute(request, hosts).text
        }
        if (module == CampusModule.CARD_BALANCE) {
            val payload = JSONObject(query("/_web/fusionportal/getYktOrBook.jsp?type=ykt&_p=$PORTAL_CTX"))
            if (payload.optString("result") != "1") throw CampusUnavailable("学校门户未确认校园卡余额，请在 i 北化查看")
            val cards = payload.optJSONArray("data") ?: throw CampusUnavailable("学校门户未返回校园卡列表")
            if (cards.length() == 0) {
                return listOf(CampusRow("门户未列出校园卡", "请在 i 北化核对校园卡绑定状态。"))
            }
            val card = cards.optJSONObject(0) ?: throw CampusUnavailable("学校门户返回的校园卡资料无法识别")
            val rawAmount = card.optString("balance").trim()
            if (!rawAmount.matches(Regex("""[+-]?[0-9]{1,19}(?:\.0{1,8})?"""))) {
                throw CampusUnavailable("学校门户未提供有效的校园卡余额")
            }
            val yuan = rawAmount.toBigDecimal().movePointLeft(2).setScale(2).toPlainString()
            val timestamp = card.optString("txdate").trim()
            val updated = runCatching {
                LocalDateTime.parse(timestamp, DateTimeFormatter.ofPattern("uuuuMMddHHmmss").withResolverStyle(ResolverStyle.STRICT))
                    .format(DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss"))
            }.getOrNull()
            val timeLabel = updated?.let { "校方更新时间 $it" } ?: "校方未提供可确认的更新时间"
            return listOf(CampusRow("余额 $yuan 元", timeLabel))
        }
        if (module == CampusModule.LIBRARY) {
            val raw = query("/_web/fusionportal/getYktOrBook.jsp?page=1&rows=50&type=book&_p=$PORTAL_CTX")
            val data = JSONObject(raw).getJSONObject("data")
            val books = PortalParser.parseBorrowedBooks(raw).books
            verifyFirstPage(data, "list", "count", books.size, "在借图书")
            return books.map { CampusRow(it.title, "借阅 ${it.borrowDate} · 到期 ${it.dueDate}") }
        }
        val date = LocalDate.now(ZoneId.of("Asia/Shanghai"))
        val raw = query("/_web/fusionportal/getJxz.jsp?currentDate=$date&_p=$PORTAL_CTX")
        val calendar = PortalParser.parseJxzResponse(raw)
        if (calendar.terms.isEmpty()) {
            val data = JSONObject(raw).getJSONObject("data")
            val terms = data.optJSONArray("retStr")
            if ((terms == null && data.has("retStr") && !data.isNull("retStr")) || (terms != null && terms.length() > 0)) {
                throw CampusUnavailable("教学日历返回了无法识别的学期表")
            }
            val start = runCatching { LocalDate.parse(calendar.beginDate) }.getOrNull()
            val end = runCatching { LocalDate.parse(calendar.endDate) }.getOrNull()
            if (start == null || end == null || end.isBefore(start)) throw CampusUnavailable("学校教学日历没有返回可确认的学期或起止日期")
            return listOf(CampusRow("学校返回的教学周期", "$start — $end" +
                if (calendar.currentTeachingWeek > 0) " · 第 ${calendar.currentTeachingWeek} 周" else ""))
        }
        return calendar.terms.map { CampusRow("${it.academicYear} 学年 · 第 ${it.semester} 学期",
            "${it.beginDate} — ${it.endDate}" + if (it.isCurrent && calendar.currentTeachingWeek > 0) " · 第 ${calendar.currentTeachingWeek} 周" else "") }
    }

    private fun sports(module: CampusModule): List<CampusRow> {
        val host = "tygl.buct.edu.cn"
        val hosts = setOf(host)
        http.openSession("https://$host/", hosts + "portal.buct.edu.cn", upgradeRedirectHosts = hosts)
        val pe = module == CampusModule.SPORTS
        val title = if (pe) "stu_pe_score" else "stu_ht_score"
        val page = Request.Builder().url("https://$host/main.php?module=stu&title=$title")
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            .header("Referer", "https://$host/main.php").build()
        val html = http.execute(page, hosts).text
        return sportRows(module, html)
    }

    companion object {
        internal val JSON_TYPE = "application/json; charset=utf-8".toMediaType()
        private const val COURSE = "course.buct.edu.cn"
        private const val RESOURCE_CONTEXT_NANOS = 120_000_000_000L
        private val RESOURCE_TOKEN = Regex("[0-9a-f]{32}")
        private const val COURSE_RATE_LIMIT = "北化在线提示访问过于频繁，请稍后再试"
        private const val PORTAL_CTX = "YXM9MiZ0PTYmZD0xMTYmcD0xJmY9MzAmbT1OJg__"
        private val TASK_EMPTY = listOf("暂无待办", "暂无待提交", "没有待提交", "暂无待完成", "没有待完成", "暂无作业")
        private val TASK_COURSE_COUNT = Regex("""([0-9]+)\s*门课程""")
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
        private fun requireEmptyReminder(html: String) {
            val text = Jsoup.parse(html).text()
            val counts = TASK_COURSE_COUNT.findAll(text).map { it.groupValues[1] }.toList()
            val hasPending = counts.any { count -> count.any { it != '0' } }
            val countedTasks = counts.isNotEmpty() && listOf("待办", "作业", "测验", "待提交", "待完成").any(text::contains)
            if (hasPending || (!countedTasks && TASK_EMPTY.none(text::contains))) {
                throw CampusUnavailable("未能确认学校待办清单为空，保留上次数据")
            }
        }
        private fun requireKnownEmpty(html: String, markers: List<String>) {
            if (markers.none(Jsoup.parse(html).text()::contains)) throw CampusUnavailable("学校返回的页面结构无法识别，保留上次数据")
        }
    }
}
