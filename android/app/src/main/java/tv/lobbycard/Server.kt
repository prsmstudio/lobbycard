package tv.lobbycard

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
import java.util.concurrent.TimeUnit

enum class Theme { COLOR, DARK }

data class Card(val title: String, val image: HttpUrl, val action: String?, val certification: String = "")
internal fun renderBody(titles: List<TitleId>, familyOnly: Boolean, theme: Theme): String {
    require(titles.size in 1..100)
    val paths = JSONArray()
    titles.forEach { paths.put(it.path) }
    return JSONObject().put("family", familyOnly).put("theme", theme.name).put("titles", paths).toString()
}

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
            .takeIf { jellyfinItemId(it) != null }, data.optString("certification"))
    }

    private fun read(url: HttpUrl, maxBytes: Long, json: String? = null): ByteArray {
        val request = Request.Builder().url(url)
        if (json != null) request.post(json.toRequestBody("application/json".toMediaType()))
        client.newCall(request.build()).execute().use { response ->
            when (response.code) {
                503 -> throw IOException("Generate wallpapers on the server first.")
                404 -> throw IOException("No matching wallpaper. Try another list or ratings setting.")
                200 -> Unit
                else -> throw IOException("Server returned HTTP ${response.code}.")
            }
            val source = response.body?.source() ?: throw IOException("Empty response")
            if (source.request(maxBytes + 1)) throw IOException("Response too large")
            return source.readByteArray()
        }
    }

    internal fun batch(titles: List<TitleId>): List<Pair<TitleId, Card>> {
        val url = endpoint.newBuilder().addQueryParameter("batch", "1").build()
        return parseBatch(read(url, 512L * 1024, renderBody(titles, familyOnly, theme)).decodeToString(), titles)
    }

    internal fun parseBatch(json: String, titles: List<TitleId>): List<Pair<TitleId, Card>> {
        val rows = JSONObject(json).optJSONArray("cards")
            ?: throw IOException("Update the Lobbycard server to preview full batches.")
        val byPath = (0 until rows.length()).map { rows.getJSONObject(it) }.associateBy { it.getString("path") }
        return titles.distinctBy { it.path }.mapNotNull { title ->
            val row = byPath[title.path] ?: return@mapNotNull null
            title to parse(row.toString()).copy(action = title.action)
        }
    }

    internal fun download(file: File, card: Card) {
        file.writeBytes(read(card.image, 16L * 1024 * 1024))
    }

    internal fun generate(titles: List<TitleId>, label: String): String {
        val url = base.newBuilder().addPathSegments("api/render").build()
        val body = JSONObject(renderBody(titles, familyOnly, theme)).put("label", label.take(120)).toString()
            .toRequestBody("application/json".toMediaType())
        val request = Request.Builder().url(url).post(body).build()
        client.newCall(request).execute().use { response ->
            when (response.code) {
                202 -> {
                    val reply = response.body?.source() ?: throw IOException("Empty response")
                    if (reply.request(4097)) throw IOException("Response too large")
                    return JSONObject(reply.readByteArray().decodeToString()).optString("id")
                        .takeIf { it.matches(Regex("[a-f0-9]{32}")) }
                        ?: throw IOException("Update the Lobbycard server for background jobs.")
                }
                404, 405 -> throw IOException("Update the Lobbycard server to render TV lists.")
                409 -> throw IOException("Server busy. Try again after the current batch.")
                else -> throw IOException("Server returned HTTP ${response.code}.")
            }
        }
    }

    internal fun job(): JSONObject {
        val url = base.newBuilder().addPathSegments("api/status").build()
        return JSONObject(read(url, 65536).decodeToString()).getJSONObject("job")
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
