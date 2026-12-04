package one.buct.desktop.campus

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class SchoolHomeworkBrowserPageTest {
    private val origin = "https://course.buct.edu.cn"
    private val home = "$origin/meol/jpk/course/layout/newpage/index.jsp?courseId=11"
    private val item = "$origin/meol/common/hw/student/hwtask.view.jsp?hwtid=73"
    private val group = "homework-11"

    @Test fun browserRequiresExactCourseAndHomeworkAndDropsAllOtherParameters() {
        val row = CampusRow("合成任务", id = "$group:73", officialUrl = item)
        assertEquals(item, schoolHomeworkBrowserPage(row, group).toString())
        assertEquals(home, schoolHomeworkBrowserPage(CampusRow("旧缓存", officialUrl = home), group).toString())
        assertNull(schoolHomeworkBrowserPage(row, "homework-12"))
        assertNull(schoolHomeworkBrowserPage(row.copy(id = "test-11:73"), "test-11"))
        assertNull(schoolHomeworkBrowserPage(row.copy(id = group), group))
        for (other in listOf(
            item.replace("=73", "=74"), "$item&ticket=example", "$item&hwtid=73", "$item#note",
            item.replace("https:", "http:"), item.replace("course.", "name@course."),
            item.replace(".cn/", ".cn:444/"), item.replace(".cn/", ".cn.example/"),
            item.replace("hwtask.view.jsp", "unlisted.jsp"), item.replace("hwtid=", "%68wtid="),
            home.replace("=11", "=12")
        )) assertNull(other, schoolHomeworkBrowserPage(row.copy(officialUrl = other), group))
    }

    @Test fun accountReminderAndCurrentCourseListProvideTheSingleHomeworkLink() {
        val seen = mutableListOf<String>()
        val rows = provider("11", horizontal("hwtask.view.jsp?hwtid=73", "unlisted.jsp?hwtid=73"), seen)
            .detail(CampusModule.TASKS, group)
        assertEquals("$group:73", rows.single().id)
        assertEquals(item, schoolHomeworkBrowserPage(rows.single(), group).toString())
        assertFalse("the desktop must never request the browser action", seen.any { it.contains("hwtask.view") || it.contains("unlisted") })
    }

    @Test fun unrecognizedLinksOrCourseAbsentFromAccountUseOnlyCourseHome() {
        val courseRows = provider("11", horizontal("unlisted.jsp?hwtid=73", "hwtask.view.jsp?hwtid=73&amp;ticket=example"))
            .detail(CampusModule.TASKS, group)
        assertEquals(home, schoolHomeworkBrowserPage(courseRows.single(), group).toString())
        val absentRequests = mutableListOf<String>()
        val absent = provider("12", "", absentRequests).detail(CampusModule.TASKS, group)
        assertEquals(home, schoolHomeworkBrowserPage(absent.single(), group).toString())
        assertFalse(absentRequests.any { it.contains("courseId=") || it.contains("hwtask.jsp") })
    }

    @Test fun inferredDetailFromVerticalLayoutIsNotHandedToBrowser() {
        val vertical = """
            <table class="valuelist">
            <tr><th>标题</th><td>合成任务</td></tr>
            <tr><th>提交作业</th><td><a href="unlisted.jsp?hwtid=73">打开</a></td></tr>
            </table>
        """.trimIndent()
        val row = provider("11", vertical).detail(CampusModule.TASKS, group).single()
        assertEquals(home, schoolHomeworkBrowserPage(row, group).toString())
        val direct = vertical.replace("unlisted.jsp", "hwtask.view.jsp")
        val listed = provider("11", direct).detail(CampusModule.TASKS, group).single()
        assertEquals(item, schoolHomeworkBrowserPage(listed, group).toString())
    }

    private fun horizontal(detail: String, submit: String) = """
        <table class="valuelist"><tr><td><a href="$detail">合成任务</a></td>
        <td>不限</td><td>暂无分数</td><td>示例</td><td><a class="enter" href="$submit">提交作业</a></td></tr></table>
    """.trimIndent()

    private fun provider(course: String, html: String, seen: MutableList<String> = mutableListOf()): LiveCampusProvider {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            assertEquals("GET", request.method)
            assertEquals("course.buct.edu.cn", request.url.host)
            seen.add(request.url.toString())
            val body = when (request.url.encodedPath) {
                "/meol/homepage/common/sso_login.jsp", "/meol/jpk/course/layout/newpage/index.jsp" -> "<html>合成学校页面</html>"
                "/meol/welcomepage/student/interaction_reminder_v8.jsp" ->
                    """<a onclick="open('course?lid=$course&amp;t=hw')">合成课程</a>"""
                "/meol/common/hw/student/hwtask.jsp" -> html
                else -> error("unexpected synthetic request")
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(body.toResponseBody("text/html; charset=utf-8".toMediaType())).build()
        }.build()
        return LiveCampusProvider(client)
    }
}
