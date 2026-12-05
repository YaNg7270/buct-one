package one.buct.desktop.identity

import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Test
import java.io.IOException
import kotlin.test.*

class GradeQueriesTest {
    // The application interceptor constructs every response. No DNS or transport is involved.
    private fun fixture(respond: (Request) -> String) = AcademicQueries(OkHttpClient.Builder().addInterceptor {
        val request = it.request()
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
            .body(respond(request).toResponseBody()).build()
    }.build())

    @Test fun unfilteredZfPagesCarryTheirActualTerms() {
        val pages = mutableListOf<String>()
        val grades = fixture { req ->
            val form = req.body as FormBody
            val fields = (0 until form.size).associate { form.name(it) to form.value(it) }
            assertEquals("", fields["xnm"])
            assertEquals("", fields["xqm"])
            val page = fields.getValue("queryModel.currentPage")
            pages += page
            val part = if (page == "1") "3" else "16"
            """{"items":[{"kcmc":"合成$page","cj":"80","xf":"2","xnm":"2024","xqm":"$part"}],"totalPage":2,"totalResult":2}"""
        }.allGrades()
        assertEquals(listOf("1", "2"), pages)
        assertEquals(listOf("2024-2025-1", "2024-2025-3"), grades.map { it.term })
    }

    @Test fun incompletePagesCannotBecomeAnEmptyOrPartialTranscript() {
        assertFailsWith<IOException> { fixture { """{"items":[],"totalPage":1,"totalResult":2}""" }.allGrades() }
        assertFailsWith<IOException> { fixture { """{"success":false,"items":[]}""" }.allGrades() }
        assertFailsWith<IOException> { fixture {
            """{"items":[{"kcmc":"重复页"}],"totalPage":2,"totalResult":2}"""
        }.allGrades() }
        assertEquals(emptyList(), fixture { """{"items":[],"totalResult":0}""" }.allGrades())
        assertEquals("", fixture { """{"items":[{"kcmc":"学期未知"}]}""" }.allGrades().single().term)
        assertEquals("2024-2025-2", fixture { """{"items":[{"kcmc":"有学期筛选"}]}""" }.grades(2024, 2).single().term)
    }

    @Test fun cumulativePageOnlyUsesAnExplicitGpaField() {
        assertEquals(3.61, fixture {
            """<p>平均学分绩点(GPA)：<font style="color:red">3.61</font></p>"""
        }.officialGpa())
        assertNull(fixture { """<input name=xh_id><p>已修学分：<font style="color:red">3.61</font></p>""" }.officialGpa())
        assertNull(fixture { """<input name=xh_id><p>本学期平均学分绩点(GPA)：3.61</p>""" }.officialGpa())
        assertFailsWith<IOException> { fixture { "<main>服务器维护中</main>" }.officialGpa() }
        assertFailsWith<IOException> { fixture { "<main>累计绩点：7.30</main>" }.officialGpa() }
    }
}
