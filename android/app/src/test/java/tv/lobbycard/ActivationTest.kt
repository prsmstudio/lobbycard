package tv.lobbycard

import com.google.zxing.BinaryBitmap
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import okhttp3.Request
import okio.Buffer
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.net.URLDecoder

class ActivationTest {
    private val host = "https://auth.example.org"

    private fun form(request: Request): Map<String, String> {
        val buffer = Buffer()
        request.body!!.writeTo(buffer)
        return buffer.readUtf8().split("&").filter { it.contains("=") }.associate { part ->
            val (name, value) = part.split("=", limit = 2)
            URLDecoder.decode(name, "UTF-8") to URLDecoder.decode(value, "UTF-8")
        }
    }

    /** ZXing does not retry light-on-dark codes, so check the matrix in binary black/white. */
    private fun decode(side: Int, pixels: IntArray): String {
        val readable = IntArray(pixels.size) {
            if (pixels[it] == Pairing.qrTile) 0xFFFFFFFF.toInt() else 0xFF000000.toInt()
        }
        val source = RGBLuminanceSource(side, side, readable)
        return QRCodeReader().decode(BinaryBitmap(HybridBinarizer(source))).text
    }

    @Test fun qrOnlyContainsOfficialVerificationPage() {
        for (url in listOf("https://trakt.tv/activate", "https://simkl.com/pin",
                "https://simkl.com/pin?user_code=BDWP-HQPK")) {
            val pair = Pairing("ABCD", url, "ticket", "public", 300, 5)
            assertEquals(url, decode(146, pair.qrPixels(146)))
        }
    }

    @Test fun unifiedOrangeOnDarkQrDecodes() {
        val url = "http://192.168.1.20:8765"
        val side = 146
        val pair = Pairing("manage", url, "", "", 0, 0)
        val modules = pair.qrPixels(side)
        assertTrue(modules.contains(Pairing.qrDark))
        assertTrue(modules.contains(Pairing.qrTile))
        assertEquals(Pairing.qrTile, Pairing.qrLight)
        assertEquals(url, decode(side, modules))
    }

    @Test fun expiredAndDeniedPairingStopWithoutSaving() {
        val pair = Pairing("ABCD", "https://trakt.tv/activate", "ticket", "", 300, 5)
        for (status in listOf(403, 410, 429)) {
            val api = Activation(host) { status to JSONObject() }
            assertThrows(SourceError::class.java) { api.poll(pair) }
        }
    }

    @Test fun simklDeviceFlowUsesAuthV2AndStoresRefreshTokens() {
        var poll = 0
        val client = Activation(host) { req ->
            assertEquals("https://api.simkl.com", "${req.url.scheme}://${req.url.host}")
            assertEquals("POST", req.method)
            assertEquals("v2client", req.url.queryParameter("client_id"))
            assertEquals("lobbycard", req.url.queryParameter("app-name"))
            assertEquals(BuildConfig.VERSION_NAME, req.url.queryParameter("app-version"))
            assertEquals("Lobbycard/${BuildConfig.VERSION_NAME}", req.header("User-Agent"))
            when (req.url.encodedPath) {
                "/oauth2/device" -> {
                    assertEquals(mapOf("client_id" to "v2client", "scope" to "media:read"), form(req))
                    200 to JSONObject("""{"device_code":"secret-device","user_code":"BDWP-HQPK",
                        "verification_uri":"https://simkl.com/pin",
                        "verification_uri_complete":"https://simkl.com/pin?user_code=BDWP-HQPK",
                        "expires_in":900,"interval":5}""")
                }
                "/oauth2/token" -> {
                    assertEquals("urn:ietf:params:oauth:grant-type:device_code",
                        form(req)["grant_type"])
                    assertEquals("v2client", form(req)["client_id"])
                    assertEquals("secret-device", form(req)["device_code"])
                    JSONObject(when (++poll) {
                        1 -> """{"error":"authorization_pending","error_description":"waiting"}"""
                        2 -> """{"error":"slow_down"}"""
                        else -> """{"access_token":"simkl_at_access","token_type":"Bearer",
                            "expires_in":604800,"refresh_token":"simkl_rt_refresh","scope":"media:read"}"""
                    }).let { body ->
                        if (poll < 3) 400 to body else 200 to body
                    }
                }
                else -> error(req.url.encodedPath)
            }
        }
        val pair = client.start(false, "v2client")
        assertTrue(pair.simkl)
        assertEquals("BDWP-HQPK", pair.code)
        assertEquals("secret-device", pair.ticket)
        assertEquals("https://simkl.com/pin?user_code=BDWP-HQPK", pair.url)
        assertEquals("https://simkl.com/pin", pair.display)
        assertEquals("https://simkl.com/pin?user_code=BDWP-HQPK", decode(146, pair.qrPixels(146)))
        assertNull(client.poll(pair))
        assertNull(client.poll(pair))
        assertEquals(10, pair.interval)
        val account = client.poll(pair)!!
        assertEquals("v2client", account.client)
        assertEquals("simkl_at_access", account.access)
        assertEquals("simkl_rt_refresh", account.refresh)
        assertEquals("simkl", account.issuer)
        assertTrue(account.expires > System.currentTimeMillis() / 1000 + 604000)
    }

    @Test fun simklPollReportsExpiredCodeAndInvalidClient() {
        val pair = Pairing("BDWP-HQPK", "https://simkl.com/pin?user_code=BDWP-HQPK",
            "secret-device", "v2client", 900, 5, simkl = true)
        for ((status, error, message) in listOf(
            Triple(400, "expired_token", "expired"),
            Triple(401, "invalid_client", "AUTH V2"),
            Triple(429, "slow_down", "Too many")
        )) {
            val api = Activation(host) { _ ->
                status to JSONObject().put("error", error)
            }
            val failure = assertThrows(SourceError::class.java) { api.poll(pair) }
            assertTrue(failure.message!!.contains(message, ignoreCase = true))
        }
    }

    @Test fun failedSignInResponsesKeepJsonErrors() {
        val (status, pending) = Activation.decode(400,
            """{"error":"authorization_pending","error_description":"waiting"}""")
        assertEquals(400, status)
        assertEquals("authorization_pending", pending.getString("error"))
        assertEquals(0, Activation.decode(502, "<html>temporarily unavailable</html>").second.length())
        assertThrows(SourceError::class.java) {
            Activation.decode(200, "<html>not json</html>")
        }
    }

    @Test fun simklRejectsInvalidDevicePagesAndTokenScopes() {
        val badPages = listOf(
            """{"device_code":"secret","user_code":"BDWP-HQPK",
                "verification_uri":"http://simkl.com/pin",
                "verification_uri_complete":"https://simkl.com/pin?user_code=BDWP-HQPK",
                "expires_in":900,"interval":5}""",
            """{"device_code":"secret","user_code":"BDWP-HQPK",
                "verification_uri":"https://simkl.com/pin",
                "verification_uri_complete":"https://example.com/pin?user_code=BDWP-HQPK",
                "expires_in":900,"interval":5}""",
            """{"device_code":"secret","user_code":"BDWP-HQPK",
                "verification_uri":"https://simkl.com/pin","expires_in":900,"interval":5}"""
        )
        for (reply in badPages) {
            val api = Activation(host) { _ -> 200 to JSONObject(reply) }
            assertThrows(SourceError::class.java) { api.start(false, "v2client") }
        }
        val pair = Pairing("BDWP-HQPK", "https://simkl.com/pin?user_code=BDWP-HQPK",
            "secret-device", "v2client", 900, 5, simkl = true)
        for (reply in listOf(
            """{"access_token":"simkl_at_access","token_type":"Bearer",
                "expires_in":604800,"refresh_token":"simkl_rt_refresh"}""",
            """{"access_token":"simkl_at_access","token_type":"Bearer",
                "expires_in":604800,"refresh_token":"simkl_rt_refresh","scope":"media:write"}""",
            """{"access_token":"simkl_at_access","token_type":"mac",
                "expires_in":604800,"refresh_token":"simkl_rt_refresh","scope":"media:read"}"""
        )) {
            val api = Activation(host) { _ -> 200 to JSONObject(reply) }
            assertThrows(SourceError::class.java) { api.poll(pair) }
        }
    }

    @Test fun simklRenewRefreshesBeforeExpiryAndKeepsGrant() {
        val now = System.currentTimeMillis() / 1000
        var calls = 0
        val api = Activation(host) { req ->
            calls++
            assertEquals("/oauth2/token", req.url.encodedPath)
            assertEquals("refresh_token", form(req)["grant_type"])
            assertEquals("v2client", form(req)["client_id"])
            assertEquals("simkl_rt_refresh", form(req)["refresh_token"])
            200 to JSONObject("""{"access_token":"simkl_at_new","token_type":"Bearer",
                "expires_in":604800,"refresh_token":"simkl_rt_refresh","scope":"media:read"}""")
        }
        val ahead = Account("v2client", "old", refresh = "simkl_rt_refresh",
            expires = now + 2 * 86400, issuer = "simkl")
        assertSame(ahead, api.renew(ahead))
        assertEquals(0, calls)
        val forced = api.renew(ahead, force = true)
        assertEquals("simkl_at_new", forced.access)
        assertEquals("simkl_rt_refresh", forced.refresh)
        assertEquals(1, calls)
        val due = Account("v2client", "old", refresh = "simkl_rt_refresh",
            expires = now - 1, issuer = "simkl")
        val renewed = api.renew(due)
        assertEquals("simkl_at_new", renewed.access)
        assertEquals("simkl_rt_refresh", renewed.refresh)
        assertEquals("simkl", renewed.issuer)
        assertTrue(renewed.expires > now + 604000)
        assertEquals(2, calls)
    }

    @Test fun traktRotatesTokensAndUsesAuthenticatedUser() {
        var pending = true
        val api = Activation(host) { req ->
            assertEquals("POST", req.method)
            assertNull(req.url.query)
            when {
                req.url.encodedPath.endsWith("/start") -> 200 to JSONObject(
                    """{"user_code":"ABCD1234","ticket":"opaque","expires_in":600,"interval":5}""")
                pending -> { pending = false; 202 to JSONObject("""{"pending":true,"interval":10}""") }
                else -> 200 to JSONObject().put("client_id","public").put("access_token","access")
                    .put("refresh_token", if (req.url.encodedPath.endsWith("/refresh")) "next" else "first")
                    .put("expires_in", 30)
            }
        }
        val pair = api.start(true)
        assertNull(api.poll(pair))
        assertEquals(10, pair.interval)
        val account = api.poll(pair)!!
        assertEquals("next", api.renew(account).refresh)
        assertThrows(SourceError::class.java) { Activation("https://other.example.org").renew(account) }
        Tracking(account) {
            assertEquals("/users/me/watchlist", it.url.encodedPath)
            assertEquals("Bearer access", it.header("Authorization"))
            "[]"
        }.trakt(false)
    }

    @Test fun publicAccountsKeepUsingTheUsername() {
        val old = Account("public", "name")
        assertSame(old, Activation(host).renew(old))
        Tracking(old) {
            assertEquals("/users/name/history", it.url.encodedPath)
            assertNull(it.header("Authorization"))
            "[]"
        }.trakt(true)
    }
    @Test fun simklUsesEmbeddedClientWhenBrokerIsUnavailable() {
        val paths = mutableListOf<String>()
        val api = Activation(host, embeddedSimklClient = "v2client") { req ->
            paths += req.url.encodedPath
            when (req.url.encodedPath) {
                "/v1/simkl" -> 503 to JSONObject()
                "/oauth2/device" -> {
                    assertEquals("v2client", req.url.queryParameter("client_id"))
                    assertEquals(mapOf("client_id" to "v2client", "scope" to "media:read"), form(req))
                    200 to JSONObject("""{"device_code":"secret-device","user_code":"BDWP-HQPK",
                        "verification_uri":"https://simkl.com/pin",
                        "verification_uri_complete":"https://simkl.com/pin?user_code=BDWP-HQPK",
                        "expires_in":900,"interval":5}""")
                }
                else -> error(req.url.encodedPath)
            }
        }
        val pair = api.start(false)
        assertEquals("v2client", pair.client)
        assertEquals(listOf("/v1/simkl", "/oauth2/device"), paths)
    }

    @Test fun publicClientIdsComeFromBroker() {
        var path = ""
        val api = Activation(host) { req ->
            path = req.url.encodedPath
            200 to JSONObject("""{"client_id":"public"}""")
        }
        assertEquals("public", api.publicClient(true))
        assertEquals("/v1/trakt", path)
        assertEquals("public", api.publicClient(false))
        assertEquals("/v1/simkl", path)
        val invalid = Activation(host) { _ -> 200 to JSONObject("""{"client_id":"x"}""") }
        assertThrows(IllegalArgumentException::class.java) { invalid.publicClient(true) }
    }

}
