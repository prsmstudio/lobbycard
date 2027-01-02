package tv.lobbycard

import okhttp3.ConnectionPool
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import org.json.JSONArray
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.TimeUnit

enum class Theme { COLOR, DARK }

data class Card(val title: String, val image: HttpUrl, val action: String?, val certification: String = "",
                val availabilityDay: String = "")
internal fun renderBody(titles: List<TitleId>, familyOnly: Boolean, theme: Theme,
                        look: Look = Look.DEFAULT): String {
    require(titles.size in 1..100)
    val paths = JSONArray()
    titles.forEach { paths.put(it.artworkKey) }
    val body = JSONObject().put("family", familyOnly).put("theme", theme.name).put("titles", paths)
    if (look != Look.DEFAULT) body.put("look", look.toJson())
    return body.toString()
}

private val itemLink = Regex("jellyfin://items/([A-Za-z0-9_-]+)")
internal fun jellyfinItemId(link: String?): String? =
    itemLink.matchEntire(link.orEmpty())?.groupValues?.get(1)

class ServerAuthException(message: String) : IOException(message)

private const val ADDRESS_HELP = "Enter a host and port, for example 192.168.1.20:5000"

/** Local LAN hosts may keep using plain HTTP; public/remote hosts require HTTPS. */
internal fun isLocalServerHost(host: String): Boolean {
    val h = host.lowercase().trimEnd('.')
    if (h == "localhost" || h == "::1" || h == "0:0:0:0:0:0:0:1") return true
    if (h.endsWith(".local") || h.endsWith(".lan") || h.endsWith(".home.arpa")) return true
    if (":" in h) {
        val first = h.substringBefore(':')
        if (first.length in 1..4 && first.all { it in "0123456789abcdef" }) {
            val value = first.toInt(16)
            if ((value and 0xfe00) == 0xfc00 || (value and 0xffc0) == 0xfe80) return true
        }
        return false
    }
    val parts = h.split('.')
    if (parts.size == 4 && parts.all { it.isNotEmpty() && it.length <= 3 && it.all(Char::isDigit) }) {
        val nums = parts.mapNotNull { it.toIntOrNull() }
        if (nums.size == 4 && nums.all { it in 0..255 }) {
            return nums[0] == 10 || nums[0] == 127 || nums[0] == 169 && nums[1] == 254 ||
                nums[0] == 192 && nums[1] == 168 ||
                nums[0] == 172 && nums[1] in 16..31
        }
    }
    // Single-label LAN hostnames such as "lobbycard" or "nas".
    return '.' !in h && ':' !in h
}

internal fun parseServerBase(address: String): HttpUrl {
    val trimmed = address.trim()
    require(trimmed.isNotEmpty()) { ADDRESS_HELP }
    val candidate = if ("://" in trimmed) trimmed else {
        val assumed = "http://$trimmed".toHttpUrlOrNull()
            ?: throw IllegalArgumentException(ADDRESS_HELP)
        val scheme = if (isLocalServerHost(assumed.host)) "http" else "https"
        "$scheme://$trimmed"
    }
    val url = candidate.toHttpUrlOrNull() ?: throw IllegalArgumentException(ADDRESS_HELP)
    require(url.username.isEmpty() && url.password.isEmpty() && url.encodedPath == "/" &&
        url.query == null && url.fragment == null) { ADDRESS_HELP }
    require(url.scheme == "https" || isLocalServerHost(url.host)) {
        "Use HTTPS for remote servers, for example https://${url.host}"
    }
    return url
}

internal fun serverOriginKey(address: String): String? =
    runCatching { parseServerBase(address).toString().trimEnd('/') }.getOrNull()

internal fun serverHttpError(code: Int): IOException = when (code) {
    401 -> ServerAuthException("Pair this TV with the server.")
    403 -> IOException("This TV doesn’t have access. Pair it again or check the server.")
    426 -> IOException("This server requires HTTPS. Use its https:// address.")
    429 -> IOException("Server is busy. Try again shortly.")
    else -> IOException("Server returned HTTP $code.")
}

/** Only request artwork from the configured server, even on redirects. */
class Server internal constructor(address: String, val theme: Theme, val familyOnly: Boolean = false,
             private val token: String? = null, private val look: Look = Look.DEFAULT) {
    internal val base = parseServerBase(address)

    val endpoint = base.newBuilder().addPathSegments("api/wallpaper/status")
        .addQueryParameter("theme", theme.name)
        .apply {
            if (familyOnly) addQueryParameter("family", "1")
        }.build()

    fun parse(json: String): Card {
        val data = JSONObject(json)
        val url = base.resolve(data.getString("imageUrl"))
        require(url != null && url.scheme == base.scheme && url.host == base.host &&
            url.port == base.port && url.username.isEmpty() && url.password.isEmpty() &&
            url.encodedPath.startsWith("/image/")) { "Unexpected image address" }
        return Card(data.getString("title"), url, data.optString("actionUrl")
            .takeIf { jellyfinItemId(it) != null }, data.optString("certification"),
            data.optString("availabilityDay").takeIf { it.matches(Regex("\\d{4}-\\d{2}-\\d{2}")) }.orEmpty())
    }

    /** Build an authenticated request only for the configured server origin. */
    internal fun request(url: HttpUrl, json: String? = null): Request {
        require(url.scheme == base.scheme && url.host == base.host && url.port == base.port) {
            "Unexpected server address"
        }
        val builder = Request.Builder().url(url)
        if (!token.isNullOrBlank()) builder.header("Authorization", "Bearer $token")
        if (json != null) builder.post(json.toRequestBody("application/json".toMediaType()))
        return builder.build()
    }

    private fun read(url: HttpUrl, maxBytes: Long, json: String? = null, calls: FocusCalls? = null): ByteArray {
        return client.newCall(request(url, json)).readResponse(calls) { response ->
            when (response.code) {
                200 -> Unit
                401, 403, 426, 429 -> throw serverHttpError(response.code)
                503 -> throw IOException("Generate wallpapers on the server first.")
                404 -> throw IOException("No matching wallpaper. Try another list or ratings setting.")
                else -> throw serverHttpError(response.code)
            }
            val source = response.body?.source() ?: throw IOException("Empty response")
            if (source.request(maxBytes + 1)) throw IOException("Response too large")
            source.readByteArray()
        }
    }

    internal fun batch(titles: List<TitleId>): List<Pair<TitleId, Card>> {
        val url = endpoint.newBuilder().addQueryParameter("batch", "1").build()
        return parseBatch(read(url, 512L * 1024, renderBody(titles, familyOnly, theme, look)).decodeToString(), titles)
    }

    internal fun parseBatch(json: String, titles: List<TitleId>): List<Pair<TitleId, Card>> {
        val rows = JSONObject(json).optJSONArray("cards")
            ?: throw IOException("Update the Lobbycard server to preview full batches.")
        val byPath = (0 until rows.length()).map { rows.getJSONObject(it) }.associateBy { it.getString("path") }
        return titles.distinctBy { it.artworkKey }.mapNotNull { title ->
            val row = byPath[title.artworkKey] ?: return@mapNotNull null
            title to parse(row.toString()).copy(action = title.action)
        }
    }

    internal fun download(file: File, card: Card) {
        file.writeBytes(read(card.image, 16L * 1024 * 1024))
    }

    /** One transient image. Never submit a replacement batch for a launcher focus event. */
    internal fun focused(file: File, id: TitleId, calls: FocusCalls) {
        val url = base.newBuilder().addPathSegments("api/render/focus").build()
        val localLook = look.copy(availability = look.availability.copy(region = look.availability.country))
        val body = JSONObject(renderBody(listOf(id), familyOnly, theme, localLook))
            .put("localDay", java.time.LocalDate.now().toString())
        file.writeBytes(read(url, 16L * 1024 * 1024, body.toString(), calls))
    }

    private val capabilities by lazy { status() }

    internal fun requireMultipleBackdrops() {
        if (!capabilities.optBoolean("supportsMultipleBackdrops")) {
            throw IOException("Update the server for multiple backdrops, or set Backdrops per title to 1.")
        }
    }

    internal fun generate(titles: List<TitleId>, label: String): String {
        // Older servers accept unknown JSON fields and would silently render the original layout.
        if (titles.any { it.backdrop.isNotEmpty() }) requireMultipleBackdrops()
        if (look != Look.DEFAULT && !capabilities.optBoolean("supportsLook")) {
            throw IOException("Update the server for custom looks, or reset Look to defaults.")
        }
        val availability = capabilities.optBoolean("supportsAvailability")
        if ((!look.drawsGradient || !look.drawsInformation) && !capabilities.optBoolean("supportsArtworkControls")) {
            throw IOException("Update the Lobbycard server for artwork and gradient controls.")
        }
        if (look.boxStyle != BoxStyle() && !capabilities.optBoolean("supportsBoxStyle")) {
            throw IOException("Update the Lobbycard server for custom box styles.")
        }
        if (availability && look.availability.providers && !capabilities.optBoolean("supportsServiceBox")) {
            throw IOException("Update the server for grouped service logos, or disable Streaming and Rent & buy.")
        }
        if (look.ratingFallback && !capabilities.optBoolean("supportsRatingFallback")) {
            throw IOException("Update the server for rating backups, or turn off Rating fallback.")
        }
        if (!availability && look.availability != Availability()) {
            throw IOException("Update the server to 1.2.1 for availability settings.")
        }
        val url = base.newBuilder().addPathSegments("api/render").build()
        val requestLook = if (availability)
            look.copy(availability = look.availability.copy(region = look.availability.country)) else look
        val body = JSONObject(renderBody(titles, familyOnly, theme, requestLook)).put("label", label.take(120))
            .apply { if (availability) put("localDay", java.time.LocalDate.now().toString()) }.toString()
        client.newCall(request(url, body)).execute().use { response ->
            when (response.code) {
                202 -> {
                    val reply = response.body?.source() ?: throw IOException("Empty response")
                    if (reply.request(4097)) throw IOException("Response too large")
                    return JSONObject(reply.readByteArray().decodeToString()).optString("id")
                        .takeIf { it.matches(Regex("[a-f0-9]{32}")) }
                        ?: throw IOException("Update the Lobbycard server for background jobs.")
                }
                401, 403, 426, 429 -> throw serverHttpError(response.code)
                404, 405 -> throw IOException("Update the Lobbycard server to render TV lists.")
                409 -> throw IOException("Server busy. Try again after the current batch.")
                else -> throw serverHttpError(response.code)
            }
        }
    }

    private fun status(): JSONObject {
        val url = base.newBuilder().addPathSegments("api/status").build()
        return JSONObject(read(url, 65536).decodeToString())
    }

    internal fun job(): JSONObject = status().getJSONObject("job")

    /** Ask the server not to generate this title again. */
    fun exclude(title: String) {
        val url = base.newBuilder().addPathSegments("api/exclude").build()
        val body = JSONObject().put("title", title).toString()
        client.newCall(request(url, body)).execute().use { response ->
            if (response.code !in 200..299) throw serverHttpError(response.code)
        }
    }

    internal fun restoreExcluded(title: String) {
        val url = base.newBuilder().addPathSegments("api/excluded/restore").build()
        val body = JSONObject().put("title", title).toString()
        client.newCall(request(url, body)).execute().use { response ->
            when (response.code) {
                in 200..299 -> Unit
                404 -> throw SourceError("Update the Lobbycard server to restore individual titles.")
                409 -> throw SourceError("Wait for the server to finish rendering, then try again.")
                else -> throw serverHttpError(response.code)
            }
        }
    }

    companion object {
        private val client = OkHttpClient.Builder().followRedirects(false)
            .callTimeout(12, TimeUnit.SECONDS).build()
    }
}

data class ServerPairCode(val id: String, val code: String, val expiresIn: Int)

internal fun newPairingVerifier(): String {
    val bytes = ByteArray(32)
    SecureRandom().nextBytes(bytes)
    return bytes.joinToString("") { "%02x".format(it) }
}

internal fun serverPairingChallenge(verifier: String): String =
    MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }

internal fun serverDeviceName(model: String?): String {
    val clean = model.orEmpty().filter { it.code >= 32 && it.code != 127 }.trim()
    return "Lobbycard on ${clean.ifBlank { "Android TV" }}".take(80)
}

/** TV pairing against a server with LOBBYCARD_AUTH_ENABLED=true. */
class ServerPairing(address: String, private val send: (Request) -> Pair<Int, JSONObject> = ::exchangePairing) {
    val base = parseServerBase(address)

    companion object {
        private val client = OkHttpClient.Builder().followRedirects(false)
            // Pairing polls are infrequent; avoid reusing a connection an idle proxy may close.
            .connectionPool(ConnectionPool(0, 1, TimeUnit.SECONDS))
            .callTimeout(12, TimeUnit.SECONDS).build()
        private val jsonType = "application/json".toMediaType()

        private fun exchangePairing(request: Request): Pair<Int, JSONObject> =
            client.newCall(request).execute().use { response ->
                val source = response.body?.source() ?: throw IOException("Empty pairing response.")
                if (source.request(8193)) throw IOException("Pairing response too large.")
                val raw = source.readByteArray().decodeToString()
                val body = try {
                    if (raw.isBlank()) JSONObject() else JSONObject(raw)
                } catch (error: Exception) {
                    if (response.code in 200..299) throw IOException("Invalid pairing response.")
                    JSONObject()
                }
                response.code to body
            }
    }

    private fun error(status: Int): SourceError = when (status) {
        401 -> SourceError("Sign in to the server gallery, then try pairing again.")
        403 -> SourceError("Administrator access required on the server.")
        404 -> SourceError("This server does not require pairing.")
        410 -> SourceError("Pairing code expired. Get a new code.")
        426 -> SourceError("This server requires HTTPS. Use its https:// address.")
        429 -> SourceError("Too many attempts. Wait a minute and try again.")
        else -> SourceError("Server returned HTTP $status.")
    }

    fun start(device: String, verifier: String): ServerPairCode {
        val url = base.newBuilder().addPathSegments("api/pair/request").build()
        val payload = JSONObject().put("device", device).put("challenge", serverPairingChallenge(verifier))
        val request = Request.Builder().url(url)
            .post(payload.toString().toRequestBody(jsonType)).build()
        val (status, reply) = send(request)
        if (status != 200) throw error(status)
        val id = reply.optString("id")
        val code = reply.optString("code")
        val expiresIn = reply.optInt("expiresIn")
        if (!id.matches(Regex("[a-f0-9]{16,64}")) || !code.matches(Regex("[A-Z0-9]{4}-[A-Z0-9]{4}")) ||
            expiresIn !in 30..600) throw SourceError("Invalid pairing response.")
        return ServerPairCode(id, code, expiresIn)
    }

    fun poll(id: String, verifier: String): String? {
        val url = base.newBuilder().addPathSegments("api/pair/token").build()
        val payload = JSONObject().put("id", id).put("verifier", verifier)
        val request = Request.Builder().url(url)
            .post(payload.toString().toRequestBody(jsonType)).build()
        val (status, reply) = send(request)
        if (status != 200) throw error(status)
        if (reply.optString("status") == "pending") return null
        val token = reply.optString("token")
        if (!token.matches(Regex("[A-Za-z0-9_-]{32,128}"))) throw SourceError("Invalid pairing response.")
        return token
    }
}
