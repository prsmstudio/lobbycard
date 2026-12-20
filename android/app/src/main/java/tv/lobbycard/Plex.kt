package tv.lobbycard

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import org.w3c.dom.Element
import org.xml.sax.InputSource
import java.io.IOException
import java.io.StringReader
import java.util.concurrent.TimeUnit
import javax.xml.parsers.DocumentBuilderFactory

internal data class PlexPin(val id: Long, val code: String, val url: String = "https://plex.tv/link")

private fun parseXml(xml: String): Element {
    val factory = DocumentBuilderFactory.newInstance()
    runCatching { factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
    runCatching { factory.setFeature("http://xml.org/sax/features/external-general-entities", false) }
    runCatching { factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
    factory.isExpandEntityReferences = false
    val builder = factory.newDocumentBuilder()
    return builder.parse(InputSource(StringReader(xml))).documentElement
}

private fun Element.children(): List<Element> {
    val out = mutableListOf<Element>()
    val nodes = childNodes
    for (index in 0 until nodes.length) {
        val node = nodes.item(index)
        if (node is Element) out.add(node)
    }
    return out
}

private fun Element.tmdbId(): Int {
    val direct = Regex("(?:tmdb://|themoviedb://)(\\d+)").find(getAttribute("guid"))?.groupValues?.get(1)
    if (direct != null) return direct.toIntOrNull() ?: 0
    for (child in children()) {
        if (child.tagName == "Guid") {
            val id = Regex("(?:tmdb|themoviedb)://(\\d+)")
                .find(child.getAttribute("id"))?.groupValues?.get(1)
            if (id != null) return id.toIntOrNull() ?: 0
        }
    }
    return 0
}

/** Parse Plex Video/Directory entries that carry a TMDB guid. */
internal fun parsePlexItems(xml: String, forcedMovie: Boolean? = null): List<TitleId> {
    val found = linkedSetOf<TitleId>()
    fun visit(element: Element) {
        val tag = element.tagName
        if (tag == "Video" || tag == "Directory") {
            val type = element.getAttribute("type").lowercase()
            val movie = when {
                tag == "Video" && type == "movie" -> true
                tag == "Video" && type == "episode" -> null
                tag == "Video" -> forcedMovie ?: true
                type == "show" -> false
                type == "movie" -> true
                else -> forcedMovie
            }
            if (movie != null) {
                val id = element.tmdbId()
                if (id > 0) found.add(TitleId(movie, id))
            }
        }
        for (child in element.children()) visit(child)
    }
    val root = parseXml(xml)
    visit(root)
    return found.toList()
}

internal class Plex(private val send: (Request) -> String = defaultSend) {
    companion object {
        private val client = OkHttpClient.Builder().followRedirects(false)
            .callTimeout(20, TimeUnit.SECONDS).build()

        private fun read(request: Request): String =
            client.newCall(request).execute().use { response ->
                if (response.code == 401 || response.code == 403) throw SourceError("Check your Plex account.")
                if (!response.isSuccessful) throw IOException("Plex returned HTTP ${response.code}.")
                val body = response.body?.string() ?: return ""
                if (body.length > 4 * 1024 * 1024) throw IOException("Response too large.")
                body
            }

        private val defaultSend: (Request) -> String = ::read
        private const val product = "Lobbycard"
    }

    private fun headers(builder: Request.Builder, clientId: String, token: String? = null) = builder
        .header("X-Plex-Product", product)
        .header("X-Plex-Client-Identifier", clientId)
        .header("Accept", "application/json")
        .apply { if (!token.isNullOrBlank()) header("X-Plex-Token", token) }

    fun startPin(clientId: String): PlexPin {
        val request = headers(Request.Builder().url("https://plex.tv/api/v2/pins"), clientId)
            .post("".toRequestBody("application/json".toMediaType())).build()
        val body = JSONObject(send(request))
        val id = body.getLong("id")
        val code = body.getString("code")
        require(id > 0 && code.isNotBlank())
        return PlexPin(id, code)
    }

    fun pollPin(clientId: String, pin: PlexPin): String? {
        val request = headers(Request.Builder().url("https://plex.tv/api/v2/pins/${pin.id}?code=${pin.code}"), clientId)
            .get().build()
        val body = JSONObject(send(request))
        if (body.isNull("authToken")) return null
        return body.optString("authToken").takeIf { it.isNotBlank() }
    }

    fun account(clientId: String, token: String): Account {
        val request = headers(Request.Builder().url(
            "https://plex.tv/api/v2/resources?includeHttps=1&includeRelay=1"), clientId, token).get().build()
        val resources = JSONArray(send(request))
        val servers = (0 until resources.length()).mapNotNull { resources.optJSONObject(it) }
            .filter { it.optString("provides").split(',').any { part -> part.trim() == "server" } }
        val server = servers.firstOrNull { it.optBoolean("owned", false) } ?: servers.firstOrNull()
            ?: throw SourceError("No Plex server found on this account.")
        val connections = server.optJSONArray("connections")?.let { array ->
            (0 until array.length()).mapNotNull { array.optJSONObject(it) }
                .filter { it.optString("uri").startsWith("http") }
        }.orEmpty()
        val connection = connections.filter { !it.optBoolean("relay", false) && it.optBoolean("local", false) }
            .firstOrNull() ?: connections.filter { !it.optBoolean("relay", false) }
            .firstOrNull() ?: connections.firstOrNull()
            ?: throw SourceError("No reachable Plex server connection found.")
        val uri = connection.getString("uri").trimEnd('/')
        val clientIdentifier = server.optString("clientIdentifier")
        val name = server.optString("name")
        return Account(uri, token, clientIdentifier, clientId, issuer = name)
    }

    fun titles(account: Account, media: MediaFilter, recent: Boolean): List<TitleId> {
        val token = account.access.takeIf { it.isNotBlank() }
            ?: throw SourceError("Connect Plex first.")
        val base = account.client.trimEnd('/')
        val sectionsRequest = Request.Builder().url("$base/library/sections")
            .header("X-Plex-Token", token).header("Accept", "application/xml").build()
        val root = parseXml(send(sectionsRequest))
        val sections = root.children().filter { it.tagName == "Directory" }
            .mapNotNull { section ->
                val key = section.getAttribute("key")
                val type = section.getAttribute("type")
                if (!key.matches(Regex("\\d+")) || type !in setOf("movie", "show")) return@mapNotNull null
                Triple(key, type == "movie", section)
            }
        val found = linkedSetOf<TitleId>()
        for ((key, movie, _) in sections) {
            if (movie && !media.movies) continue
            if (!movie && !media.series) continue
            val path = if (recent) "recentlyAdded" else "all"
            val url = "$base/library/sections/$key/$path?X-Plex-Container-Start=0&X-Plex-Container-Size=200"
            val request = Request.Builder().url(url)
                .header("X-Plex-Token", token).header("Accept", "application/xml").build()
            found.addAll(parsePlexItems(send(request), forcedMovie = movie))
        }
        return found.toList()
    }
}
