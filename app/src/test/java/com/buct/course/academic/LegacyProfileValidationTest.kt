package com.buct.course.academic

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LegacyProfileValidationTest {
    private val profile = "https://jwglxt.buct.edu.cn/jwglxt/xtgl/index_cxYhxxIndex.html".toHttpUrl()
    private val menu = "https://jwglxt.buct.edu.cn/jwglxt/xtgl/index_initMenu.html".toHttpUrl()
    private val person = """<input name="xm" value="合成姓名"><input name="xh" value="TEST001">"""

    private fun inspect(html: String, url: HttpUrl = profile, status: Int = 200, redirected: Boolean = false,
                        id: String = "TEST001", priorName: String? = null) =
        validateLegacyProfile(if (priorName == null) profile else menu, url, status, redirected, html, id, priorName)

    @Test fun profileWithSchoolLoginHelpKeepsTheVerifiedIdentity() {
        val html = """$person<footer><a href="/help">统一身份认证：用户登录帮助</a></footer>"""
        val result = inspect(html) as LegacyProfileResult.Verified
        assertEquals("合成姓名", result.name)
        assertEquals("TEST001", result.id)
        assertTrue(inspect(html, id = "") is LegacyProfileResult.Verified)
    }

    @Test fun actualLoginAndRedirectsAreRejectedEvenAlongsideIdentityFields() {
        for (login in listOf(
            "<form><input type='password'></form>", "<form action='/login'></form>",
            "<div id='login-page-flowkey'>sample</div>", "<meta http-equiv='refresh' content='0;url=/login'>",
            "<script>window.location.href='/login';</script>"
        )) assertTrue(inspect(person + login) is LegacyProfileResult.Rejected)
        assertTrue(inspect(person, redirected = true) is LegacyProfileResult.Rejected)
        assertTrue(inspect(person, status = 503) is LegacyProfileResult.Rejected)
        for (wrong in listOf(profile.newBuilder().host("example.invalid").build(), menu,
            profile.newBuilder().scheme("http").build(), profile.newBuilder().port(444).build())) {
            assertTrue(inspect(person, url = wrong) is LegacyProfileResult.Rejected)
        }
    }

    @Test fun wrongAccountAndGenericHelpCannotBecomeTheLoggedInStudent() {
        assertTrue(inspect(person, id = "TEST002") is LegacyProfileResult.Rejected)
        assertTrue(inspect(person + "<input id='sessionUserKey' value='TEST002'>") is LegacyProfileResult.Rejected)
        assertTrue(inspect("<h4 class='media-heading'>用户帮助</h4><p>欢迎您 退出 xsxxwh index_initMenu</p>") is LegacyProfileResult.Rejected)
        assertTrue(inspect("<pre>$person</pre><p>欢迎您 退出</p>") is LegacyProfileResult.Rejected)
        assertTrue(inspect("<h4 class='media-heading'>帮助</h4><input id='sessionUserKey' value='TEST001'>") is LegacyProfileResult.Rejected)
    }

    @Test fun nameOnlyProfileUsesTheOfficialMenuAndCannotInventAnAccount() {
        val nameOnly = "<div class='index_grxx'><h4 class='media-heading'>合成姓名 学生</h4></div>"
        val name = (inspect(nameOnly) as LegacyProfileResult.NeedsMenu).name
        val session = "<input type='hidden' id='sessionUserKey' value='TEST001'>"
        val result = inspect(session, menu, priorName = name) as LegacyProfileResult.Verified
        assertEquals("TEST001", result.id)
        assertEquals("合成姓名", result.name)
        assertTrue(inspect(session, menu, id = "TEST002", priorName = name) is LegacyProfileResult.Rejected)
        assertTrue(inspect("<p>欢迎您</p>", menu, priorName = name) is LegacyProfileResult.Rejected)
        assertTrue(inspect("$session<input name='xm' value='其他姓名'>", menu, priorName = name) is LegacyProfileResult.Rejected)
    }

    @Test fun legacySchoolsUseTheirConfiguredOriginAndBuctKeepsItsOfficialHttpsOrigin() {
        val custom = "https://teaching.example.invalid/custom/profile".toHttpUrl()
        assertTrue(validLegacyProfileOrigin("buct", profile))
        assertFalse(validLegacyProfileOrigin("buct", custom))
        assertFalse(validLegacyProfileOrigin("buct", profile.newBuilder().scheme("http").build()))
        assertTrue(validLegacyProfileOrigin("custom", custom))
        assertTrue(validateLegacyProfile(custom, custom, 200, false, person, "TEST001") is LegacyProfileResult.Verified)
    }
}
