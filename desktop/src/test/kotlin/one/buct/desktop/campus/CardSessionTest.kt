package one.buct.desktop.campus

import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.net.InetAddress
import java.net.Proxy
import java.nio.file.Paths
import java.security.KeyPairGenerator
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

class CardSessionTest {
    @Test fun separatePasswordAndSessionGrantAreRequiredBeforeOwnTransactions() {
        val host = "ecard.buct.edu.cn"
        val loopback = InetAddress.getByName("127.0.0.1")
        val cert = HeldCertificate.Builder().addSubjectAlternativeName(host).build()
        val serverTls = HandshakeCertificates.Builder().heldCertificate(cert).build()
        val trust = HandshakeCertificates.Builder().addTrustedCertificate(cert.certificate).build()
        val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val key = Base64.getEncoder().encodeToString(pair.public.encoded)
        MockWebServer().use { mock ->
            mock.useHttps(serverTls.sslSocketFactory(), false)
            var grant = false
            var queried = false
            mock.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                    "/index" -> MockResponse().addHeader("Set-Cookie", "webportal=synthetic-initial; Path=/; Secure; HttpOnly")
                        .setBody("""<input type="password"><script>put("rasPublicKey","$key");</script>""")
                    "/business/loginWebUser" -> {
                        val envelope = JSONObject(request.body.readUtf8())
                        val aes = Cipher.getInstance("RSA/ECB/PKCS1Padding").run {
                            init(Cipher.DECRYPT_MODE, pair.private)
                            doFinal(Base64.getDecoder().decode(envelope.getString("aesKey")))
                        }
                        val plain = Cipher.getInstance("AES/ECB/PKCS5Padding").run {
                            init(Cipher.DECRYPT_MODE, SecretKeySpec(aes, "AES"))
                            JSONObject(doFinal(Base64.getDecoder().decode(envelope.getString("data"))).toString(Charsets.UTF_8))
                        }
                        grant = request.getHeader("Cookie") == "webportal=synthetic-initial" &&
                            plain.getString("username") == "synthetic-holder" && plain.getString("password") == "synthetic-card"
                        MockResponse().setBody("""{"success":$grant}""").apply {
                            if (grant) addHeader("Set-Cookie", "webportal=synthetic-granted; Path=/; Secure; HttpOnly")
                        }
                    }
                    "/business/thirdQuerSelfTrade" -> {
                        queried = true
                        if (!grant || request.getHeader("Cookie") != "webportal=synthetic-granted" ||
                            JSONObject(request.body.readUtf8()).getString("idserial") != "synthetic-holder") MockResponse().setResponseCode(403)
                        else MockResponse().setBody("""{"success":true,"resultData":{"rows":[{"mername":"模拟餐厅","txamt":1250,"balance":5000,"txdate":"2026-12-03"}]}}""")
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
            mock.start(loopback, 0)
            val dns = object : okhttp3.Dns {
                override fun lookup(hostname: String): List<InetAddress> {
                    check(hostname == host)
                    return listOf(loopback)
                }
            }
            val client = OkHttpClient.Builder().proxy(Proxy.NO_PROXY).dns(dns)
                .sslSocketFactory(trust.sslSocketFactory(), trust.trustManager).addInterceptor { chain ->
                val req = chain.request()
                check(req.url.host == host && req.url.isHttps)
                chain.proceed(req.newBuilder().url(req.url.newBuilder().port(mock.port).build()).build())
            }.build()
            val live = LiveCampusProvider(client)
            val repo = CampusRepository(Paths.get(System.getProperty("java.io.tmpdir")), "synthetic-holder", live)
            assertThrows(CampusUnavailable::class.java) { live.list(CampusModule.CARD) }
            assertFalse(queried)
            val invalid = "wrong".toCharArray()
            assertThrows(CampusUnavailable::class.java) { repo.loginCard(invalid) }
            assertTrue(invalid.all { it.code == 0 })
            assertThrows(CampusUnavailable::class.java) { live.list(CampusModule.CARD) }
            val password = "synthetic-card".toCharArray()
            repo.loginCard(password)
            assertTrue(password.all { it.code == 0 })
            val item = live.list(CampusModule.CARD).single()
            assertEquals("模拟餐厅", item.title)
            assertTrue(item.detail.contains("交易后余额 50.00 元"))
            assertTrue(queried)
        }
    }
}
