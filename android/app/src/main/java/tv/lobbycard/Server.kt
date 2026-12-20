package tv.lobbycard

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

enum class Theme { COLOR, DARK }

data class Card(val title: String, val image: HttpUrl, val action: String?, val certification: String = "")

private val itemLink = Regex("jellyfin://items/([A-Za-z0-9_-]+)")
internal fun jellyfinItemId(link: String?): String? =
    itemLink.matchEntire(link.orEmpty())?.groupValues?.get(1)

/** Only request artwork from the configured server, even on redirects. */
class Server(address: String, val theme: Theme, val familyOnly: Boolean = false) {
    private val base = address.trim().let {
        (if ("://" in it) it else "http://$it").toHttpUrlOrNull()
    }?.takeIf {
        it.username.isEmpty() && it.password.isEmpty() && it.encodedPath == "/" &&
            it.query == null && it.fragment == null
    } ?: throw IllegalArgumentException("Enter a host and port, for example 192.168.1.20:5000")

    val endpoint = base.newBuilder().addPathSegments("api/wallpaper/status")
        .addQueryParameter("theme", theme.name)
        .apply { if (familyOnly) addQueryParameter("family", "1") }.build()

    fun parse(json: String): Card {
        val data = JSONObject(json)
        val url = base.resolve(data.getString("imageUrl"))
        require(url != null && url.scheme == base.scheme && url.host == base.host &&
            url.port == base.port && url.username.isEmpty() && url.password.isEmpty() &&
            url.encodedPath.startsWith("/image/")) { "Unexpected image address" }
        return Card(data.getString("title"), url, data.optString("actionUrl")
            .takeIf { jellyfinItemId(it) != null }, data.optString("certification"))
    }

    private fun read(url: HttpUrl, maxBytes: Long): ByteArray {
        client.newCall(Request.Builder().url(url).build()).execute().use { response ->
            when (response.code) {
                503 -> throw IOException("Generate wallpapers on the server first.")
                404 -> throw IOException("No wallpaper found for this theme.")
                200 -> Unit
                else -> throw IOException("Server returned HTTP ${response.code}.")
            }
            val source = response.body?.source() ?: throw IOException("Empty response")
            if (source.request(maxBytes + 1)) throw IOException("Response too large")
            return source.readByteArray()
        }
    }

    fun download(file: File): Card {
        val card = parse(read(endpoint, 65536).decodeToString())
        file.writeBytes(read(card.image, 16L * 1024 * 1024))
        return card
    }

    fun generate() {
        val url = base.newBuilder().addPathSegments("api/generate").build()
        val body = JSONObject().put("family", familyOnly).toString()
            .toRequestBody("application/json".toMediaType())
        val request = Request.Builder().url(url).post(body).build()
        client.newCall(request).execute().use { response ->
            if (response.code !in 200..299) throw IOException("Server returned HTTP ${response.code}.")
        }
    }

    /** Ask the server not to generate this title again. */
    fun exclude(title: String) {
        val url = base.newBuilder().addPathSegments("api/exclude").build()
        val body = JSONObject().put("title", title).toString()
            .toRequestBody("application/json".toMediaType())
        val request = Request.Builder().url(url).post(body).build()
        client.newCall(request).execute().use { response ->
            if (response.code !in 200..299) throw IOException("Server returned HTTP ${response.code}.")
        }
    }

    companion object {
        private val client = OkHttpClient.Builder().followRedirects(false)
            .callTimeout(12, TimeUnit.SECONDS).build()
    }
}
