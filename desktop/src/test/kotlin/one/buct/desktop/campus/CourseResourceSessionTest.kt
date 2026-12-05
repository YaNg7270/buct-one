package one.buct.desktop.campus

import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream

class CourseResourceSessionTest {
    @get:Rule val temp = TemporaryFolder()

    private class School {
        var session = "first"
        var now = 0L
        var throttle = 0
        var folderListed = true
        var fileListed = true
        val requests = mutableListOf<String>()
        private val jar = object : CookieJar {
            override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) = Unit
            override fun loadForRequest(url: HttpUrl): List<Cookie> =
                listOf(Cookie.Builder().name("JSESSIONID").value(session).hostOnlyDomain("course.buct.edu.cn").path("/meol").secure().build())
        }

        val live = LiveCampusProvider(OkHttpClient.Builder().cookieJar(jar).addInterceptor { chain ->
            val req = chain.request()
            assertEquals("GET", req.method)
            assertEquals("course.buct.edu.cn", req.url.host)
            val operation = req.url.encodedPath.substringAfterLast('/')
            var status = 200
            var contentType = "text/html; charset=utf-8"
            val body = when (operation) {
                "sso_login.jsp" -> { requests += "sso"; "<main>合成工作台</main>" }
                "index.jsp" -> {
                    requests += "home"
                    """<div id="menu"><a href="/meol/common/script/listview.jsp?folderid=0&amp;lid=42">课程资源</a></div>"""
                }
                "listview.jsp" -> {
                    assertEquals("42", req.url.queryParameter("lid"))
                    val number = req.url.queryParameter("folderid")
                    requests += "folder-$number"
                    when (number) {
                        "0" -> if (folderListed) folder(7) else emptyFolder()
                        "7" -> when (throttle) {
                            1 -> """<script>alert('访问过于频繁，请稍后再试');</script>"""
                            2 -> { status = 429; "Too many requests" }
                            else -> folder(8)
                        }
                        "8" -> if (fileListed) """<table class="valuelist"><tr><td><img src="word.gif"><a href="preview/download_preview.jsp?fileid=9&amp;resid=3&amp;lid=42">合成讲义.doc</a></td></tr></table>""" else emptyFolder()
                        else -> error("unlisted folder requested")
                    }
                }
                "download.jsp" -> {
                    assertEquals("42", req.url.queryParameter("lid"))
                    assertEquals("9", req.url.queryParameter("fileid"))
                    assertTrue(req.header("Referer")!!.contains("folderid=8"))
                    requests += "download"
                    contentType = "application/octet-stream"
                    "synthetic document"
                }
                else -> error("unexpected synthetic endpoint")
            }
            Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(status).message("synthetic")
                .body(body.toResponseBody(contentType.toMediaType())).build()
        }.build()) { now }

        fun list(parent: String) = live.detail(CampusModule.COURSES, parent)
        fun save(parent: String, token: String): String = ByteArrayOutputStream().use { output ->
            live.courseResource(parent, token, output) { _, _ -> }
            output.toString("UTF-8")
        }
        private fun emptyFolder() = """<table class="valuelist"></table>"""
        private fun folder(number: Int) = """<table class="valuelist"><tr><td><img src="folder.gif"><a href="listview.jsp?acttype=enter&amp;folderid=$number&amp;lid=42">目录 $number</a></td></tr></table>"""
    }

    @Test fun openedDirectoriesAndConfirmedDownloadMakeOneRequestEach() {
        val school = School()
        val folder = school.list("42").single().id
        assertEquals(listOf("sso", "home", "folder-0"), school.requests)
        school.requests.clear()
        val nested = school.list(folder).single().id
        val token = school.list(nested).single().attachmentPart
        assertEquals("synthetic document", school.save(nested, token))
        assertEquals(listOf("folder-7", "folder-8", "download"), school.requests)
        school.fileListed = false
        assertTrue(school.list(nested).isEmpty())
        school.requests.clear()
        assertThrows(CampusUnavailable::class.java) { school.save(nested, token) }
        assertEquals(listOf("sso", "home", "folder-0", "folder-7", "folder-8"), school.requests)
    }

    @Test fun staleChangedAndUnknownDirectoryTokensAreRebuiltFromAuthorizedRoot() {
        for (reason in listOf("expired", "new session", "unknown token")) {
            val school = School()
            val folder = school.list("42").single().id
            val selected = when (reason) {
                "expired" -> { school.now = 120_000_000_000L; folder }
                "new session" -> { school.session = "replacement"; folder }
                else -> "42:" + "a".repeat(32)
            }
            school.folderListed = false
            school.requests.clear()
            assertThrows(CampusUnavailable::class.java) { school.list(selected) }
            assertEquals(reason, listOf("sso", "home", "folder-0"), school.requests)
        }
    }

    @Test fun frequencyLimitDoesNotTriggerAnotherRequestAndKeepsPreviouslyReadDirectory() {
        val school = School()
        val repo = CampusRepository(temp.root.toPath(), "synthetic", school.live)
        val folder = repo.refreshDetail(CampusModule.COURSES, "42").rows.single().id
        val opened = repo.refreshDetail(CampusModule.COURSES, folder)
        assertEquals("目录 8", opened.rows.single().title)
        for (mode in listOf(1, 2)) {
            school.throttle = mode
            school.requests.clear()
            val failed = repo.refreshDetail(CampusModule.COURSES, folder)
            assertEquals(opened.rows, failed.rows)
            assertTrue(failed.notice.contains("访问过于频繁"))
            assertTrue(failed.notice.contains("稍后再试"))
            assertEquals(listOf("folder-7"), school.requests)
        }
    }
}
