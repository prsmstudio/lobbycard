package tv.lobbycard

import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

internal data class WeTrakrDevice(
    val deviceCode: String,
    val userCode: String,
    val verificationUrl: String,
    val lifetime: Int,
    var interval: Int
)

/** Direct WeTrakr app integration: device sign-in, token refresh and tracking lists. */
internal class WeTrakrApi(private val send: (Request) -> Pair<Int, String> = ::exchange) {
    companion object {
        private const val origin = "https://api.wetrakr.com"
        private const val version = "1"
        private const val maxBody = 16L * 1024 * 1024
        private val http = OkHttpClient.Builder().followRedirects(false)
            .callTimeout(20, TimeUnit.SECONDS).build()

        private fun exchange(request: Request): Pair<Int, String> =
            http.newCall(request).execute().use { response ->
                val source = response.body?.source() ?: return@use response.code to ""
                if (source.request(maxBody + 1)) throw SourceError("WeTrakr response too large.")
                response.code to source.readByteArray().decodeToString()
            }
    }

    private fun request(path: String, payload: JSONObject? = null, apiKey: String? = null,
                        access: String? = null, query: Map<String, String> = emptyMap()): Pair<Int, String> {
        val url = "$origin$path".toHttpUrl().newBuilder()
        query.forEach { (name, value) -> url.addQueryParameter(name, value) }
        val builder = Request.Builder().url(url.build())
            .header("wetrakr-api-version", version)
            .header("User-Agent", "Lobbycard/${BuildConfig.VERSION_NAME}")
        if (apiKey != null) builder.header("wetrakr-api-key", apiKey)
        if (!access.isNullOrBlank()) builder.header("Authorization", "Bearer $access")
        if (payload != null) builder.post(payload.toString().toRequestBody("application/json".toMediaType()))
        return send(builder.build())
    }

    private fun objectBody(raw: String): JSONObject =
        runCatching { JSONObject(raw) }.getOrElse { JSONObject() }

    private fun arrayBody(raw: String): JSONArray = when {
        raw.trimStart().startsWith("[") -> JSONArray(raw)
        else -> objectBody(raw).optJSONArray("items") ?: JSONArray()
    }

    private fun errorText(status: Int, body: JSONObject, fallback: String): String {
        val code = body.optString("error")
        return when {
            status == 401 && code == "invalid_client" -> "Check the WeTrakr app client ID."
            status == 401 -> "Check the WeTrakr app key or reconnect."
            status == 403 -> "WeTrakr denied this request. Check the app key."
            status == 423 -> "This WeTrakr app is locked. Check its status on wetrakr.com."
            status == 429 -> "WeTrakr is rate limiting requests. Try again later."
            else -> fallback
        }
    }

    private fun read(status: Int, raw: String, action: String): String {
        if (status in 200..299) return raw
        val body = objectBody(raw)
        if (status == 401) throw SourceError("Please reconnect WeTrakr.")
        throw SourceError(errorText(status, body, "WeTrakr $action failed."))
    }

    fun startDevice(clientId: String): WeTrakrDevice {
        val (status, raw) = request("/oauth/device/code", JSONObject().put("client_id", clientId))
        val body = objectBody(raw)
        if (status != 200) throw SourceError(errorText(status, body, "Couldn’t start WeTrakr sign-in."))
        val deviceCode = body.optString("device_code")
        val userCode = body.optString("user_code")
        val verification = body.optString("verification_url").ifBlank { "https://wetrakr.com/activate" }
        val lifetime = body.optInt("expires_in", 600)
        val interval = body.optInt("interval", 5)
        if (deviceCode.isBlank() || userCode.isBlank() || verification.isEmpty() ||
            lifetime !in 5..1800 || interval !in 1 until lifetime)
            throw SourceError("Invalid WeTrakr sign-in response.")
        return WeTrakrDevice(deviceCode, userCode, verification, lifetime, interval)
    }

    fun pollDevice(clientId: String, device: WeTrakrDevice): Account? {
        val (status, raw) = request("/oauth/device/token",
            JSONObject().put("code", device.deviceCode).put("client_id", clientId))
        val body = objectBody(raw)
        if (status == 200) return tokens(clientId, body)
        if (status == 400 && body.optString("error") == "authorization_pending") return null
        if (status == 429) {
            device.interval = (device.interval + 5).coerceAtMost(device.lifetime)
            return null
        }
        val message = when (status) {
            404 -> "WeTrakr code is no longer valid. Request a new one."
            409 -> "This WeTrakr code was already used. Request a new one."
            410 -> "Code expired. Request a new one."
            418 -> "Access was denied on WeTrakr."
            else -> errorText(status, body, "WeTrakr sign-in failed.")
        }
        throw SourceError(message)
    }

    private fun tokens(clientId: String, body: JSONObject): Account {
        val access = body.optString("access_token")
        val refresh = body.optString("new_refresh_token").ifBlank { body.optString("refresh_token") }
        val lifetime = body.optLong("expires_in", 604800L)
        if (access.isBlank() || lifetime <= 0) throw SourceError("Invalid WeTrakr token response.")
        return Account(clientId, access, refresh = refresh,
            expires = System.currentTimeMillis() / 1000 + lifetime, issuer = "wetrakr")
    }

    fun renew(account: Account): Account {
        if (account.refresh.isBlank() || account.expires > System.currentTimeMillis() / 1000 + 120) return account
        val (status, raw) = request("/oauth/token/refresh", JSONObject().put("refresh_token", account.refresh))
        val body = objectBody(raw)
        if (status != 200) throw SourceError("Reconnect WeTrakr to continue.")
        return tokens(account.client, body)
    }

    fun discover(account: Account, trending: Boolean, media: MediaFilter): List<TitleId> {
        val path = if (trending) "/discover/trending" else "/discover/popular"
        val pool = mutableListOf<TitleId>()
        for (movie in listOf(true, false)) {
            if (movie && !media.movies || !movie && !media.series) continue
            val (status, raw) = request(path, apiKey = account.client, access = account.access,
                query = mapOf("filter_type" to if (movie) "movie" else "show", "limit" to "100"))
            val rows = arrayBody(read(status, raw, "discover"))
            pool.addAll(wetrakrMediaIds(rows, movie))
        }
        return pool.distinct()
    }

    fun lists(account: Account, section: ListSection = ListSection.PERSONAL): List<LibraryList> {
        val suffix = when (section) {
            ListSection.LIKED -> "/liked"
            ListSection.FOLLOWED -> "/followed"
            else -> ""
        }
        val (status, raw) = request("/sync/lists$suffix", apiKey = account.client, access = account.access)
        val rows = arrayBody(read(status, raw, "lists")).objects()
        val result = rows.mapNotNull { row ->
            val id = row.optLong("id")
            if (id > 0 && !row.optBoolean("locked"))
                LibraryList(if (suffix.isEmpty()) "own/$id" else "$id", row.text("name").ifBlank { "List $id" }) else null
        }
        if (rows.isNotEmpty() && result.isEmpty() && rows.all { it.optBoolean("locked") })
            throw SourceError("These lists are locked by WeTrakr. Check your plan.")
        return result
    }

    fun listItems(account: Account, key: String): List<TitleId> {
        val id = key.removePrefix("own/")
        require(listKey("WeTrakr", id) == id)
        val path = if (key.startsWith("own/")) "/sync/lists/$id/items" else "/lists/$id/items/all"
        val found = linkedSetOf<TitleId>()
        for (page in 1..100) {
            val (status, raw) = request(path, apiKey = account.client, access = account.access,
                query = mapOf("limit" to "100", "page" to "$page"))
            val rows = arrayBody(read(status, raw, "list items"))
            found += wetrakrMediaIds(rows)
            if (rows.length() < 100) break
        }
        return found.toList()
    }

    fun tracking(account: Account, statusName: String, media: MediaFilter): List<TitleId> {
        // Movies only live in planning, watched and dropped. Shows live in every tracking list.
        val supportsMovies = statusName in setOf("planning", "watched", "dropped")
        val targets = buildList {
            if (supportsMovies && media.movies) add(true)
            if (media.series) add(false)
        }
        val pool = mutableListOf<TitleId>()
        for (movie in targets) {
            val target = if (movie) "movies" else "shows"
            val (status, raw) = request("/sync/tracking/$statusName/$target",
                apiKey = account.client, access = account.access, query = mapOf("limit" to "100"))
            val rows = arrayBody(read(status, raw, "tracking"))
            pool.addAll(wetrakrMediaIds(rows, movie))
        }
        return pool.distinct()
    }
}

internal fun wetrakrTmdbId(ids: JSONObject?): Int {
    if (ids == null) return 0
    val value = ids.opt("tmdb") ?: return 0
    val parsed = when (value) {
        is JSONObject -> value.optInt("id", value.optString("id").toIntOrNull() ?: 0)
        is Number -> value.toInt()
        is String -> value.toIntOrNull() ?: 0
        else -> 0
    }
    return parsed.takeIf { it > 0 } ?: 0
}

internal fun wetrakrMediaIds(rows: JSONArray, forcedMovie: Boolean? = null): List<TitleId> =
    (0 until rows.length()).mapNotNull { index ->
        val row = rows.optJSONObject(index) ?: return@mapNotNull null
        val movie = forcedMovie ?: when (row.optString("type").lowercase()) {
            "movie" -> true
            "show", "tv" -> false
            else -> null
        } ?: return@mapNotNull null
        var id = wetrakrTmdbId(row.optJSONObject("ids"))
        if (id <= 0) {
            val direct = row.opt("tmdb_id")
            id = when (direct) {
                is Number -> direct.toInt()
                is String -> direct.toIntOrNull() ?: 0
                else -> 0
            }
        }
        if (id > 0) TitleId(movie, id) else null
    }.distinct()
