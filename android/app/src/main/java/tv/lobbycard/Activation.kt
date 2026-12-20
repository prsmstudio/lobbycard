package tv.lobbycard

import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

internal class Pairing(val code: String, val url: String, val ticket: String, val client: String,
                       val lifetime: Int, var interval: Int) {
    companion object {
        /** App orange modules on a medium grey tile: palette-matched and still scannable. */
        const val qrDark = 0xFFFF641A.toInt()
        const val qrLight = 0xFFA6A4A2.toInt()
    }

    fun qrPixels(side: Int, dark: Int = 0xff000000.toInt(), light: Int = -1): IntArray {
        val matrix = QRCodeWriter().encode(url, BarcodeFormat.QR_CODE, side, side)
        return IntArray(side * side) { if (matrix[it % side, it / side]) dark else light }
    }
}

internal class Activation(private val origin: String = BuildConfig.AUTH_ORIGIN,
                          private val send: (Request) -> Pair<Int, JSONObject> = ::exchange) {
    companion object {
        private val http = OkHttpClient.Builder().followRedirects(false).retryOnConnectionFailure(false)
            .callTimeout(15, TimeUnit.SECONDS).build()

        private fun exchange(request: Request) = http.newCall(request).execute().use { response ->
            val body = response.body?.source() ?: throw SourceError("Empty sign-in response.")
            if (body.request(65537)) throw SourceError("Invalid sign-in response.")
            response.code to if (response.isSuccessful) JSONObject(body.readByteArray().decodeToString()) else JSONObject()
        }
    }

    private fun call(request: Request): JSONObject {
        val (status, body) = send(request)
        return when (status) {
            200, 202 -> body
            401 -> throw SourceError("Please reconnect your account.")
            403 -> throw SourceError("Authorization declined.")
            410 -> throw SourceError("Code expired. Request a new one.")
            429 -> throw SourceError("Too many requests. Try again in a minute.")
            else -> throw SourceError("Sign-in service unavailable. Try again later.")
        }
    }

    private fun broker(path: String, payload: JSONObject? = null): JSONObject {
        if (origin.isEmpty()) throw SourceError("Sign-in isn’t configured in this build.")
        val req = Request.Builder().url("$origin/v1/$path")
        if (payload != null) req.post(payload.toString().toRequestBody("application/json".toMediaType()))
        return call(req.build())
    }

    private fun simkl(client: String, code: String? = null): JSONObject {
        val url = "https://api.simkl.com/oauth/pin".toHttpUrl().newBuilder()
        if (code != null) url.addPathSegment(code)
        url.addQueryParameter("client_id", client).addQueryParameter("app-name", "lobbycard")
            .addQueryParameter("app-version", BuildConfig.VERSION_NAME)
        return call(Request.Builder().url(url.build()).header("User-Agent", "Lobbycard/${BuildConfig.VERSION_NAME}").build())
    }

    fun publicClient(trakt: Boolean): String {
        val client = broker(if (trakt) "trakt" else "simkl").getString("client_id")
        require(client.matches(Regex("[A-Za-z0-9_-]{4,128}"))) { "Invalid public client ID" }
        return client
    }

    fun start(trakt: Boolean): Pairing {
        val client = if (trakt) "" else publicClient(false)
        val body = if (trakt) broker("trakt/start", JSONObject()) else simkl(client)
        val code = body.getString("user_code")
        require(code.matches(Regex("[A-Za-z0-9-]{4,16}")))
        val lifetime = body.getInt("expires_in")
        val interval = body.getInt("interval")
        require(lifetime in 5..1800 && interval in 1 until lifetime)
        return Pairing(code, if (trakt) "https://trakt.tv/activate" else "https://simkl.com/pin",
            if (trakt) body.getString("ticket") else "", client, lifetime, interval)
    }

    fun poll(pair: Pairing): Account? {
        if (pair.ticket.isEmpty()) {
            val body = simkl(pair.client, pair.code)
            if (body.has("device_code")) throw SourceError("Code expired. Request a new one.")
            if (body.optString("result") == "KO" && body.toString().contains("Authorization pending", true)) return null
            if (body.optString("result") != "OK") throw SourceError("Simkl did not approve this code.")
            return Account(pair.client, body.getString("access_token").also { require(it.isNotBlank()) })
        }
        val body = broker("trakt/poll", JSONObject().put("ticket", pair.ticket))
        if (!body.optBoolean("pending")) return tokens(body)
        pair.interval = body.getInt("interval").coerceIn(1, pair.lifetime)
        return null
    }

    private fun tokens(body: JSONObject): Account {
        val age = body.getLong("expires_in")
        val client = body.getString("client_id")
        val access = body.getString("access_token")
        val refresh = body.getString("refresh_token")
        require(client.isNotBlank() && access.isNotBlank() && refresh.isNotBlank() && age in 1..315360000L)
        return Account(client, access, refresh = refresh, expires = System.currentTimeMillis() / 1000 + age,
            issuer = origin)
    }

    fun renew(account: Account): Account {
        if (account.refresh.isEmpty() || account.expires > System.currentTimeMillis() / 1000 + 120) return account
        if (account.issuer != origin) throw SourceError("Reconnect Trakt to continue.")
        return tokens(broker("trakt/refresh", JSONObject().put("refresh_token", account.refresh)))
    }
}
