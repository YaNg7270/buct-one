package one.buct.desktop.campus

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class StudentServiceContractTest {
    @Test fun truncatedPagesCannotOverwriteBorrowingNewsRemindersOrCardHistory() {
        for ((key, count) in listOf("list" to "count", "articles" to "count", "items" to "totalResult", "rows" to "total")) {
            verifyFirstPage(JSONObject("""{"$key":[],"$count":0}"""), key, count, 0, "样本")
            verifyFirstPage(JSONObject("""{"$count":"0"}"""), key, count, 0, "样本")
            for (json in listOf("""{"$count":3,"$key":[]}""", """{"$key":[{}]}""", """{"$key":{},"$count":0}""", "{}")) {
                assertThrows(CampusUnavailable::class.java) { verifyFirstPage(JSONObject(json), key, count, 0, "样本") }
            }
        }
    }

    @Test fun portalLibraryFollowsHttpsAndRequestsTheOfficialAjaxView() {
        val seen = mutableListOf<String>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            assertTrue(request.url.isHttps)
            seen += request.url.encodedPath
            when (request.url.encodedPath) {
                "/" -> response(request, "", "http://i.buct.edu.cn/_s2/students_sy/main.psp")
                "/_s2/students_sy/main.psp" -> response(request, "学生信息门户")
                "/_web/fusionportal/getYktOrBook.jsp" -> {
                    assertEquals("XMLHttpRequest", request.header("X-Requested-With"))
                    assertEquals("https://i.buct.edu.cn/_s2/students_sy/main.psp", request.header("Referer"))
                    response(request, """{"result":1,"data":{"count":1,"list":[{"tsmc":"测试书名"}]}}""")
                }
                else -> error("Unexpected path")
            }
        }.build()
        assertEquals("测试书名", LiveCampusProvider(client).list(CampusModule.LIBRARY).single().title)
        assertEquals(3, seen.size)
    }

    @Test fun calendarCanUseReturnedDateRangeWithoutInventingATerm() {
        var dates = """{"beginDate":"2026-09-01","endDate":"2027-01-03","jxz":"4"}"""
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            response(req, if (req.url.encodedPath == "/") "i北化" else """{"result":"1","data":$dates}""")
        }.build()
        val provider = LiveCampusProvider(client)
        val result = provider.list(CampusModule.CALENDAR).single()
        assertTrue(result.detail.contains("2026-09-01") && result.detail.contains("第 4 周"))
        dates = """{"retStr":[]}"""
        assertThrows(CampusUnavailable::class.java) { provider.list(CampusModule.CALENDAR) }
    }

    @Test fun knownSportsEmptyMustBelongToTheScoresView() {
        assertTrue(sportRows(CampusModule.FITNESS, "<main id='mainContent'>暂无数据</main>").isEmpty())
        assertThrows(CampusUnavailable::class.java) {
            sportRows(CampusModule.FITNESS, "<main id='mainContent'>系统维护</main><footer>暂无数据</footer>")
        }
        assertThrows(CampusUnavailable::class.java) {
            sportRows(CampusModule.SPORTS, "<table id='searchtermresults'><tr><td>维护中</td></tr></table>")
        }
    }

    @Test fun emptySecondClassAndPracticeRecordsMustMatchTheirSchemas() {
        assertTrue(secondClassScores("""{"code":200,"data":[]}""").isEmpty())
        assertThrows(CampusUnavailable::class.java) { secondClassScores("""{"code":200,"data":[{}]}""") }
        val window = secondClassScores("""{"code":200,"data":[{"mc":"2026","terms":[{"id":1,"mc":"秋季"}]}]}""").single()
        assertTrue(window.detail.contains("尚未公布"))
        assertTrue(practiceRows("""{"data":{"total":1,"list":[{"course_exp":[]}]}}""", "样本", true) { emptyList() }.isEmpty())
        assertThrows(CampusUnavailable::class.java) {
            practiceRows("""{"data":{"total":2,"list":[]}}""", "样本", false) { emptyList() }
        }
        assertThrows(CampusUnavailable::class.java) {
            practiceRows("""{"data":{"list":[{}]}}""", "样本", true) { emptyList() }
        }
    }

    @Test fun networkStatusReportsOnlyCurrentAttachment() {
        val row = networkAttachmentStatus("""buctDesktopStatus ( {"error":"OK", "user_balance":1200, "user_name":"other-user"} ) ;""")
        assertTrue(row.title.contains("已通过"))
        assertFalse(row.toString().contains("other-user") || row.toString().contains("1200"))
        assertThrows(CampusUnavailable::class.java) { networkAttachmentStatus("""{"error":"unknown"}""") }
    }

    private fun response(request: Request, body: String, redirect: String? = null): Response =
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).message("fixture")
            .code(if (redirect == null) 200 else 302)
            .apply { if (redirect != null) header("Location", redirect) }
            .body(body.toResponseBody("application/json; charset=utf-8".toMediaType())).build()
}
