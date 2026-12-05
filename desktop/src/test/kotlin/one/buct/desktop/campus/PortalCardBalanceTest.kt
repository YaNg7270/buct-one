package one.buct.desktop.campus

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PortalCardBalanceTest {
    @get:Rule val temp = TemporaryFolder()

    /** Terminal interceptor with no card password, cookies, DNS or campus connection. */
    private fun provider(response: () -> String) = LiveCampusProvider(OkHttpClient.Builder().addInterceptor { chain ->
        val req = chain.request()
        assertEquals("GET", req.method)
        assertEquals("i.buct.edu.cn", req.url.host)
        val body = when (req.url.encodedPath) {
            "/" -> "<html>i北化</html>"
            "/_web/fusionportal/getYktOrBook.jsp" -> {
                assertTrue(req.url.isHttps)
                assertEquals(setOf("type", "_p"), req.url.queryParameterNames)
                assertEquals("ykt", req.url.queryParameter("type"))
                assertEquals("YXM9MiZ0PTYmZD0xMTYmcD0xJmY9MzAmbT1OJg__", req.url.queryParameter("_p"))
                assertEquals("XMLHttpRequest", req.header("X-Requested-With"))
                response()
            }
            else -> error("Unexpected portal request")
        }
        Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("fixture")
            .body(body.toResponseBody("text/plain; charset=utf-8".toMediaType())).build()
    }.build())

    @Test fun decimalBalancesUseTheSourceTimeAndZeroIsValid() {
        var body = """{"result":1,"data":[{"balance":"2301.00","txdate":20261205121314}]}"""
        val live = provider { body }
        val row = live.list(CampusModule.CARD_BALANCE).single()
        assertEquals("余额 23.01 元", row.title)
        assertEquals("校方更新时间 2026-12-05 12:13:14", row.detail)
        body = """{"result":"1","data":[{"balance":0,"txdate":"20260231121314"}]}"""
        val zero = live.list(CampusModule.CARD_BALANCE).single()
        assertEquals("余额 0.00 元", zero.title)
        assertTrue(zero.detail.contains("未提供可确认的更新时间"))
        assertThrows(CampusUnavailable::class.java) { live.list(CampusModule.CARD) }
    }

    @Test fun unlistedCardAndMalformedOrDeniedBalanceHaveDifferentOutcomes() {
        var body = """{"result":1,"data":[]}"""
        val live = provider { body }
        val unlisted = live.list(CampusModule.CARD_BALANCE).single()
        assertEquals("门户未列出校园卡", unlisted.title)
        assertFalse(unlisted.toString().contains("0.00 元"))
        for (bad in listOf("""{"result":0,"data":[]}""", """{"result":1}""", """{"result":1,"data":[{}]}""",
            """{"result":1,"data":[{"balance":null}]}""", """{"result":1,"data":[{"balance":1.5}]}""")) {
            body = bad
            assertThrows(CampusUnavailable::class.java) { live.list(CampusModule.CARD_BALANCE) }
        }
    }

    @Test fun persistedBalanceAndLedgerRemainSeparateAcrossAccountReopen() {
        assumeTrue(System.getProperty("os.name").startsWith("Windows"))
        val ledger = CampusRow("示例流水", "交易 4.50 元")
        val snapshot = CampusRow("余额 12.34 元", "校方更新时间 2026-12-05 10:20:30")
        val source = object : CampusProvider {
            override fun list(module: CampusModule) = when (module) {
                CampusModule.CARD -> listOf(ledger)
                CampusModule.CARD_BALANCE -> listOf(snapshot)
                else -> error("Unexpected module")
            }
        }
        val root = temp.root.toPath()
        val first = CampusRepository(root, "fixture-account-a", source)
        first.refresh(CampusModule.CARD)
        first.refresh(CampusModule.CARD_BALANCE)
        val reopened = CampusRepository(root, "fixture-account-a", source)
        for ((module, expected) in listOf(CampusModule.CARD to ledger, CampusModule.CARD_BALANCE to snapshot)) {
            val read = reopened.load(module)
            assertEquals(CampusOrigin.CACHED, read.origin)
            assertEquals(listOf(expected), read.rows)
            assertEquals(CampusOrigin.NEVER, CampusRepository(root, "fixture-account-b", source).load(module).origin)
        }
    }
}
