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
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.nio.file.Files

class CampusRepositoryTest {
    @get:Rule val temp = TemporaryFolder()
    private data class Reply(val body: String, val redirect: String? = null, val type: String = "text/html")

    /** Terminal application interceptor. No request can reach DNS, a socket, or a campus service. */
    private fun fixture(cookieJar: okhttp3.CookieJar = okhttp3.CookieJar.NO_COOKIES, handle: (Request) -> Reply) = LiveCampusProvider(OkHttpClient.Builder().cookieJar(cookieJar)
        .addInterceptor { chain ->
            val req = chain.request()
            val reply = handle(req)
            Response.Builder().request(req).protocol(Protocol.HTTP_1_1).message("fixture")
                .code(if (reply.redirect == null) 200 else 302).apply { reply.redirect?.let { header("Location", it) } }
                .body(reply.body.toResponseBody(reply.type.toMediaType())).build()
        }.build())

    @Test fun coursesTasksAndOfficialHomeworkEntry() {
        val provider = fixture { req ->
            assertEquals("GET", req.method)
            when {
                req.url.encodedPath.endsWith("sso_login.jsp") -> Reply("<html>学生工作台</html>")
                req.url.encodedPath.endsWith("course_list.jsp") -> Reply("""<a href="/meol/lesson/init_course.jsp?lid=24">合成课程</a>""")
                req.url.encodedPath.endsWith("interaction_reminder_v8.jsp") ->
                    Reply("""<a onclick="openPage('x?lid=24&amp;t=hw')">合成课程</a>""")
                else -> error("Unexpected fixture path")
            }
        }
        assertEquals("24", provider.list(CampusModule.COURSES).single().id)
        val task = provider.list(CampusModule.TASKS).single()
        assertEquals("合成课程", task.title)
        assertEquals("https://course.buct.edu.cn/meol/jpk/course/layout/newpage/index.jsp?courseId=24", task.officialUrl)
    }

    @Test fun courseResourceFollowsOnlyKnownReadPagesAndListsActualItems() {
        val seen = mutableListOf<String>()
        val provider = fixture { req ->
            seen.add(req.url.encodedPath)
            when {
                req.url.encodedPath.endsWith("sso_login.jsp") -> Reply("<html>课程主页</html>")
                req.url.encodedPath.endsWith("index.jsp") -> Reply("""<div id="menu"><a href="/meol/jpk/course/course_column_preview_transfer.jsp?columnId=99">教学资源</a></div>""")
                req.url.encodedPath.endsWith("transfer.jsp") -> Reply("""<script>window.location.href='/meol/common/script/listview.jsp?lid=42&amp;folderid=0';</script>""".replace("&amp;", "&"))
                req.url.encodedPath.endsWith("listview.jsp") -> Reply("""<table class="valuelist"><tr><td class="common"><img src="styles/image/folder.gif"><a href="listview.jsp?acttype=enter&amp;folderid=9&amp;lid=42">模拟资料</a></td></tr></table>""")
                else -> error("Unexpected resource path")
            }
        }
        assertEquals("模拟资料", provider.detail(CampusModule.COURSES, "42").single().title)
        assertEquals(4, seen.size)
    }

    @Test fun demoMailStateAndFileOutputNeverOpenOrPolluteLiveCache() {
        val root = temp.root.toPath()
        val repo = CampusRepository(root, "demo", DemoCampusProvider)
        val all = repo.load(CampusModule.MAIL)
        assertEquals(CampusOrigin.DEMO, all.origin)
        assertEquals(4, all.rows.size)
        val unread = all.rows.first()
        repo.setMailRead(unread.id, true)
        assertTrue(repo.refresh(CampusModule.MAIL).rows.first().detail.startsWith("已读"))
        assertTrue(all.rows.all { repo.loadDetail(CampusModule.MAIL, it.id).rows.isNotEmpty() })
        assertEquals(0, temp.root.list()!!.size)
        val target = root.resolve("demo.txt")
        repo.downloadMailAttachment(unread.id, "2", target)
        assertTrue(Files.readString(target).contains("示例活动安排"))
        assertEquals(1, temp.root.list()!!.size)
    }

    @Test fun nestedCourseFilesNeedCurrentDirectoryMembershipAndSaveWithActualProgress() {
        var removed = false
        var downloads = 0
        fun folder(number: Int) = """<table class="valuelist"><tr><td><img src="folder.gif"><a href="listview.jsp?acttype=enter&amp;folderid=$number&amp;lid=42">目录 $number</a></td></tr></table>"""
        val bytes = "x".repeat(80_000)
        val provider = fixture { req -> when {
            req.url.encodedPath.endsWith("sso_login.jsp") -> Reply("<html>课程首页</html>")
            req.url.encodedPath.endsWith("index.jsp") -> Reply("""<div id="menu"><a href="/meol/common/script/listview.jsp?folderid=0&amp;lid=42">课程资源</a></div>""")
            req.url.encodedPath.endsWith("listview.jsp") -> when (req.url.queryParameter("folderid")) {
                "0" -> Reply(folder(101))
                "101" -> Reply(folder(202))
                "202" -> Reply(if (removed) "<table class='valuelist'></table>" else
                    """<table class="valuelist"><tr><td><img src="word.gif"><a href="preview/download_preview.jsp?fileid=9&amp;resid=3&amp;lid=42">课程讲义.doc</a></td></tr></table>""")
                else -> error("Unexpected directory")
            }
            req.url.encodedPath.endsWith("download.jsp") -> { downloads++; Reply(bytes, type = "application/octet-stream") }
            else -> error("Unexpected endpoint")
        } }
        val root = temp.root.toPath()
        val repo = CampusRepository(root, "synthetic", provider)
        val folder1 = provider.detail(CampusModule.COURSES, "42").single().id
        val folder2 = provider.detail(CampusModule.COURSES, folder1).single().id
        val doc = provider.detail(CampusModule.COURSES, folder2).single()
        assertEquals("课程讲义.doc", doc.suggestedFileName)
        assertEquals(0, downloads)
        val destination = root.resolve("fixture.doc")
        val progress = mutableListOf<Long>()
        repo.downloadCourseResource(folder2, doc.attachmentPart, destination) { done, size ->
            assertEquals(bytes.length.toLong(), size)
            progress += done
        }
        assertEquals(bytes, Files.readString(destination))
        assertEquals(0L, progress.first())
        assertEquals(bytes.length.toLong(), progress.last())
        assertTrue(progress.distinct().size >= 4)
        removed = true
        assertThrows(CampusUnavailable::class.java) { repo.downloadCourseResource(folder2, doc.attachmentPart, destination, true) }
        assertEquals(1, downloads)
        assertEquals(bytes, Files.readString(destination))
        assertEquals(1, temp.root.list()!!.size)
    }

    @Test fun sensitiveMailOnlyGoesToApprovedServiceAndActionsAreExplicit() {
        var marked: Boolean? = null
        val provider = fixture { req ->
            when (req.url.host) {
                "sidportal.buct.edu.cn" -> Reply("", "https://mailuser.buct.edu.cn/buct/api/login?ticket=synthetic")
                "mailuser.buct.edu.cn" -> Reply("", "https://mailh.qiye.163.com/static/sirius-web/jump/index.html?sid=synthetic")
                "mailh.qiye.163.com" -> {
                    assertEquals("synthetic", req.url.queryParameter("sid"))
                    val json = req.body?.let { Buffer().apply { it.writeTo(this) }.readUtf8() }?.let(::JSONObject)
                    when (req.url.queryParameter("func")) {
                        "mbox:listMessages" -> Reply("""{"code":"S_OK","var":[{"id":"abc","subject":"合成邮件","from":"示例","flags":{"read":false}}]}""")
                        "mbox:readMessage" -> {
                            assertEquals(false, json!!.getBoolean("markRead"))
                            Reply("""{"code":"S_OK","var":{"subject":"合成邮件","html":{"content":"<b>纯文本</b>"},"attachments":[{"id":"2","filename":"../sample.txt","size":5}]}}""")
                        }
                        "mbox:updateMessageInfos" -> {
                            assertEquals("abc", json!!.getJSONArray("ids").getString(0))
                            marked = json.getJSONObject("attrs").getJSONObject("flags").getBoolean("read")
                            Reply("""{"code":"S_OK"}""")
                        }
                        "mbox:getMessageData" -> Reply("hello", type = "application/octet-stream")
                        else -> error("Unexpected RPC")
                    }
                }
                else -> error("Unknown host")
            }
        }
        val repo = CampusRepository(temp.root.toPath(), "synthetic", provider)
        val id = provider.list(CampusModule.MAIL).single().id
        val message = provider.detail(CampusModule.MAIL, id)
        assertEquals("纯文本", message.first().detail)
        assertEquals("sample.txt", message.last().suggestedFileName)
        assertEquals("2", message.last().attachmentPart)
        assertNull(marked)
        repo.setMailRead(id, true)
        assertEquals(true, marked)
        repo.setMailRead(id, false)
        assertEquals(false, marked)
        val target = temp.root.toPath().resolve("attachment.txt")
        val progress = mutableListOf<Long>()
        repo.downloadMailAttachment(id, "2", target) { bytes, total -> assertEquals(5L, total); progress += bytes }
        assertEquals(listOf(0L, 5L), progress.distinct())
        assertEquals("hello", Files.readString(target))
        assertThrows(CampusUnavailable::class.java) { repo.downloadMailAttachment(id, "2", target) }
    }

    @Test fun networkFailurePreservesEncryptedAccountCacheAcrossReopen() {
        assumeTrue(System.getProperty("os.name").startsWith("Windows"))
        var offline = false
        val provider = object : CampusProvider {
            override fun list(module: CampusModule): List<CampusRow> {
                if (offline) throw IOException()
                return listOf(CampusRow("private fixture", "synthetic account data"))
            }
        }
        val root = temp.root.toPath()
        val first = CampusRepository(root, "a", provider).refresh(CampusModule.MAIL)
        assertEquals(CampusOrigin.LIVE, first.origin)
        assertTrue(first.notice.isEmpty())
        offline = true
        val restored = CampusRepository(root, "a", provider).refresh(CampusModule.MAIL)
        assertEquals(CampusOrigin.CACHED, restored.origin)
        assertEquals(first.rows, restored.rows)
        assertEquals(first.capturedAt, restored.capturedAt)
        assertEquals(CampusOrigin.NEVER, CampusRepository(root, "b", provider).load(CampusModule.MAIL).origin)
        val files = Files.walk(root).use { paths -> paths.filter(Files::isRegularFile).toList() }
        assertEquals(1, files.size)
        assertFalse(Files.readAllBytes(files.single()).toString(Charsets.ISO_8859_1).contains("private fixture"))
    }

    @Test fun unsafeRedirectAndMissingSchemaCannotFabricateAnEmptyList() {
        var requestCount = 0
        val escaped = fixture { requestCount++; Reply("", "https://outside.invalid/sso") }
        assertThrows(CampusUnavailable::class.java) { escaped.list(CampusModule.MAIL) }
        assertEquals(1, requestCount)
        val changed = fixture { Reply("<html>系统维护中</html>") }
        assertThrows(CampusUnavailable::class.java) { changed.list(CampusModule.COURSES) }
    }

    @Test fun independentAuthorizedReadModelsAndUnavailableServices() {
        val provider = fixture { req ->
            when {
                req.url.host == "sidportal.buct.edu.cn" -> Reply("", "https://jwglxt.buct.edu.cn/sso/jziotlogin?ticket=sample")
                req.url.encodedPath == "/" || req.url.encodedPath == "/sso/jziotlogin" -> Reply("<html>已认证主页</html>")
                req.url.encodedPath.contains("index_cxDbsy") -> Reply("""{"items":[{"id":"1","xxbt":"模拟调课","xxnr":"周一","cjsj":"2026-11-11"}]}""")
                req.url.encodedPath.contains("getYktOrBook") -> Reply("""{"result":"1","data":{"count":1,"list":[{"tsmc":"模拟图书","hsrq":"2026-12-20"}]}}""")
                req.url.encodedPath.contains("getJxz") -> Reply("""{"result":"1","data":{"jxz":"12","retStr":[{"xn":"2026","xq":"1","ksrq":"2026-09-01","jsrq":"2027-01-01","sfdqxq":"1"}]}}""")
                req.url.queryParameter("title") == "stu_pe_score" -> Reply("""<table id="searchtermresults"><tr><td>2026</td><td>秋</td><td>模拟体育</td><td>88</td></tr></table>""")
                req.url.queryParameter("title") == "stu_ht_score" -> Reply("<main id='mainContent'>暂无数据</main>")
                req.url.encodedPath == "/cgi-bin/rad_user_info" -> Reply("""buctDesktopStatus({"error":"ok","user_name":"other-network-user","online_ip":"192.0.2.7","user_balance":88});""")
                else -> error("Unexpected fixture")
            }
        }
        assertEquals("模拟调课", provider.list(CampusModule.NOTICES).single().title)
        assertEquals("模拟图书", provider.list(CampusModule.LIBRARY).single().title)
        assertTrue(provider.list(CampusModule.CALENDAR).single().detail.contains("第 12 周"))
        assertEquals("模拟体育", provider.list(CampusModule.SPORTS).single().title)
        assertTrue(provider.list(CampusModule.FITNESS).isEmpty())
        val status = provider.list(CampusModule.NETWORK_FEES).single()
        assertTrue(status.title.contains("已通过"))
        assertFalse(status.toString().contains("other-network-user") || status.toString().contains("192.0.2.7") || status.toString().contains("88"))
        for (module in listOf(CampusModule.CARD, CampusModule.ELECTRICITY)) {
            assertThrows(CampusUnavailable::class.java) { provider.list(module) }
        }
    }

    @Test fun secondClassReadsTheAuthenticatedStudentsScores() {
        val provider = fixture { req ->
            when (req.url.encodedPath) {
                "/login" -> Reply("", "https://scs.buct.edu.cn/commonLogin?ticket=sample")
                "/sys/casLogin" -> Reply("""{"code":200,"data":"scs-fixture"}""")
                "/tStudent/getLoginStudentAllScore" -> {
                    assertEquals("scs-fixture", req.header("App-Token"))
                    assertEquals(0, req.url.querySize)
                    Reply("""{"code":200,"data":[{"mc":"合成年","year":1,"terms":[{"id":1,"mc":"秋季","totalScore":89}]}]}""")
                }
                else -> error("Unexpected SCS fixture")
            }
        }
        assertTrue(provider.list(CampusModule.SECOND_CLASS).single().detail.contains("89"))
    }

    @Test fun portalNewsUsesFourSchoolColumnsAndOfflinePlainText() {
        val seen = mutableSetOf<String>()
        var offline = false
        val provider = fixture { req ->
            if (offline) throw IOException("offline")
            if (req.url.host == "i.buct.edu.cn") Reply("<html>门户</html>")
            else {
                assertEquals("mnews.buct.edu.cn", req.url.host)
                assertEquals("/mobile/getPortalArticleList16ByUser.rst", req.url.encodedPath)
                val column = req.url.queryParameter("columnId")!!
                seen += column
                val contents = when (column) {
                    "100011562" -> """[{"id":"21","title":"合成校闻","content":"<p>第一段</p><img src='https://outside.invalid/a'><script>bad()</script><p>第二段</p>","linkUrl":"https://example.buct.edu.cn/news/21.htm"}]"""
                    "100011560" -> """[{"id":"22","title":"合成公告","summary":"校方摘要","linkUrl":"https://outside.invalid/x.htm"}]"""
                    else -> "[]"
                }
                Reply("""{"result":"1","data":{"articles":$contents}}""", type = "application/json")
            }
        }
        val live = provider.list(CampusModule.NEWS)
        assertEquals(setOf("100011560","100011559","100011558","100011562"), seen)
        val article = live.single { it.title == "合成校闻" }
        val detail = provider.detail(CampusModule.NEWS, article.id).single()
        assertEquals("第一段\n第二段", detail.detail)
        assertEquals("https://example.buct.edu.cn/news/21.htm", detail.officialUrl)
        val summary = live.single { it.title == "合成公告" }
        assertTrue(summary.articleText.contains("校方提供的摘要"))
        assertEquals("", summary.officialUrl)
        if (System.getProperty("os.name").startsWith("Windows")) {
            val repo = CampusRepository(temp.root.toPath(), "news-local", provider)
            assertEquals(CampusOrigin.LIVE, repo.refresh(CampusModule.NEWS).origin)
            offline = true
            val reopened = CampusRepository(temp.root.toPath(), "news-local", provider)
            val cached = reopened.refreshDetail(CampusModule.NEWS, article.id)
            assertEquals(CampusOrigin.CACHED, cached.origin)
            assertEquals(detail, cached.rows.single())
        }
    }

    @Test fun callbackUpgradeOnlyNavigatesApprovedGetRequestsOverTls() {
        val host = "i.buct.edu.cn"
        var location = "http://$host/target"
        val seen = mutableListOf<okhttp3.Request>()
        val client = okhttp3.OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            seen += req
            okhttp3.Response.Builder().request(req).protocol(okhttp3.Protocol.HTTP_1_1)
                .code(if (req.url.encodedPath == "/target") 200 else 302).message("fixture")
                .header("Location", location).body("ok".toResponseBody()).build()
        }.build()
        val http = CampusTransport(client)
        fun start() = http.openSession("https://$host/start", setOf(host), setOf(host))
        assertEquals("/target", start().url.encodedPath)
        assertTrue(seen.all { it.url.isHttps && it.url.port == 443 && it.method == "GET" })
        for (bad in listOf("http://unrelated.invalid/target", "http://name@$host/target", "http://$host:8000/target")) {
            seen.clear()
            location = bad
            org.junit.Assert.assertThrows(CampusUnavailable::class.java) { start() }
            assertEquals(1, seen.size)
        }
        seen.clear()
        org.junit.Assert.assertThrows(CampusUnavailable::class.java) {
            http.openSession("http://$host/start", setOf(host), setOf(host))
        }
        assertTrue(seen.isEmpty())
        location = "http://$host/target"
        org.junit.Assert.assertThrows(CampusUnavailable::class.java) {
            val request = okhttp3.Request.Builder().url("https://$host/start").post(okhttp3.FormBody.Builder().build()).build()
            http.execute(request, setOf(host), authNavigation = true, upgradeRedirectHosts = setOf(host))
        }
        assertEquals(1, seen.size)
    }

    @Test fun webVpnOfficialBrowserEntryAndSeparateDesktopSignInEvidence() {
        var hasTicket = true
        val jar = object : okhttp3.CookieJar {
            override fun saveFromResponse(url: okhttp3.HttpUrl, cookies: List<okhttp3.Cookie>) {}
            override fun loadForRequest(url: okhttp3.HttpUrl): List<okhttp3.Cookie> =
                if (hasTicket && url.host == "w.buct.edu.cn") listOf(okhttp3.Cookie.Builder().name("wengine_vpn_ticketw_buct_edu_cn")
                    .value("offline-fixture").hostOnlyDomain(url.host).secure().build()) else emptyList()
        }
        var starts = 0
        val provider = fixture(jar) { req ->
            assertEquals("GET", req.method)
            when {
                req.url.host == "sidportal.buct.edu.cn" -> {
                    assertEquals("https://w.buct.edu.cn/login?cas_login=true", req.url.queryParameter("service"))
                    Reply("", "https://w.buct.edu.cn/login?cas_login=true&ticket=local")
                }
                req.url.host == "w.buct.edu.cn" && req.url.encodedPath == "/login" && req.url.querySize == 0 -> { starts++; Reply("<html>WebVPN</html>") }
                req.url.host == "w.buct.edu.cn" && req.url.encodedPath == "/login" -> Reply("", "https://w.buct.edu.cn/portal")
                req.url.host == "w.buct.edu.cn" && req.url.encodedPath == "/portal" -> Reply("<html>学校资源 <a href='/logout'>退出登录</a></html>")
                else -> error("Unexpected host or path")
            }
        }
        val root = temp.root.toPath()
        val entry = CampusRepository(root, "vpn", provider).load(CampusModule.WEBVPN)
        assertEquals(CampusOrigin.NEVER, entry.origin)
        assertEquals(WEBVPN_LOGIN_URL, entry.rows.single().officialUrl)
        assertEquals(0, starts)
        val live = provider.list(CampusModule.WEBVPN)
        assertTrue(live.first().title.contains("已确认"))
        assertEquals(WEBVPN_LOGIN_URL, live.last().officialUrl)
        hasTicket = false
        assertTrue(provider.list(CampusModule.WEBVPN).first().detail.contains("未确认"))
        assertEquals(2, starts)
    }

    @Test fun informationPagesValidateCachedRowsAgainBeforeBrowserHandoff() {
        fun page(module: CampusModule, link: String) = schoolInformationPage(module, CampusRow("合成入口", officialUrl = link))
        val article = "https://news.buct.edu.cn/info/1001/1043.htm"
        assertEquals(article, page(CampusModule.NEWS, "$article#section")?.toString())
        for (link in listOf("https://reader:fixture@news.buct.edu.cn/info/1.htm", "$article?ticket=sample",
            "https://news.buct.edu.cn/x%3Bsession=sample/1.htm", "https://news.buct.edu.cn:8443/info/1.htm",
            "https://buct.edu.cn.example.invalid/news.htm", "http://news.buct.edu.cn/info/1.htm", WEBVPN_LOGIN_URL)) {
            assertNull(page(CampusModule.NEWS, link))
        }
        assertEquals(WEBVPN_LOGIN_URL, page(CampusModule.WEBVPN, WEBVPN_LOGIN_URL)?.toString())
        assertNull(page(CampusModule.WEBVPN, "$WEBVPN_LOGIN_URL?service=sample"))
        assertNull(page(CampusModule.WEBVPN, article))
        assertNull(page(CampusModule.MAIL, article))
    }

    @Test fun practiceUsesSessionSpecificKeyAndOnlyQueriesOwnStudyRecords() {
        val pair = java.security.KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val key = java.util.Base64.getEncoder().encodeToString(pair.public.encoded)
        val reads = mutableSetOf<String>()
        val provider = fixture { req ->
            val path = req.url.encodedPath
            when (path) {
                "/login" -> Reply("", "https://sjcx.buct.edu.cn/#/product/cas?token=local-fixture")
                "/config/sys/login/permissions/cas/login" -> Reply("""{"code":200,"data":{"random":"$key","yearterm":"example"}}""")
                else -> {
                    assertEquals("POST", req.method)
                    assertEquals("local-fixture", req.header("Authorization"))
                    val nonce = javax.crypto.Cipher.getInstance("RSA/ECB/PKCS1Padding").run {
                        init(javax.crypto.Cipher.DECRYPT_MODE, pair.private)
                        doFinal(java.util.Base64.getDecoder().decode(req.header("Cnonce")))
                    }
                    val payload = if (req.url.queryParameter("menuId") == "9900") "menuId=9900" else "currentPage=1pageSize=100"
                    val expected = javax.crypto.Mac.getInstance("HmacSHA256").run {
                        init(javax.crypto.spec.SecretKeySpec(nonce, "HmacSHA256"))
                        java.util.HexFormat.of().withUpperCase().formatHex(doFinal(payload.toByteArray()))
                    }
                    assertEquals(expected, req.header("Xtsign"))
                    reads.add(path.substringAfterLast('/'))
                    if (path.endsWith("listStuReportPage")) Reply("""{"code":200,"data":{"list":[{"course_id":"1","course_name":"模拟实践","course_exp":[{"exp_id":"2","exp_name":"模拟实验","state":2}]}]}}""")
                    else Reply("""{"code":200,"data":{"list":[]}}""")
                }
            }
        }
        assertEquals("模拟实验", provider.list(CampusModule.PRACTICE).single().title)
        assertEquals(setOf("listStuMenuByProduct", "listStuReportPage", "listStuTimePage", "listStuScorePage"), reads)
    }

    @Test fun failedAttachmentKeepsExistingFileAndCleansPartial() {
        val provider = object : CampusProvider {
            override fun list(module: CampusModule) = emptyList<CampusRow>()
            override fun attachment(id: String, part: String, output: java.io.OutputStream, progress: (Long, Long?) -> Unit) {
                output.write(1)
                throw IOException("fixture")
            }
        }
        val target = temp.newFile("keep.txt").toPath()
        Files.writeString(target, "old")
        val repo = CampusRepository(temp.root.toPath(), "demo", provider)
        assertThrows(IOException::class.java) { repo.downloadMailAttachment("sample", "2", target, allowReplace = true) }
        assertEquals("old", Files.readString(target))
        assertEquals(listOf("keep.txt"), temp.root.list()!!.toList())
    }
}
