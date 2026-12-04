package one.buct.desktop.campus

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup
import java.io.OutputStream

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
        stopAt: (HttpUrl) -> Boolean = { false }
    ): CampusResponse {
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
                    val target = response.header("Location")?.let { url.resolve(it) } ?: throw CampusUnavailable("服务重定向无效")
                    next = Request.Builder().url(target).build()
                    return@repeat
                }
                if (!response.isSuccessful) throw CampusUnavailable("学校服务返回 HTTP ${response.code}")
                val body = response.body ?: throw CampusUnavailable("学校服务未返回内容")
                val source = body.source()
                if (body.contentLength() > MAX_BYTES || source.request(MAX_BYTES + 1)) throw CampusUnavailable("学校响应超过大小限制")
                val bytes = source.readByteArray()
                val text = bytes.toString(body.contentType()?.charset() ?: Charsets.UTF_8)
                val html = text.trimStart().startsWith("<")
                if (url.host == CAS_HOST || (!allowLoginForm && html && Jsoup.parse(text.take(12_000)).selectFirst("input[type=password],#login-page-flowkey") != null)) {
                    throw CampusUnavailable("登录已过期或需在学校完成额外身份验证")
                }
                if (authNavigation && htmlRedirects && html && text.length < 8192) {
                    val jsLocation = HTML_REDIRECT.find(text)?.groupValues?.get(1)
                    val metaLocation = Jsoup.parse(text).selectFirst("meta[http-equiv=refresh]")?.attr("content")
                        ?.substringAfter("url=", "")?.trim()?.trim(39.toChar(), '"')?.takeIf { it.isNotEmpty() }
                    val redirect = (jsLocation ?: metaLocation)?.let(url::resolve)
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

    fun openSession(entry: String, hosts: Set<String>, stopAt: (HttpUrl) -> Boolean = { false }) =
        execute(Request.Builder().url(entry).build(), hosts + CAS_HOST, authNavigation = true, stopAt = stopAt)

    fun downloadMail(url: HttpUrl, output: OutputStream, progress: (Long, Long?) -> Unit) {
        require(url.isHttps && url.host == "mailh.qiye.163.com" && url.port == 443 && url.encodedPath == "/js6/s")
        client.newCall(Request.Builder().url(url).header("Referer", "https://mailh.qiye.163.com/static/sirius-web/").build())
            .execute().use { response ->
                if (!response.isSuccessful) throw CampusUnavailable("学校邮箱未能返回附件")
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
        private const val MAX_BYTES = 4L * 1024 * 1024
        private val HTML_REDIRECT = Regex("""(?:window\.)?location(?:\.href)?\s*=\s*['"]([^'"]+)['"]""", RegexOption.IGNORE_CASE)
    }
}
