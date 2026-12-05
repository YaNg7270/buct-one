package one.buct.desktop.campus

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class MailTheolContractTest {
    private data class Reply(val text: String = "", val location: String? = null, val code: Int = 200)

    // The terminal interceptor never delegates, including for unexpected destinations.
    private fun provider(reply: (Request) -> Reply) = LiveCampusProvider(OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request()
        val result = reply(request)
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).message("synthetic")
            .code(if (result.location == null) result.code else 302)
            .apply { result.location?.let { header("Location", it) } }
            .body(result.text.toResponseBody("text/plain; charset=utf-8".toMediaType())).build()
    }.build())

    private val course = "https://course.buct.edu.cn"
    private val welcome = "$course/meol/welcomepage/student/index.jsp"
    private val bridge = "https://mailuser.buct.edu.cn/buct/api/login"
    private val exchange = "https://entryhz.qiye.163.com/domain/oa/Entry"
    private val landing = "https://mailh.qiye.163.com/static/sirius-web/jump/index.html"

    @Test fun theolTraversesOfficialPortalAndReadsFallbackCatalogWithWelcomeReferer() {
        val seen = mutableListOf<String>()
        val live = provider { request ->
            val url = request.url
            assertEquals("GET", request.method)
            seen += url.host + url.encodedPath
            when (url.encodedPath) {
                "/meol/homepage/common/sso_login.jsp" -> Reply(location = "https://portal.buct.edu.cn/login")
                "/login" -> if (url.host == "portal.buct.edu.cn") Reply(location = "https://sidportal.buct.edu.cn/login")
                    else Reply(location = "$course/meol/personal.do")
                "/meol/personal.do" -> Reply("学校首页")
                "/meol/welcomepage/student/course_list.jsp" -> {
                    assertEquals(welcome, request.header("Referer")); Reply("<html>切换到课程列表</html>")
                }
                "/meol/lesson/blen.student.lesson.list.jsp" -> {
                    assertEquals(welcome, request.header("Referer"))
                    Reply("""<a href="#" onclick="open('course_index.jsp?courseId=35')">合成课程</a>""")
                }
                else -> error("unexpected destination")
            }
        }
        assertEquals("35", live.list(CampusModule.COURSES).single().id)
        assertEquals(6, seen.size)
    }

    @Test fun expiryDoesNotFallBackToAnEmptyCatalogAndUnknownRemindersDoNotBecomeEmpty() {
        val live = provider { request -> when (request.url.encodedPath.substringAfterLast('/')) {
            "sso_login.jsp" -> Reply("学校跳转完成")
            "course_list.jsp" -> Reply("<p>请重新登录</p>")
            "interaction_reminder_v8.jsp" -> Reply("<p>未知页面</p>")
            else -> error("must not fetch a fallback after expiry")
        } }
        assertThrows(CampusUnavailable::class.java) { live.list(CampusModule.COURSES) }
        assertThrows(CampusUnavailable::class.java) { live.list(CampusModule.TASKS) }
        assertThrows(CampusUnavailable::class.java) { live.detail(CampusModule.TASKS, "homework-35") }
        val incomplete = provider { req -> when (req.url.host) {
            "course.buct.edu.cn" -> {
                assertEquals("/meol/homepage/common/sso_login.jsp", req.url.encodedPath)
                Reply(location = "https://portal.buct.edu.cn/login")
            }
            "portal.buct.edu.cn" -> Reply("<main>请在门户完成认证</main>")
            else -> error("unexpected host")
        } }
        assertThrows(CampusUnavailable::class.java) { incomplete.list(CampusModule.TASKS) }
    }

    @Test fun zeroTaskCounterNeedsContextAndNeverMatchesTenOrMixedCounters() {
        fun reminders(text: String) = provider { req -> when (req.url.encodedPath.substringAfterLast('/')) {
            "sso_login.jsp" -> Reply("学校跳转完成")
            "interaction_reminder_v8.jsp" -> Reply("<main>$text</main>")
            else -> error("unexpected destination")
        } }.list(CampusModule.TASKS)
        assertTrue(reminders("待提交作业：0 门课程").isEmpty())
        assertTrue(reminders("暂无待办").isEmpty())
        for (text in listOf("待提交作业：10门课程", "待提交作业：10门课程；待完成测验：0 门课程", "通告：0门课程")) {
            assertThrows(CampusUnavailable::class.java) { reminders(text) }
        }
    }

    @Test fun missingCatalogEndpointsCanFallBackButAccessDenialsStopImmediately() {
        for (status in listOf(401, 403, 404, 410)) {
            var fallbackCalls = 0
            val live = provider { req -> when (req.url.encodedPath.substringAfterLast('/')) {
                "sso_login.jsp" -> Reply("学校跳转完成")
                "course_list.jsp" -> Reply(code = status)
                "blen.student.lesson.list.jsp" -> {
                    fallbackCalls++
                    Reply("""<a href="/meol/lesson/init_course.jsp?lid=35">合成课程</a>""")
                }
                else -> error("unexpected destination")
            } }
            if (status == 404 || status == 410) {
                assertEquals("35", live.list(CampusModule.COURSES).single().id)
                assertEquals(1, fallbackCalls)
            } else {
                assertEquals(status, assertThrows(CampusUnavailable::class.java) { live.list(CampusModule.COURSES) }.httpStatus)
                assertEquals(0, fallbackCalls)
            }
        }
    }

    @Test fun courseResourceRootWithoutMenuLinkIsScopedToTheCurrentCourse() {
        val live = provider { req -> when (req.url.encodedPath) {
            "/meol/homepage/common/sso_login.jsp" -> Reply("学校跳转完成")
            "/meol/jpk/course/layout/newpage/index.jsp" -> {
                assertEquals(welcome, req.header("Referer")); Reply("<div id='menu'>课程首页</div>")
            }
            "/meol/common/script/listview.jsp" -> {
                assertEquals("GET", req.method)
                assertEquals("$course/meol/jpk/course/layout/newpage/index.jsp?courseId=35", req.header("Referer"))
                assertEquals("4", req.url.queryParameter("groupid"))
                assertEquals("35", req.url.queryParameter("lid"))
                assertEquals("0", req.url.queryParameter("folderid"))
                Reply("""<table class="valuelist"><tr><td><img src="folder.gif"><a href="listview.jsp?acttype=enter&amp;folderid=7&amp;lid=35">合成资料</a></td></tr></table>""")
            }
            else -> error("unexpected destination")
        } }
        assertEquals("合成资料", live.detail(CampusModule.COURSES, "35").single().title)
    }

    @Test fun homeworkUsesTheListedBlendedColumnOnlyForTheSelectedCourse() {
        val home = "$course/meol/jpk/course/layout/newpage/index.jsp?courseId=35"
        val column = "/meol/common/hw/student/hwtask_blended.jsp"
        val live = provider { req -> when (req.url.encodedPath) {
            "/meol/homepage/common/sso_login.jsp" -> Reply("学校跳转完成")
            "/meol/welcomepage/student/interaction_reminder_v8.jsp" -> {
                assertEquals(welcome, req.header("Referer"))
                Reply("""<a onclick="open('course?lid=35&amp;t=hw')">合成课程</a>""")
            }
            "/meol/jpk/course/layout/newpage/index.jsp" -> Reply("""
                <a href="$column?lid=999">另一门课程</a>
                <a href="$column?lid=35&amp;action=other">不相关的动作</a>
                <a href="$column?lid=35">课程作业</a>
            """.trimIndent())
            column -> {
                assertEquals("GET", req.method)
                assertEquals("lid=35", req.url.encodedQuery)
                assertEquals(home, req.header("Referer"))
                Reply("""<table class="valuelist"><tr><td><a href="hwtask.view.jsp?hwtid=4">合成作业</a></td>
                    <td>不限</td><td>暂无分数</td><td>示例</td><td><a href="hwtask.view.jsp?hwtid=4">提交作业</a></td></tr></table>""")
            }
            else -> error("unexpected destination")
        } }
        assertEquals("合成作业", live.detail(CampusModule.TASKS, "homework-35").single().title)
    }

    @Test fun cachedMailSessionRenewsOnceForReadsAndDoesNotReplayWrites() {
        var logins = 0
        var reads = 0
        var writes = 0
        val live = provider { req -> when (req.url.host) {
            "sidportal.buct.edu.cn" -> {
                assertEquals("GET", req.method)
                assertEquals(bridge, req.url.queryParameter("service"))
                logins++
                Reply(location = "$bridge?ticket=fixture")
            }
            "mailuser.buct.edu.cn" -> Reply(location = exchange)
            "entryhz.qiye.163.com" -> when (req.url.encodedPath) {
                "/domain/oa/Entry" -> Reply(location = "https://entryhz.qiye.163.com/entry/door")
                "/entry/door" -> Reply(location = "https://mailh.qiye.163.com/js6/main.jsp?sid=fixture$logins")
                else -> error("unexpected exchange path")
            }
            "mailh.qiye.163.com" -> {
                assertEquals("POST", req.method)
                assertEquals("/js6/s", req.url.encodedPath)
                assertEquals("zh", req.header("Lingxi-Language"))
                assertEquals("https://mailh.qiye.163.com", req.header("Origin"))
                assertEquals("fixture$logins", req.url.queryParameter("sid"))
                val body = JSONObject(Buffer().apply { req.body!!.writeTo(this) }.readUtf8())
                when (req.url.queryParameter("func")) {
                    "mbox:listMessages" -> { reads++; assertEquals(1, body.getInt("fid"))
                        Reply(if (reads == 1) """{"code":"INVALID_SESSION"}""" else """{"code":"S_OK","var":[{"id":"sample","subject":"合成邮件"}]}""")
                    }
                    "mbox:readMessage" -> {
                        assertEquals("", req.url.queryParameter("uid"))
                        assertFalse(body.getBoolean("markRead"))
                        Reply("""{"code":"S_OK","var":{"subject":"合成邮件","text":{"content":"只读正文"}}}""")
                    }
                    "mbox:updateMessageInfos" -> { writes++; Reply("""{"code":"INVALID_SESSION"}""") }
                    else -> error("unexpected operation")
                }
            }
            else -> error("unexpected host")
        } }
        val row = live.list(CampusModule.MAIL).single()
        assertEquals("只读正文", live.detail(CampusModule.MAIL, row.id).single().detail)
        assertThrows(CampusUnavailable::class.java) { live.setMailRead(row.id, true) }
        assertEquals(2, reads)
        assertEquals(2, logins)
        assertEquals(1, writes)
    }

    @Test fun mailExchangeDoesNotAcceptUnexpectedPathsOrAmbiguousSessions() {
        for (next in listOf("$exchange-other", "$landing/other?sid=sample", "$landing?sid=one&sid=two")) {
            val live = provider { req -> when (req.url.host) {
                "sidportal.buct.edu.cn" -> Reply(location = "$bridge?ticket=fixture")
                "mailuser.buct.edu.cn" -> Reply(location = next)
                else -> error("unexpected target was contacted")
            } }
            assertThrows(CampusUnavailable::class.java) { live.list(CampusModule.MAIL) }
        }
    }

    @Test fun invalidInboxShapeIsNotReturnedAsAConfirmedEmptyMailbox() {
        for (body in listOf("""{"code":"S_OK"}""", """{"code":"S_OK","var":[],"total":8}""",
            """{"code":"S_OK","var":[{"id":"sample"},{"subject":"未提供标识"}]}""")) {
            val live = provider { req -> when (req.url.host) {
                "sidportal.buct.edu.cn" -> Reply(location = "$bridge?ticket=fixture")
                "mailuser.buct.edu.cn" -> Reply(location = "$landing?sid=fixture")
                "mailh.qiye.163.com" -> Reply(body)
                else -> error("unexpected destination")
            } }
            assertThrows(CampusUnavailable::class.java) { live.list(CampusModule.MAIL) }
        }
    }
}
