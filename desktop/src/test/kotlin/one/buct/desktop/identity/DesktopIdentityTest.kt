package one.buct.desktop.identity

import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import okio.Buffer
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.net.SocketAddress
import java.nio.file.Files
import java.security.KeyPairGenerator
import java.util.Base64
import javax.net.SocketFactory
import kotlin.test.*

class DesktopIdentityTest {
    /** All DNS and sockets are restricted to this loopback TLS fixture. */
    private class School(private val sms: Boolean = false, val dangerousRedirect: Boolean = false) : AutoCloseable {
        private val loop = InetAddress.getByName("127.0.0.1")
        private val cert = HeldCertificate.Builder().commonName("offline fixture")
            .addSubjectAlternativeName(portal.host).addSubjectAlternativeName(teaching.host)
            .addSubjectAlternativeName("gmis.buct.edu.cn").build()
        private val graduateKey by lazy {
            Base64.getEncoder().encodeToString(KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair().public.encoded)
        }
        private val server = MockWebServer()
        val visits = mutableListOf<Pair<String, String>>()
        @Volatile var rejectGrades = false
        val client: OkHttpClient
        init {
            val ssl = HandshakeCertificates.Builder().heldCertificate(cert).build()
            server.useHttps(ssl.sslSocketFactory(), false)
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val url = request.requestUrl!!
                    val path = url.encodedPath
                    val cookie = request.getHeader("Cookie").orEmpty()
                    synchronized(visits) { visits += path to cookie }
                    val form = request.body.readUtf8()
                    fun page(body: String) = MockResponse().setBody(body)
                    fun redirect(loc: String) = MockResponse().setResponseCode(302).setHeader("Location", loc)
                    return when {
                        path == "/login" && request.method == "GET" ->
                            page("<p id='login-page-flowkey'>step-1</p><p id='login-croypto'>AAAAAAAAAAAAAAAAAAAAAA==</p>")
                                .setHeader("Set-Cookie", "sid=portal-fixture; Path=/; Secure; HttpOnly")
                        path == "/login" && request.method == "POST" && !cookie.contains("sid=portal-fixture") ->
                            MockResponse().setResponseCode(401)
                        path == "/login" && dangerousRedirect -> redirect("https://denied.invalid/next")
                        path == "/login" && sms && form.contains("UsernamePassword") ->
                            page("<p id='sso-second'>true</p><p id='phone-number'>123****0042</p><p id='login-page-flowkey'>step-2</p>")
                        path == "/login" && sms && !form.contains("execution=step-2") -> MockResponse().setResponseCode(400)
                        path == "/login" -> redirect(teaching.resolve("/sso/jziotlogin?ticket=synthetic").toString())
                        path.endsWith("/publicNoToken/generate") ->
                            MockResponse().setBody(Buffer().write(Base64.getDecoder().decode(
                                "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+/1ZkAAAAASUVORK5CYII=")))
                        path.contains("/sendCheckCaptcha/") || path.endsWith("/sms/verify") ->
                            if (request.getHeader("Csrf-Key").isNullOrEmpty()) MockResponse().setResponseCode(403)
                            else page("""{"code":200}""")
                        path == "/sso/jziotlogin" -> redirect("/jwglxt/xtgl/index_initMenu.html")
                            .setHeader("Set-Cookie", "school=teaching-fixture; Path=/jwglxt; Secure; HttpOnly")
                        path.endsWith("/xtgl/index_initMenu.html") -> page("<html>教务首页</html>")
                        path.contains("/kbcx/") && cookie.contains("school=teaching-fixture") -> page(
                            """{"kbList":[{"kcmc":"合成课程","xqj":"2","jcs":"1-2,5","xm":"教师甲","cdmc":"A101","zcd":"1-8周"}]}""")
                        path.contains("/cjcx/") && rejectGrades -> redirect("/jwglxt/xtgl/login_slogin.html")
                        path.contains("/cjcx/") && cookie.contains("school=teaching-fixture") && form.contains("xqm=12") ->
                            page("""{"items":[{"kcmc":"离线校验","cj":"合格","xf":"2"}],"totalPage":1}""")
                        path.contains("/kwgl/") ->
                            page("""{"items":[{"kcmc":"合成考试","kssj":"2026-06-01 08:00","cdmc":"A101","zwh":"10"}]}""")
                        path.contains("/design/") -> page("""{"rows":[
                            {"kcmc":"合成考试","kssj":"2026-06-01 08:00","xnmc":"2025-2026","xq":"2"},
                            {"kcmc":"其他学期","xnmc":"2024-2025","xq":"1"}]}""")
                        path.contains("/cdjy/") && form.contains("zcd=4") && form.contains("jcd=8") ->
                            page("""{"items":[{"cd_id":"r1","cdmc":"空教室","xqmc":"北区","zws":"60"},
                                {"cdmc":"已预约","sfybyy":"1"}]}""")
                        path.endsWith("/xsxyqk_cxXsxyqkIndex.html") -> page("""
                            <input name="xh_id" value="fixture-student"><input name="cjlrxn" value="2025"><input name="cjlrxq" value="2">
                            <script>var tree = "<div fxfyqjd_id=''><div xfyqjd_id='AABBCC'><p class='title1' yxxf='4' yqzdxf='10'>" +
                                "专业必修</p></div></div>";</script>""")
                        path.endsWith("/xsxyqk_cxJxzxjhxfyqKcxx.html") && form.contains("xh_id=fixture-student") ->
                            page("""[{"KCMC":"化学基础","KCH":"S001","XDZT":"4","XF":"2","MAXCJ":"合格"}]""")
                        path == "/home/stulogin" -> page("<input id='pubkey' value='$graduateKey'>")
                        path == "/home/verificationcode" -> MockResponse().setBody(Buffer().write(byteArrayOf(-119,80,78,71,13,10,26,10)))
                        path == "/home/stulogin_do" -> page("""{"jg":"1"}""")
                            .setHeader("Set-Cookie","graduate=session-fixture; Path=/; Secure; HttpOnly")
                        path.startsWith("/student/") && !cookie.contains("graduate=session-fixture") -> MockResponse().setResponseCode(401)
                        path.endsWith("/getxscardinfo") -> page("""[{"xh":"graduate-fixture"}]""")
                        path.endsWith("/bindterm") -> page("""[{"termcode":"42","termname":"2025-2026 春季学期"}]""")
                        path.endsWith("/py_kbcx_ew") && form.contains("termcode=42") -> page("""{"rows":[
                            {"mc":"第1节","z1":"合成研究生课[1-5周] 教师乙[B01]"},{"mc":"第2节","z1":"合成研究生课[1-5周] 教师乙[B01]"}]}""")
                        path.endsWith("/xscjcx_list") -> page("""{"xwklist":[{"kcmc":"合成高等课程","cj":"通过","kcxf":"3"}]}""")
                        else -> MockResponse().setResponseCode(404)
                    }
                }
            }
            server.start(loop, 0)
            val trust = HandshakeCertificates.Builder().addTrustedCertificate(cert.certificate).build()
            val loopOnly = object : SocketFactory() {
                override fun createSocket() = object : Socket() {
                    override fun connect(endpoint: SocketAddress, timeout: Int) {
                        val inet = endpoint as InetSocketAddress
                        check(inet.address == loop && inet.port == 443)
                        super.connect(InetSocketAddress(loop, server.port), timeout)
                    }
                }
                override fun createSocket(host: String, port: Int): Socket = error("unexpected socket")
                override fun createSocket(host: String, port: Int, local: InetAddress, localPort: Int): Socket = error("unexpected socket")
                override fun createSocket(host: InetAddress, port: Int): Socket = error("unexpected socket")
                override fun createSocket(host: InetAddress, port: Int, local: InetAddress, localPort: Int): Socket = error("unexpected socket")
            }
            client = OkHttpClient.Builder().proxy(Proxy.NO_PROXY).dns(object : Dns {
                override fun lookup(hostname: String): List<InetAddress> {
                    check(hostname == portal.host || hostname == teaching.host || hostname == "gmis.buct.edu.cn")
                    return listOf(loop)
                }
            }).socketFactory(loopOnly).sslSocketFactory(trust.sslSocketFactory(), trust.trustManager).build()
        }
        override fun close() { server.shutdown() }
    }

    @Test fun normalLoginSmsAndReadOnlyQueriesUseIsolatedCookies() {
        School(sms = true).use { school ->
            val dir = Files.createTempDirectory("identity-synthetic-")
            try {
                val identity = DesktopIdentity(dir, school.client)
                val password = "synthetic-fixture".toCharArray()
                val challenge = assertIs<LoginStep.SmsCaptcha>(identity.login("studentA", password, false))
                assertTrue(password.all { it == '\u0000' })
                assertEquals("尾号 0042", challenge.phoneHint)
                assertIs<LoginStep.SmsCode>(identity.sendSms("AB12"))
                assertEquals(LoginStep.SignedIn("studentA"), identity.submitSms("123456"))
                val entries = identity.schedule("studentA", 2026, 2)
                assertEquals(listOf(1, 5), entries.map { it.startPeriod })
                assertEquals("合格", identity.grades("studentA", 2026, 2).single().score)
                val exam = identity.exams("studentA",2025,2).single()
                assertEquals("A101",exam.location)
                assertEquals("10",exam.seat)
                assertEquals(60,identity.emptyClassrooms("studentA",2025,2,3,1,4,2).single().seats)
                val module = identity.curriculum("studentA").single()
                assertEquals("专业必修",module.name)
                val course = identity.curriculumCourses("studentA",module.id).single()
                assertEquals("已修通过",course.status)
                assertFailsWith<IllegalArgumentException> { identity.curriculumCourses("studentA","other-student-module") }
                assertFailsWith<SessionExpiredException> { identity.accountHttpClient("studentB") }
                assertTrue(school.visits.none { (path, c) -> path.startsWith("/jwglxt") && "portal-fixture" in c })
                school.rejectGrades = true
                assertFailsWith<SessionExpiredException> { identity.grades("studentA", 2026, 2) }
                val old = identity.accountHttpClient("studentA")
                identity.signOut("studentA")
                assertFailsWith<SessionExpiredException> { old.newCall(Request.Builder().url(teaching).build()).execute().close() }
                assertTrue(identity.accounts().isEmpty())
            } finally { dir.toFile().deleteRecursively() }
        }
    }

    @Test fun foreignRedirectStopsBeforeConnection() {
        School(dangerousRedirect = true).use { school ->
            val dir = Files.createTempDirectory("identity-redirect-fixture-")
            try {
                val identity = DesktopIdentity(dir, school.client)
                assertFailsWith<IOException> { identity.login("fixture", "secret".toCharArray(), false) }
                assertEquals(listOf("/login","/login"), school.visits.map { it.first })
                assertTrue(identity.accounts().isEmpty())
            } finally { dir.toFile().deleteRecursively() }
        }
    }

    @Test fun graduateRequiresSeparateCaptchaIdentityAndKeepsAllTermGradesUnlabelled() {
        School().use { school ->
            val dir = Files.createTempDirectory("graduate-synthetic-")
            try {
                val ug = DesktopIdentity(dir,school.client)
                val grad = GraduateIdentity(dir,school.client)
                ug.login("graduate-fixture","secret".toCharArray(),false)
                assertFailsWith<SessionExpiredException> { grad.grades("graduate-fixture") }
                val password = "synthetic-graduate".toCharArray()
                assertIs<LoginStep.PasswordCaptcha>(grad.login("graduate-fixture",password,false))
                assertTrue(password.all { it == '\u0000' })
                assertEquals(LoginStep.SignedIn("graduate-fixture"),grad.submitCaptcha("1234"))
                val entry = grad.schedule("graduate-fixture",2025,2).single()
                assertEquals(1..2,entry.startPeriod..entry.endPeriod)
                assertEquals("B01",entry.location)
                assertEquals("",grad.grades("graduate-fixture").single().term)
                assertFailsWith<IOException> { grad.schedule("graduate-fixture",2025,1) }
                grad.deactivate()
                assertFailsWith<SessionExpiredException> { grad.grades("graduate-fixture") }
            } finally { dir.toFile().deleteRecursively() }
        }
    }

    @Test fun currentUserDpapiRestoreAndTwoAccountSeparation() {
        assumeTrue(System.getProperty("os.name").startsWith("Windows"))
        School().use { school ->
            val dir = Files.createTempDirectory("identity-dpapi-fixture-")
            try {
                val first = DesktopIdentity(dir, school.client)
                first.login("synthetic-A", "secret-A".toCharArray(), true)
                val old = first.accountHttpClient("synthetic-A")
                first.deactivate()
                assertTrue(first.restore("synthetic-A"))
                first.login("synthetic-B", "secret-B".toCharArray(), true)
                assertFailsWith<SessionExpiredException> { old.newCall(Request.Builder().url(teaching).build()).execute().close() }
                val reopened = DesktopIdentity(dir, school.client)
                assertEquals(listOf("synthetic-A","synthetic-B"), reopened.accounts())
                assertTrue(reopened.restore("synthetic-A"))
                assertEquals("合成课程", reopened.schedule("synthetic-A", 2026, 1).first().name)
                assertFailsWith<SessionExpiredException> { reopened.schedule("synthetic-B", 2026, 1) }
                Files.newDirectoryStream(dir.resolve("sessions")).use { files -> files.forEach { file ->
                    val bytes = Files.readAllBytes(file).toString(Charsets.ISO_8859_1)
                    assertFalse("synthetic-" in bytes || "teaching-fixture" in bytes || "secret-" in bytes)
                } }
                reopened.signOut("synthetic-A")
                assertEquals(listOf("synthetic-B"), reopened.accounts())
            } finally { dir.toFile().deleteRecursively() }
        }
    }

    @Test fun localEnrollmentChecklistIsAccountScopedAndDoesNotSubmit() {
        assumeTrue(System.getProperty("os.name").startsWith("Windows"))
        val dir = Files.createTempDirectory("desktop-enrollment-fixture")
        try {
            val queue = EnrollmentQueue(dir)
            val entry = queue.add("ug|fixture","课程甲","1 班",EnrollmentOperation.ENROLL)
            assertEquals(entry,queue.add("ug|fixture","课程甲","1 班",EnrollmentOperation.ENROLL))
            assertTrue(queue.list("graduate|fixture").isEmpty())
            assertEquals(listOf(entry),EnrollmentQueue(dir).list("ug|fixture"))
            queue.remove("ug|fixture",entry.id)
            assertTrue(queue.list("ug|fixture").isEmpty())
        } finally { dir.toFile().deleteRecursively() }
    }
}
