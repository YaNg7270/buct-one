package com.buct.course.login

import org.jsoup.Jsoup
import org.jsoup.nodes.Element

internal enum class BuctCasChallenge {
    INVALID_CREDENTIALS, LOCKED, CAPTCHA_INVALID, CAPTCHA_REQUIRED, SMS_REQUIRED, OTHER_FACTOR, UNKNOWN
}

/** State returned by a single trusted CAS page. Legacy pages may repeat only the fields that changed. */
internal class BuctCasForm private constructor(
    val execution: String?,
    val aesKey: String?,
    val challenge: BuctCasChallenge,
    val phoneMask: String
) {
    companion object {
        fun parse(html: String, previous: BuctCasForm? = null): BuctCasForm {
            val doc = Jsoup.parse(html)
            fun value(element: Element?) = element?.let {
                (if (it.normalName() == "input") it.attr("value") else it.text()).trim().ifEmpty { null }
            }
            fun field(id: String) = value(doc.getElementById(id))
            val execution = field("login-page-flowkey") ?: value(doc.selectFirst("input[name=execution]")) ?: previous?.execution
            val aesKey = field("login-croypto") ?: value(doc.selectFirst("input[name=croypto]")) ?: previous?.aesKey
            val code = field("login-error-code") ?: field("login-error-msg")?.takeIf { it.all(Char::isDigit) }
            val second = field("sso-second")
            val smsType = field("current-login-type").let { it == null || it.equals("smsLogin", true) }
            fun visible(element: Element) = (listOf(element) + element.parents()).none {
                it.hasAttr("hidden") || it.attr("aria-hidden").equals("true", true) || it.normalName() in setOf("template", "noscript")
            }
            fun legacySms() = doc.select("form#smsNoPhoneloginForm").any(::visible) ||
                doc.select("title, h1, h2, h3, h4, legend, div, p, span").any {
                    it.ownText().trimEnd('：', ':') == "二次身份验证" && visible(it)
                }
            val challenge = when {
                code == "1030027" || code == "1030031" -> BuctCasChallenge.INVALID_CREDENTIALS
                code == "1030028" -> BuctCasChallenge.LOCKED
                code == "1320007" -> BuctCasChallenge.CAPTCHA_INVALID
                second.equals("true", true) -> if (smsType) BuctCasChallenge.SMS_REQUIRED else BuctCasChallenge.OTHER_FACTOR
                second == null && legacySms() -> BuctCasChallenge.SMS_REQUIRED
                code != null -> BuctCasChallenge.UNKNOWN
                field("captcha-url") != null || field("recaptchaVendor").equals("system", true) -> BuctCasChallenge.CAPTCHA_REQUIRED
                else -> BuctCasChallenge.UNKNOWN
            }
            val phone = if (challenge == BuctCasChallenge.SMS_REQUIRED) {
                val bound = field("phone-number") ?: Regex("""已绑定手机号[：:]\s*([0-9*\s-]{7,})""")
                    .find(doc.body().text())?.groupValues?.get(1)
                val compact = bound.orEmpty().filter { it in '0'..'9' || it == '*' }
                if (compact.matches(Regex("[0-9]{3}[0-9*]{4}[0-9]{4}"))) compact.take(3) + "****" + compact.takeLast(4) else ""
            } else ""
            return BuctCasForm(execution, aesKey, challenge, phone)
        }
    }
}
