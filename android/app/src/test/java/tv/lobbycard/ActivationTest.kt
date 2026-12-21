package tv.lobbycard

import com.google.zxing.BinaryBitmap
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ActivationTest {
    private val host = "https://auth.example.org"

    /** ZXing does not retry light-on-dark codes, so check the matrix in binary black/white. */
    private fun decode(side: Int, pixels: IntArray): String {
        val readable = IntArray(pixels.size) {
            if (pixels[it] == Pairing.qrTile) 0xFFFFFFFF.toInt() else 0xFF000000.toInt()
        }
        val source = RGBLuminanceSource(side, side, readable)
        return QRCodeReader().decode(BinaryBitmap(HybridBinarizer(source))).text
    }

    @Test fun qrOnlyContainsOfficialVerificationPage() {
        for (url in listOf("https://trakt.tv/activate", "https://simkl.com/pin")) {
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

    @Test fun simklPairsDirectlyAndStopsOnReplacementCode() {
        var poll = 0
        val client = Activation(host) { req ->
            when (req.url.encodedPath) {
                "/v1/simkl" -> 200 to JSONObject("""{"client_id":"public"}""")
                "/oauth/pin" -> 200 to JSONObject("""{"user_code":"ABCDE","expires_in":900,"interval":5}""")
                else -> {
                    assertEquals("api.simkl.com", req.url.host)
                    assertEquals("/oauth/pin/ABCDE", req.url.encodedPath)
                    assertEquals("public", req.url.queryParameter("client_id"))
                    200 to JSONObject(when (++poll) {
                        1 -> """{"result":"KO","message":"Authorization pending"}"""
                        2 -> """{"result":"OK","access_token":"token"}"""
                        else -> """{"device_code":"replacement"}"""
                    })
                }
            }
        }
        val pair = client.start(false)
        assertNull(client.poll(pair))
        assertEquals("token", client.poll(pair)!!.access)
        assertThrows(SourceError::class.java) { client.poll(pair) }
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
