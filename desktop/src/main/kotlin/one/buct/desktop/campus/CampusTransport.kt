package one.buct.desktop.campus

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CharacterCodingException

internal const val CAS_HOST = "sidportal.buct.edu.cn"
internal data class CampusResponse(val url: HttpUrl, val text: String)

/** Uses the account's cookie jar. No caller-supplied headers or POST bodies survive redirects. */
internal class CampusTransport(sessionClient: OkHttpClient) {
    private val client = sessionClient.newBuilder().followRedirects(false).followSslRedirects(false).build()
    fun cas(service: String): String = "https://$CAS_HOST/login".toHttpUrl().newBuilder()
        .addQueryParameter("service", service).build().toString()

    fun get(url: String, hosts: Set<String>): CampusResponse =
        execute(Request.Builder().url(url).build(), hosts)

    fun execute(
        request: Request,
        hosts: Set<String>,
        authNavigation: Boolean = false,
        htmlRedirects: Boolean = true,
        allowLoginForm: Boolean = false,
        allowedPath: (HttpUrl) -> Boolean = { true },
        upgradeRedirectHosts: Set<String> = emptySet(),
        stopAt: (HttpUrl) -> Boolean = { false }
    ): CampusResponse {
        fun redirected(from: HttpUrl, location: String): HttpUrl {
            val url = from.resolve(location) ?: throw CampusUnavailable("学校返回了无效的跳转地址")
            return if (authNavigation && url.scheme == "http" && url.port == 80 &&
                url.encodedUsername.isEmpty() && url.encodedPassword.isEmpty() &&
                url.host in hosts && url.host in upgradeRedirectHosts) {
                url.newBuilder().scheme("https").port(443).build()
            } else url
        }
        var next = request
        repeat(14) {
            val url = next.url
            if (!url.isHttps || url.port != 443 || url.host !in hosts || url.username.isNotEmpty() || url.password.isNotEmpty() || !allowedPath(url)) {
                throw CampusUnavailable("服务跳转离开允许的 HTTPS 站点")
            }
            if (stopAt(url)) return CampusResponse(url, "")
            client.newCall(next).execute().use { response ->
                if (response.code in setOf(301, 302, 303, 307, 308)) {
                    if (!authNavigation || next.method != "GET") throw CampusUnavailable("业务会话已过期，请重新登录")
                    val target = response.header("Location")?.let { redirected(url, it) } ?: throw CampusUnavailable("服务重定向无效")
                    next = Request.Builder().url(target).build()
                    return@repeat
                }
                if (!response.isSuccessful) throw CampusUnavailable("学校服务返回 HTTP ${response.code}", response.code)
                val body = response.body ?: throw CampusUnavailable("学校服务未返回内容")
                val source = body.source()
                if (body.contentLength() > MAX_BYTES || source.request(MAX_BYTES + 1)) throw CampusUnavailable("学校响应超过大小限制")
                val bytes = source.readByteArray()
                val text = decode(bytes, body.contentType()?.charset())
                val html = text.trimStart().startsWith("<")
                if (url.host == CAS_HOST || (!allowLoginForm && html && Jsoup.parse(text.take(12_000)).selectFirst("input[type=password],#login-page-flowkey") != null)) {
                    throw CampusUnavailable("登录已过期或需在学校完成额外身份验证")
                }
                if (authNavigation && htmlRedirects && html && text.length < 8192) {
                    val jsLocation = HTML_REDIRECT.find(text)?.groupValues?.get(1)
                    val metaLocation = Jsoup.parse(text).selectFirst("meta[http-equiv=refresh]")?.attr("content")
                        ?.substringAfter("url=", "")?.trim()?.trim(39.toChar(), '"')?.takeIf { it.isNotEmpty() }
                    val redirect = (jsLocation ?: metaLocation)?.let { redirected(url, it) }
                    if (redirect != null && redirect != url) {
                        next = Request.Builder().url(redirect).build()
                        return@repeat
                    }
                }
                return CampusResponse(url, text)
            }
        }
        throw CampusUnavailable("学校登录跳转次数过多")
    }

    fun openSession(
        entry: String, hosts: Set<String>, upgradeRedirectHosts: Set<String> = emptySet(),
        allowedPath: (HttpUrl) -> Boolean = { true }, stopAt: (HttpUrl) -> Boolean = { false }
    ) = execute(Request.Builder().url(entry).build(), hosts + CAS_HOST, authNavigation = true,
        allowedPath = allowedPath, upgradeRedirectHosts = upgradeRedirectHosts, stopAt = stopAt)

    private var verifiedTicket: okhttp3.Cookie? = null
    private var verifiedAt = 0L

    private fun vpnTicket() = client.cookieJar.loadForRequest("https://w.buct.edu.cn/".toHttpUrl()).firstOrNull {
        it.name == "wengine_vpn_ticketw_buct_edu_cn" && it.value.isNotBlank() && it.expiresAt > System.currentTimeMillis()
    }

    @Synchronized private fun verifyWebVpn(reuseRecent: Boolean = false): Boolean {
        val current = vpnTicket()
        if (reuseRecent && current != null && current == verifiedTicket &&
            System.nanoTime() - verifiedAt in 0L..60_000_000_000L) return true
        verifiedTicket = null
        val host = "w.buct.edu.cn"
        client.newCall(Request.Builder().url(WEBVPN_LOGIN_URL).build()).execute().use { response ->
            if (response.code !in 200..399) throw CampusUnavailable("学校 WebVPN 登录入口暂不可达")
        }
        val callback = "$WEBVPN_LOGIN_URL?cas_login=true"
        val page = openSession(cas(callback), setOf(host))
        if (page.url.host != host) throw CampusUnavailable("学校 WebVPN 尚未完成标准登录")
        if (page.url.encodedPath.startsWith("/wengine-vpn/failed")) throw CampusUnavailable("学校 WebVPN 返回登录失败，请在浏览器完成学校验证")
        val ticket = vpnTicket()
        val dashboard = page.url.encodedPath == "/" && Jsoup.parse(page.text).let { doc ->
            listOf("portal.js", "collection.js").all { name ->
                doc.select("script[src]").any { it.attr("src").substringBefore('?') == "/wengine-vpn/js/js/$name" }
            }
        }
        val verified = ticket != null && !page.url.encodedPath.contains("login", ignoreCase = true) &&
            (dashboard || page.text.contains("注销") || page.text.contains("退出登录") || page.text.contains("logout", ignoreCase = true))
        if (verified) {
            verifiedTicket = ticket
            verifiedAt = System.nanoTime()
        }
        return verified
    }

    fun webVpnStatus(): CampusRow {
        val verified = verifyWebVpn()
        val note = if (verified) "学校返回已登录的 WebVPN 页面，访问范围由学校授权。" else
            "学校入口已响应，未确认此桌面账号具有 WebVPN 访问权限。可在浏览器中完成学校验证。"
        return CampusRow(if (verified) "已确认学校 WebVPN 会话" else "学校 WebVPN 入口可达", note)
    }

    // The mobile client and the school gateway use these fixed HTTPS routes for the two services.
    fun campusRead(request: Request, direct: () -> CampusResponse): CampusResponse {
        val url = request.url
        val news = url.host == "mnews.buct.edu.cn" && url.encodedPath == "/mobile/getPortalArticleList16ByUser.rst"
        val secondClass = url.host == "eapi.buct.edu.cn" && url.encodedPath in setOf("/sys/casLogin", "/tStudent/getLoginStudentAllScore")
        require(request.method == "GET" && url.isHttps && url.port == 443 && url.username.isEmpty() &&
            url.password.isEmpty() && (news || secondClass))
        try {
            return direct()
        } catch (e: java.io.IOException) {
            val causes = generateSequence<Throwable>(e) { it.cause }.toList()
            val beforeRequest = e is java.net.UnknownHostException || e is java.net.ConnectException ||
                (e is javax.net.ssl.SSLHandshakeException && causes.any { it is java.io.EOFException || it is java.net.SocketException })
            if (!beforeRequest || causes.any { it is java.security.cert.CertificateException || it is javax.net.ssl.SSLPeerUnverifiedException }) throw e
        }

        if (!verifyWebVpn(reuseRecent = true)) throw CampusUnavailable("直连失败，学校 WebVPN 尚未确认当前登录权限")
        val gateway = "w.buct.edu.cn"
        val route = if (news) NEWS_GATEWAY else SECOND_CLASS_GATEWAY
        fun viaGateway(source: HttpUrl) = source.newBuilder().host(gateway).encodedPath(route + source.encodedPath).build()
        val target = viaGateway(url)
        if (!news) return execute(request.newBuilder().url(target).build(), setOf(gateway),
            htmlRedirects = false, allowedPath = { it == target }).copy(url = url)

        fun challenge(next: HttpUrl) = next.host == gateway && next.encodedPath == NEWS_CAS_GATEWAY &&
            next.queryParameterNames == setOf("service") && next.queryParameterValues("service") == listOf(url.toString())
        fun newsGet(address: HttpUrl): CampusResponse = execute(request.newBuilder().url(address).build(), setOf(gateway),
            authNavigation = true, htmlRedirects = false, allowedPath = { it == address || it == target || challenge(it) },
            stopAt = ::challenge)
        var page = newsGet(target)
        if (challenge(page.url)) {
            fun callback(next: HttpUrl): Boolean = next.host == url.host && next.queryParameterValues("ticket").size == 1 &&
                !next.queryParameter("ticket").isNullOrBlank() && next.newBuilder().removeAllQueryParameters("ticket").build() == url
            val signed = openSession(cas(url.toString()), setOf(url.host), allowedPath = {
                (it.host == CAS_HOST && it.encodedPath == "/login") || callback(it)
            }, stopAt = ::callback)
            if (!callback(signed.url)) throw CampusUnavailable("学校尚未授权读取资讯栏目")
            page = newsGet(viaGateway(signed.url))
            if (challenge(page.url)) throw CampusUnavailable("校内资讯登录未完成，请在 i 北化查看")
        }
        return page.copy(url = url)
    }

    fun downloadMail(url: HttpUrl, output: OutputStream, progress: (Long, Long?) -> Unit) {
        require(url.isHttps && url.host == "mailh.qiye.163.com" && url.port == 443 && url.encodedPath == "/js6/s")
        transfer(Request.Builder().url(url).header("Referer", "https://mailh.qiye.163.com/static/sirius-web/").build(), output, progress)
    }

    fun downloadCourse(url: HttpUrl, referer: HttpUrl, output: OutputStream, progress: (Long, Long?) -> Unit) {
        require(url.isHttps && url.host == "course.buct.edu.cn" && url.port == 443 && url.encodedPath == "/meol/common/script/download.jsp")
        require(referer.host == url.host && referer.isHttps && referer.port == 443)
        transfer(Request.Builder().url(url).header("Referer", referer.toString()).build(), output, progress)
    }

    private fun transfer(request: Request, output: OutputStream, progress: (Long, Long?) -> Unit) {
        client.newCall(request)
            .execute().use { response ->
                if (!response.isSuccessful) throw CampusUnavailable("学校服务未能返回文件")
                val body = response.body ?: throw CampusUnavailable("附件响应缺少内容")
                val type = body.contentType()
                val disposition = response.header("Content-Disposition").orEmpty()
                if (type?.subtype in setOf("html", "json") && !disposition.startsWith("attachment", ignoreCase = true)) {
                    throw CampusUnavailable("附件接口返回了登录页或错误信息")
                }
                val total = body.contentLength().takeIf { it >= 0 }
                var received = 0L
                progress(received, total)
                val buffer = ByteArray(32 * 1024)
                val input = body.byteStream()
                while (true) {
                    if (Thread.currentThread().isInterrupted) throw CampusUnavailable("下载已取消")
                    val count = input.read(buffer)
                    if (count < 0) break
                    output.write(buffer, 0, count)
                    received += count
                    progress(received, total)
                }
                if (total != null && total != received) throw CampusUnavailable("附件传输未完成")
            }
    }

    companion object {
        private const val SECOND_CLASS_GATEWAY = "/https/77726476706e69737468656265737421f5f6519569327d536a468ca88d1b203b"
        private const val NEWS_GATEWAY = "/https/77726476706e69737468656265737421fdf9448b347e6a457d1cc7a99c406d3641"
        private const val NEWS_CAS_GATEWAY = "/https/77726476706e69737468656265737421e0f85388263c26526b0b9de29d51367b9c9d/cas/login"
        private const val MAX_BYTES = 4L * 1024 * 1024
        private val HTML_REDIRECT = Regex("""(?:window\.)?location(?:\.href)?\s*=\s*['"]([^'"]+)['"]""", RegexOption.IGNORE_CASE)
        private val META_CHARSET = Regex("""<meta\b[^>]*?charset\s*=\s*['"]?([A-Za-z0-9._-]+)""", RegexOption.IGNORE_CASE)

        private fun decode(bytes: ByteArray, declared: Charset?): String {
            val ascii = String(bytes, 0, minOf(bytes.size, 2048), Charsets.ISO_8859_1)
            val meta = META_CHARSET.find(ascii)?.groupValues?.get(1)?.let { runCatching { Charset.forName(it) }.getOrNull() }
            val charset = declared ?: meta
            if (charset != null) return bytes.toString(charset)
            return try { Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString() }
            catch (e: CharacterCodingException) { bytes.toString(Charset.forName("GB18030")) }
        }
    }
}
