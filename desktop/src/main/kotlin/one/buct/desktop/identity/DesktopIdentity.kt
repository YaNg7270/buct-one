package one.buct.desktop.identity

import com.buct.course.academic.AcademicGrade
import com.buct.course.academic.AcademicExam
import com.buct.course.academic.AcademicScheduleEntry
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Dispatcher
import okhttp3.ResponseBody
import okio.Buffer
import okio.ForwardingSource
import okio.buffer
import java.io.IOException
import java.nio.file.Path
import java.util.concurrent.TimeUnit

sealed interface LoginStep {
    data class SignedIn(val account: String) : LoginStep
    data class PasswordCaptcha(val image: ByteArray) : LoginStep
    data class SmsCaptcha(val image: ByteArray, val phoneHint: String) : LoginStep
    data class SmsCode(val phoneHint: String) : LoginStep
}

class SessionExpiredException(message: String = "登录会话已失效，请重新登录") : IOException(message)

internal val portal = "https://sidportal.buct.edu.cn/".toHttpUrl()
internal val teaching = "https://jwglxt.buct.edu.cn/".toHttpUrl()

internal class AccountConnection(val account: String, val jar: AccountCookies, base: OkHttpClient) {
    val client: OkHttpClient = base.newBuilder()
        .dispatcher(Dispatcher())
        .cookieJar(jar)
        .followRedirects(false).followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .callTimeout(35, TimeUnit.SECONDS)
        .addInterceptor { chain ->
            if (jar.revoked) throw SessionExpiredException("已切换或退出账号")
            val request = chain.request()
            val url = request.url
            if (!url.isHttps || url.port != 443 || url.encodedUsername.isNotEmpty() || url.encodedPassword.isNotEmpty())
                throw IOException("不受信任的学校连接")
            val response = chain.proceed(request)
            if (jar.revoked) {
                response.close()
                throw SessionExpiredException("已切换或退出账号")
            }
            val original = response.body
            if (original == null) response else response.newBuilder().body(object : ResponseBody() {
                private val guarded = object : ForwardingSource(original.source()) {
                    override fun read(sink: Buffer, byteCount: Long): Long {
                        if (jar.revoked) throw SessionExpiredException("已切换或退出账号")
                        val count = super.read(sink, byteCount)
                        if (jar.revoked) throw SessionExpiredException("已切换或退出账号")
                        return count
                    }
                }.buffer()
                override fun contentType() = original.contentType()
                override fun contentLength() = original.contentLength()
                override fun source() = guarded
            }).build()
        }.build()
    fun revoke() {
        jar.revoke()
        client.dispatcher.cancelAll()
    }
}

class DesktopIdentity internal constructor(root: Path, private val base: OkHttpClient) {
    constructor(root: Path) : this(root, OkHttpClient())
    private val vault = AccountVault(root.resolve("sessions"))
    @Volatile private var current: AccountConnection? = null
    @Volatile private var pending: NativeLogin? = null

    @Synchronized fun accounts(): List<String> = (vault.accounts() + listOfNotNull(current?.account)).distinct().sorted()

    fun login(account: String, password: CharArray, remember: Boolean): LoginStep {
        val id = account.trim()
        try {
            require(id.isNotEmpty() && id.length <= 128 && id.none(Char::isISOControl)) { "请输入有效账号" }
            require(password.isNotEmpty()) { "请输入密码" }
            val attempt = synchronized(this) {
                cancelLogin()
                NativeLogin(AccountConnection(id, AccountCookies(), base), remember).also { pending = it }
            }
            return advance(attempt) { it.start(password) }
        } finally { password.fill('\u0000') }
    }

    fun submitCaptcha(code: String) = advance { it.submitCaptcha(code) }
    fun sendSms(captcha: String) = advance { it.sendSms(captcha) }
    fun submitSms(code: String) = advance { it.submitSms(code) }
    fun refreshCaptcha() = advance { it.refreshCaptcha() }

    private fun advance(attempt: NativeLogin = pending ?: throw SessionExpiredException("请重新开始登录"),
                        action: (NativeLogin) -> LoginStep): LoginStep {
        if (!attempt.busy.compareAndSet(false,true)) throw IOException("登录请求正在进行")
        try {
            val result = action(attempt)
            synchronized(this) {
                if (pending !== attempt || attempt.connection.jar.revoked) throw SessionExpiredException("登录操作已取消")
                if (result is LoginStep.SignedIn) {
                    val connection = attempt.connection
                    current?.revoke()
                    current = null
                    try {
                        if (attempt.remember) connection.jar.persistWith { vault.write(connection.account, it) }
                        else vault.erase(connection.account)
                    } catch (e: Exception) {
                        cancelLogin()
                        throw IOException("无法保存本机登录状态", e)
                    }
                    current = connection
                    attempt.forgetFields()
                    pending = null
                }
            }
            return result
        } catch (e: Exception) {
            synchronized(this) { if (pending === attempt && !attempt.canRetry) cancelLogin() }
            throw e
        } finally {
            attempt.busy.set(false)
            if (attempt.connection.jar.revoked) attempt.forgetFields()
        }
    }

    @Synchronized fun cancelLogin() {
        pending?.let { it.connection.revoke(); if (!it.busy.get()) it.forgetFields() }
        pending = null
    }

    @Synchronized fun deactivate() {
        cancelLogin()
        current?.revoke()
        current = null
    }

    @Synchronized fun restore(account: String): Boolean {
        cancelLogin()
        if (current?.account == account) return true
        current?.revoke()
        current = null
        val saved = vault.read(account) ?: return false
        val jar = AccountCookies(saved)
        if (jar.loadForRequest(teaching.resolve("/jwglxt/")!!).isEmpty()) return false
        val connection = AccountConnection(account, jar, base)
        jar.persistWith { vault.write(account, it) }
        current = connection
        return true
    }

    @Synchronized fun signOut(account: String) {
        if (pending?.connection?.account == account) cancelLogin()
        if (current?.account == account) {
            current?.revoke()
            current = null
        }
        vault.erase(account)
    }

    fun accountHttpClient(account: String): OkHttpClient =
        current?.takeIf { it.account == account && !it.jar.revoked }?.client ?: throw SessionExpiredException()

    fun schedule(account: String, year: Int, semester: Int): List<AcademicScheduleEntry> =
        readFrom(account) { it.schedule(year, semester) }

    fun grades(account: String, year: Int, semester: Int): List<AcademicGrade> =
        readFrom(account) { it.grades(year, semester) }

    fun allGrades(account: String): List<AcademicGrade> = readFrom(account) { it.allGrades() }
    fun officialGpa(account: String): Double? = readFrom(account) { it.officialGpa() }

    fun exams(account: String, year: Int, semester: Int): List<AcademicExam> =
        readFrom(account) { it.exams(year,semester) }
    fun emptyClassrooms(account: String, year: Int, semester: Int, week: Int, day: Int, period: Int, campusId: Int): List<DesktopRoom> =
        readFrom(account) { it.emptyClassrooms(year,semester,week,day,period,campusId) }
    fun curriculum(account: String): List<CurriculumModule> = readFrom(account) { it.curriculum() }
    fun curriculumCourses(account: String, moduleId: String): List<CurriculumItem> = readFrom(account) { it.curriculumCourses(moduleId) }

    private fun <T> readFrom(account: String, operation: (AcademicQueries) -> T): T {
        val client = accountHttpClient(account)
        val result = operation(AcademicQueries(client))
        if (current?.client !== client) throw SessionExpiredException("已切换或退出账号")
        return result
    }
}
