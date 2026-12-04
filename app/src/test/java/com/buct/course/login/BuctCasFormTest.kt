package com.buct.course.login

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BuctCasFormTest {
    @Test fun captchaRetryUsesCurrentFlowAndKeyAndPreservesAnOmittedLegacyField() {
        val first = BuctCasForm.parse("""<p id="login-page-flowkey">start</p><p id="login-croypto">key-A</p>""")
        val retry = BuctCasForm.parse("""
            <INPUT NAME='execution' VALUE='flow&amp;B'>
            <div id='login-croypto'><span>key-B</span></div>
            <input id='login-error-code' value='1320007'>
        """.trimIndent(), first)
        assertEquals(BuctCasChallenge.CAPTCHA_INVALID, retry.challenge)
        assertEquals("flow&B", retry.execution)
        assertEquals("key-B", retry.aesKey)
        val refreshed = BuctCasForm.parse("<input name='execution' value='flow-C'><p id='captcha-url'>image</p>", retry)
        assertEquals(BuctCasChallenge.CAPTCHA_REQUIRED, refreshed.challenge)
        assertEquals("flow-C", refreshed.execution)
        assertEquals("key-B", refreshed.aesKey)
        assertNull(BuctCasForm.parse("<p>New attempt</p>").execution)
    }

    @Test fun errorCodesTakePrecedenceOverCaptchaConfigurationAndIncidentalMfaText() {
        val hints = """
            <script>const label = "二次身份验证"; const template = "smsNoPhoneloginForm";</script>
            <!-- smsNoPhoneloginForm --><div id='recaptchaVendor'>system</div>
            <div id='sso-second'>false</div><form id='smsNoPhoneloginForm'></form>
        """.trimIndent()
        assertEquals(BuctCasChallenge.INVALID_CREDENTIALS, BuctCasForm.parse("$hints<span id='login-error-code'>1030027</span>").challenge)
        assertEquals(BuctCasChallenge.LOCKED, BuctCasForm.parse("$hints<p id='login-error-msg'>1030028</p>").challenge)
        assertEquals(BuctCasChallenge.UNKNOWN, BuctCasForm.parse("$hints<p id='login-error-code'>999999</p>").challenge)
        assertEquals(BuctCasChallenge.CAPTCHA_REQUIRED, BuctCasForm.parse(hints).challenge)
    }

    @Test fun smsUsesTheExplicitFactorAndRefreshesTheCurrentFlow() {
        val current = BuctCasForm.parse("""
            <input value='step-two' name='execution'><span id='sso-second'>True</span>
            <span id='current-login-type'>smsLogin</span><span id='phone-number'>00000000000</span>
        """.trimIndent())
        assertEquals(BuctCasChallenge.SMS_REQUIRED, current.challenge)
        assertEquals("000****0000", current.phoneMask)
        val rejected = BuctCasForm.parse("<p id='sso-second'>true</p><p id='login-page-flowkey'>step-three</p>", current)
        assertEquals(BuctCasChallenge.SMS_REQUIRED, rejected.challenge)
        assertEquals("step-three", rejected.execution)
        val different = BuctCasForm.parse("<p id='sso-second'>true</p><p id='current-login-type'>anotherFactor</p>")
        assertEquals(BuctCasChallenge.OTHER_FACTOR, different.challenge)
    }

    @Test fun legacySmsRequiresPageContentAndMasksThePhone() {
        val page = BuctCasForm.parse("<form id='smsNoPhoneloginForm'></form><p>已绑定手机号：000****0001</p>")
        assertEquals(BuctCasChallenge.SMS_REQUIRED, page.challenge)
        assertEquals("000****0001", page.phoneMask)
        assertEquals(BuctCasChallenge.SMS_REQUIRED, BuctCasForm.parse("<h2>二次身份验证</h2>").challenge)
        val inactive = "<script>let x = '二次身份验证';</script><!-- smsNoPhoneloginForm --><div hidden><h2>二次身份验证</h2></div>"
        assertEquals(BuctCasChallenge.UNKNOWN, BuctCasForm.parse(inactive).challenge)
    }
}
