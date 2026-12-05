package one.buct.desktop.campus

import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.EOFException
import java.io.IOException
import java.security.cert.CertificateException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException

class CampusVpnReadContractTest {
    @Test fun interruptedDirectReadCanUseOnlyTheTwoAuthorizedSchoolGatewayReads() {
        val session = Fixture { throw interruptedHandshake() }
        val score = session.provider.list(CampusModule.SECOND_CLASS).single()
        assertTrue(score.title.contains("合成学年") && score.detail.contains("86"))
        assertTrue(session.requests.any { it.url.host == API && it.url.encodedPath == EXCHANGE })
        val vpnAuth = session.requests.indexOfFirst { it.url.host == CAS && it.url.queryParameter("service") == VPN_SERVICE }
        val vpnHome = session.requests.indexOfFirst { it.url.host == VPN && it.url.encodedPath == "/" }
        val firstGatewayRead = session.requests.indexOfFirst { it.url.host == VPN && it.url.encodedPath.startsWith(EAPI_PREFIX) }
        assertTrue(vpnAuth >= 0 && vpnHome > vpnAuth && firstGatewayRead > vpnHome)
        assertEquals(1, session.requests.count { it.url.host == CAS && it.url.queryParameter("service") == VPN_SERVICE })
        val reads = session.requests.filter { it.url.host == VPN && it.url.encodedPath.startsWith(EAPI_PREFIX) }
        assertEquals(listOf(EAPI_PREFIX + EXCHANGE, EAPI_PREFIX + SCORES), reads.map { it.url.encodedPath })
        assertEquals(setOf("ticket"), reads[0].url.queryParameterNames)
        assertEquals(SCS_TICKET, reads[0].url.queryParameter("ticket"))
        assertEquals(APP_TOKEN, reads[1].header("App-Token"))
        assertEquals(0, reads[1].url.querySize)
    }

    @Test fun directAuthorizationDenialNeverStartsWebVpnAtEitherBusinessRead() {
        for (status in listOf(401, 403)) {
            for (deniedPath in listOf(EXCHANGE, SCORES)) {
                val session = Fixture { request ->
                    if (request.url.encodedPath == deniedPath) reply(request, "{}", status)
                    else exchangeResponse(request)
                }
                assertThrows(IOException::class.java) { session.provider.list(CampusModule.SECOND_CLASS) }
                assertTrue(session.requests.any { it.url.host == API && it.url.encodedPath == deniedPath })
                session.assertNeverRouted()
            }
        }
    }

    @Test fun certificateValidationOrHostnameMismatchNeverStartsWebVpn() {
        val failures = listOf(
            SSLHandshakeException("fixture trust failure").apply { initCause(CertificateException("fixture issuer")) },
            SSLPeerUnverifiedException("fixture hostname mismatch"),
        )
        for (failure in failures) {
            val session = Fixture { throw failure }
            assertThrows(IOException::class.java) { session.provider.list(CampusModule.SECOND_CLASS) }
            assertTrue(session.requests.any { it.url.host == API })
            session.assertNeverRouted()
        }
    }

    @Test fun webVpnLandingWithoutTheSchoolTicketCannotReadBusinessData() {
        val session = Fixture(grantTicket = false) { throw interruptedHandshake() }
        assertThrows(IOException::class.java) { session.provider.list(CampusModule.SECOND_CLASS) }
        assertTrue(session.requests.any { it.url.host == CAS && it.url.queryParameter("service") == VPN_SERVICE })
        assertTrue(session.requests.none { it.url.host == VPN && it.url.encodedPath.startsWith(EAPI_PREFIX) })
    }

    @Test fun campusNetworkStatusIsAlwaysScopedToTheLocalNetwork() {
        val online = Fixture { request -> reply(request, """{"error":"ok","user_name":"synthetic-peer"}""") }
        assertTrue(online.provider.list(CampusModule.NETWORK_FEES).single().title.contains("已通过"))
        val offline = Fixture { throw interruptedHandshake() }
        assertThrows(IOException::class.java) { offline.provider.list(CampusModule.NETWORK_FEES) }
        for (session in listOf(online, offline)) {
            assertTrue(session.requests.isNotEmpty())
            assertTrue(session.requests.all { it.url.host == TREE && it.url.encodedPath == "/cgi-bin/rad_user_info" })
        }
    }

    @Test fun newsGrantReadsOnlyTheOriginallyRequestedColumn() {
        val request = Request.Builder().url("https://mnews.buct.edu.cn/mobile/getPortalArticleList16ByUser.rst" +
            "?siteId=100000251&columnId=100011560&pageSize=15&beginIndex=0&scope=0").build()
        val url = request.url
        val newsPath = "/https/77726476706e69737468656265737421fdf9448b347e6a457d1cc7a99c406d3641" + url.encodedPath
        val challengePath = "/https/77726476706e69737468656265737421e0f85388263c26526b0b9de29d51367b9c9d/cas/login"
        val article = """{"result":"1","data":{"articles":[{"id":"1","title":"合成栏目通知"}]}}"""
        for (tampered in listOf(false, true)) {
            val challengeService = if (tampered) url.newBuilder().setQueryParameter("columnId", "100011559").build() else url
            val session = Fixture(extra = { req ->
                val next = req.url
                when {
                    next.host == VPN && next.encodedPath == newsPath && next.queryParameter("ticket") == null -> {
                        assertEquals(url.encodedQuery, next.encodedQuery)
                        redirect(req, next.newBuilder().encodedPath(challengePath).query(null)
                            .addQueryParameter("service", challengeService.toString()).build().toString())
                    }
                    next.host == CAS && next.queryParameter("service") == url.toString() ->
                        redirect(req, url.newBuilder().addQueryParameter("ticket", "fixture-news-ticket").build().toString())
                    next.host == VPN && next.encodedPath == newsPath && next.queryParameter("ticket") == "fixture-news-ticket" -> {
                        assertEquals(url.encodedQuery, next.newBuilder().removeAllQueryParameters("ticket").build().encodedQuery)
                        reply(req, article)
                    }
                    else -> null
                }
            }) { error("Unexpected direct service") }
            fun read() = session.transport.campusRead(request) { throw interruptedHandshake() }
            if (tampered) {
                assertThrows(CampusUnavailable::class.java) { read() }
            } else {
                val result = read()
                assertEquals(url, result.url)
                assertEquals(article, result.text)
            }
            val newsReads = session.requests.filter { it.url.host == VPN && it.url.encodedPath == newsPath }
            assertEquals(if (tampered) 1 else 2, newsReads.size)
            assertEquals(!tampered, session.requests.any { it.url.host == CAS && it.url.queryParameter("service") == url.toString() })
            assertTrue(session.requests.none { it.url.encodedPath == challengePath })
        }
    }

    /** The terminal interceptor always returns or throws before DNS or any socket can be used. */
    private class Fixture(grantTicket: Boolean = true, extra: (Request) -> Response? = { null }, direct: (Request) -> Response) {
        val requests = mutableListOf<Request>()
        private val cookies = mutableListOf<Cookie>()
        private val jar = object : CookieJar {
            override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
                if (url.host == VPN) for (cookie in cookies.filter { it.hostOnly && it.domain == VPN && it.secure }) {
                    this@Fixture.cookies.removeAll { it.name == cookie.name && it.path == cookie.path && it.domain == cookie.domain }
                    this@Fixture.cookies.add(cookie)
                }
            }
            override fun loadForRequest(url: HttpUrl): List<Cookie> = cookies.filter { it.matches(url) }
        }
        private val client = OkHttpClient.Builder().cookieJar(jar).addInterceptor { chain ->
            val request = chain.request()
            val url = request.url
            requests += request
            assertTrue(url.isHttps && url.port == 443)
            assertEquals("GET", request.method)
            extra(request) ?: when (url.host) {
                API -> {
                    assertTrue(url.encodedPath == EXCHANGE || url.encodedPath == SCORES)
                    direct(request)
                }
                TREE -> direct(request)
                CAS -> {
                    assertEquals("/login", url.encodedPath)
                    when (url.queryParameter("service")) {
                        SCS_SERVICE -> redirect(request, "$SCS_SERVICE?ticket=$SCS_TICKET")
                        VPN_SERVICE -> redirect(request, "$VPN_SERVICE&ticket=fixture-vpn-service-ticket")
                        else -> error("Unexpected fixture CAS service")
                    }
                }
                VPN -> when (url.encodedPath) {
                    "/login" -> when {
                        url.querySize == 0 -> reply(request, "<html>学校入口</html>")
                        url.queryParameter("ticket") == "fixture-vpn-service-ticket" -> {
                            // A terminal interceptor skips OkHttp's real response-cookie bridge.
                            if (grantTicket) jar.saveFromResponse(url, listOf(Cookie.Builder()
                                .name("wengine_vpn_ticketw_buct_edu_cn").value("offline-cookie")
                                .hostOnlyDomain(VPN).path("/").secure().build()))
                            redirect(request, "https://$VPN/")
                        }
                        else -> error("Unexpected gateway callback")
                    }
                    "/" -> reply(request, "<html><a href='/logout'>退出登录</a></html>")
                    EAPI_PREFIX + EXCHANGE -> {
                        assertNotNull(jar.loadForRequest(url).singleOrNull())
                        exchangeResponse(request)
                    }
                    EAPI_PREFIX + SCORES -> {
                        assertNotNull(jar.loadForRequest(url).singleOrNull())
                        reply(request, """{"code":200,"data":[{"year":1,"mc":"合成学年","terms":[{"id":1,"mc":"秋","totalScore":86}]}]}""")
                    }
                    else -> error("Unexpected fixture gateway path")
                }
                else -> error("Unexpected fixture host")
            }
        }.build()
        val provider = LiveCampusProvider(client)
        val transport = CampusTransport(client)

        fun assertNeverRouted() {
            assertTrue(requests.none { it.url.host == VPN || (it.url.host == CAS && it.url.queryParameter("service") == VPN_SERVICE) })
        }
    }

    private companion object {
        const val CAS = "sidportal.buct.edu.cn"
        const val VPN = "w.buct.edu.cn"
        const val API = "eapi.buct.edu.cn"
        const val TREE = "tree.buct.edu.cn"
        const val SCS_SERVICE = "https://scs.buct.edu.cn/commonLogin"
        const val VPN_SERVICE = "https://w.buct.edu.cn/login?cas_login=true"
        const val SCS_TICKET = "fixture-scs-service-ticket"
        const val APP_TOKEN = "fixture-student-token"
        const val EAPI_PREFIX = "/https/77726476706e69737468656265737421f5f6519569327d536a468ca88d1b203b"
        const val EXCHANGE = "/sys/casLogin"
        const val SCORES = "/tStudent/getLoginStudentAllScore"
        fun interruptedHandshake() = SSLHandshakeException("fixture handshake stopped before response").apply {
            initCause(EOFException("fixture EOF"))
        }
        fun exchangeResponse(req: Request) = reply(req, """{"code":200,"data":"$APP_TOKEN"}""")
        fun redirect(req: Request, location: String) = reply(req, "", 302).newBuilder().header("Location", location).build()
        fun reply(req: Request, value: String, code: Int = 200): Response = Response.Builder()
            .request(req).protocol(Protocol.HTTP_1_1).code(code).message("fixture")
            .body(value.toResponseBody("text/plain; charset=utf-8".toMediaType())).build()
    }
}
