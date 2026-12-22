package tv.lobbycard

import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

internal class Pairing(val code: String, val url: String, val ticket: String, val client: String,
                       val lifetime: Int, var interval: Int, val simkl: Boolean = false,
                       val display: String = url) {
    companion object {
        /** App orange modules on a dark rounded tile. */
        const val qrDark = 0xFFFF641A.toInt()
        const val qrTile = 0xFF1E1D25.toInt()
        const val qrLight = qrTile
    }

    fun qrPixels(side: Int, dark: Int = qrDark, light: Int = qrTile): IntArray {
        val matrix = QRCodeWriter().encode(url, BarcodeFormat.QR_CODE, side, side)
        return IntArray(side * side) { if (matrix[it % side, it / side]) dark else light }
    }
}

internal class Activation(private val origin: String = BuildConfig.AUTH_ORIGIN,
                          private val embeddedSimklClient: String = BuildConfig.SIMKL_CLIENT_ID,
                          private val send: (Request) -> Pair<Int, JSONObject> = ::exchange) {
    companion object {
        const val simklIssuer = "simkl"
        private val http = OkHttpClient.Builder().followRedirects(false).retryOnConnectionFailure(false)
            .callTimeout(15, TimeUnit.SECONDS).build()

        internal fun decode(status: Int, raw: String): Pair<Int, JSONObject> {
            if (raw.isBlank()) return status to JSONObject()
            return try {
                status to JSONObject(raw)
            } catch (error: Exception) {
                if (status in 200..299) throw SourceError("Invalid sign-in response.")
                status to JSONObject()
            }
        }

        private fun exchange(request: Request): Pair<Int, JSONObject> =
            http.newCall(request).execute().use { response ->
                val body = response.body?.source() ?: throw SourceError("Empty sign-in response.")
                if (body.request(65537)) throw SourceError("Invalid sign-in response.")
                decode(response.code, body.readByteArray().decodeToString())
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

    private fun simklRequest(path: String, client: String, form: Map<String, String>): Pair<Int, JSONObject> {
        val url = "https://api.simkl.com/".toHttpUrl().newBuilder()
            .addPathSegments(path)
            .addQueryParameter("client_id", client)
            .addQueryParameter("app-name", "lobbycard")
            .addQueryParameter("app-version", BuildConfig.VERSION_NAME)
            .build()
        val body = FormBody.Builder().apply {
            form.forEach { (name, value) -> add(name, value) }
        }.build()
        return send(Request.Builder().url(url)
            .header("User-Agent", "Lobbycard/${BuildConfig.VERSION_NAME}")
            .post(body).build())
    }

    private fun simklError(status: Int, body: JSONObject, fallback: String): SourceError = when {
        status == 401 -> SourceError("Simkl didn’t accept this Client ID as an AUTH V2 app.")
        status == 429 -> SourceError("Too many requests. Try again in a minute.")
        body.optString("error") == "invalid_client" ->
            SourceError("Simkl didn’t accept this Client ID as an AUTH V2 app.")
        else -> SourceError(fallback)
    }

    private fun simklPage(raw: String): String {
        val url = raw.toHttpUrlOrNull()
        if (url == null || url.scheme != "https" || url.host != "simkl.com")
            throw SourceError("Invalid Simkl sign-in response.")
        return raw
    }

    private fun simklStart(client: String): Pairing {
        val (status, body) = simklRequest("oauth2/device", client,
            mapOf("client_id" to client, "scope" to "media:read"))
        if (status != 200) throw simklError(status, body, "Couldn’t start Simkl sign-in.")
        val code = body.optString("user_code")
        val device = body.optString("device_code")
        val lifetime = body.optInt("expires_in")
        val interval = body.optInt("interval")
        if (!code.matches(Regex("[A-Za-z0-9-]{4,16}")) || device.isBlank() ||
            lifetime !in 5..1800 || interval !in 1 until lifetime)
            throw SourceError("Invalid Simkl sign-in response.")
        val verify = simklPage(body.optString("verification_uri"))
        val complete = simklPage(body.optString("verification_uri_complete"))
        return Pairing(code, complete, device, client, lifetime, interval,
            simkl = true, display = verify)
    }

    private fun simklTokens(client: String, body: JSONObject): Account {
        val access = body.optString("access_token")
        val refresh = body.optString("refresh_token")
        val age = body.optLong("expires_in")
        val scopes = body.optString("scope").split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (access.isBlank() || refresh.isBlank() || age !in 1..315360000L ||
            !body.optString("token_type").equals("Bearer", ignoreCase = true) ||
            "media:read" !in scopes)
            throw SourceError("Invalid Simkl token response.")
        return Account(client, access, refresh = refresh,
            expires = System.currentTimeMillis() / 1000 + age, issuer = simklIssuer)
    }

    fun publicClient(trakt: Boolean): String {
        val client = broker(if (trakt) "trakt" else "simkl").getString("client_id")
        require(client.matches(Regex("[A-Za-z0-9_-]{4,128}"))) { "Invalid public client ID" }
        return client
    }

    fun start(trakt: Boolean, simklClientId: String? = null): Pairing {
        if (!trakt) {
            val pattern = Regex("[A-Za-z0-9_-]{4,128}")
            val explicit = simklClientId?.trim()?.takeIf { it.matches(pattern) }
            val client = explicit
                ?: runCatching { publicClient(false) }.getOrNull()
                    ?.trim()?.takeIf { it.matches(pattern) }
                ?: embeddedSimklClient.trim().takeIf { it.matches(pattern) }
                ?: throw SourceError("Simkl isn’t configured in this build.")
            return simklStart(client)
        }
        val body = broker("trakt/start", JSONObject())
        val code = body.getString("user_code")
        require(code.matches(Regex("[A-Za-z0-9-]{4,16}")))
        val lifetime = body.getInt("expires_in")
        val interval = body.getInt("interval")
        require(lifetime in 5..1800 && interval in 1 until lifetime)
        return Pairing(code, "https://trakt.tv/activate", body.getString("ticket"),
            "", lifetime, interval)
    }

    private fun simklPoll(pair: Pairing): Account? {
        val (status, body) = simklRequest("oauth2/token", pair.client,
            mapOf("grant_type" to "urn:ietf:params:oauth:grant-type:device_code",
                "client_id" to pair.client, "device_code" to pair.ticket))
        if (status == 200) return simklTokens(pair.client, body)
        if (status == 400) {
            when (body.optString("error")) {
                "authorization_pending" -> return null
                "slow_down" -> {
                    pair.interval = (pair.interval + 5).coerceAtMost(pair.lifetime)
                    return null
                }
                "expired_token" -> throw SourceError("Code expired. Request a new one.")
                else -> throw SourceError("Simkl did not approve this code.")
            }
        }
        throw simklError(status, body, "Sign-in service unavailable. Try again later.")
    }

    fun poll(pair: Pairing): Account? {
        if (pair.simkl) return simklPoll(pair)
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

    private fun simklRefresh(account: Account): Account {
        val (status, body) = simklRequest("oauth2/token", account.client,
            mapOf("grant_type" to "refresh_token", "client_id" to account.client,
                "refresh_token" to account.refresh))
        return when (status) {
            200 -> simklTokens(account.client, body)
            400, 401, 403 -> throw SourceError("Please reconnect Simkl.")
            429 -> throw SourceError("Too many requests. Try again in a minute.")
            else -> throw SourceError("Sign-in service unavailable. Try again later.")
        }
    }

    fun renew(account: Account, force: Boolean = false): Account {
        val now = System.currentTimeMillis() / 1000
        if (account.issuer == simklIssuer) {
            if (!force && (account.refresh.isEmpty() || account.expires > now + 86400)) return account
            if (account.refresh.isEmpty()) throw SourceError("Please reconnect Simkl.")
            return simklRefresh(account)
        }
        if (account.refresh.isEmpty() || account.expires > now + 120) return account
        if (account.issuer != origin) throw SourceError("Reconnect Trakt to continue.")
        return tokens(broker("trakt/refresh", JSONObject().put("refresh_token", account.refresh)))
    }
}
