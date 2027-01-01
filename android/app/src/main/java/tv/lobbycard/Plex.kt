package tv.lobbycard

import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import org.w3c.dom.Element
import org.xml.sax.InputSource
import java.io.StringReader
import javax.xml.parsers.DocumentBuilderFactory
import java.io.IOException
import java.util.concurrent.TimeUnit

internal data class PlexPin(val id: Long, val code: String, val url: String = "https://plex.tv/link")

private fun parseXml(xml: String): Element {
    require(!xml.contains("<!DOCTYPE", ignoreCase = true))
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
                val body = response.body?.source() ?: return ""
                if (body.request(4L * 1024 * 1024 + 1)) throw IOException("Response too large.")
                body.readUtf8()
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
        val url = "https://plex.tv/api/v2/pins/${pin.id}".toHttpUrl().newBuilder()
            .addQueryParameter("code", pin.code).build()
        val request = headers(Request.Builder().url(url), clientId).get().build()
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

    private fun pages(account: Account, path: String): Sequence<Element> = sequence {
        val base = account.client.trimEnd('/')
        var start = 0
        do {
            val url = "$base/$path${if ('?' in path) '&' else '?'}X-Plex-Container-Start=$start&X-Plex-Container-Size=100"
            val page = parseXml(send(Request.Builder().url(url).header("X-Plex-Token", account.access)
                .header("Accept", "application/xml").build()))
            val rows = page.children()
            yieldAll(rows)
            start += rows.size
        } while (rows.isNotEmpty() && start < (page.getAttribute("totalSize").toIntOrNull() ?: 0))
    }

    fun lists(account: Account, playlists: Boolean): List<LibraryList> {
        val paths = if (playlists) sequenceOf("playlists?playlistType=video") else
            pages(account, "library/sections").filter { it.getAttribute("type") in setOf("movie", "show") }
                .mapNotNull { it.getAttribute("key").toLongOrNull() }.map { "library/sections/$it/collections" }
        val prefix = if (playlists) "playlist" else "collection"
        return paths.flatMap { pages(account, it) }.mapNotNull { row ->
            if (playlists && row.getAttribute("playlistType") !in setOf("", "video")) return@mapNotNull null
            val key = row.getAttribute("ratingKey").toLongOrNull() ?: return@mapNotNull null
            LibraryList("$prefix/$key", row.getAttribute("title").ifBlank { "List $key" })
        }.distinctBy { it.key }.toList()
    }

    fun listItems(account: Account, key: String): List<TitleId> {
        require(key.matches(Regex("(playlist|collection)/[0-9]+")))
        val id = key.substringAfter('/')
        val path = if (key.startsWith("playlist/")) "playlists/$id/items" else "library/collections/$id/items"
        val result = linkedSetOf<TitleId>()
        val series = linkedSetOf<Long>()
        fun add(item: Element) {
            val type = item.getAttribute("type")
            when (type) {
                "movie", "show" -> item.tmdbId().takeIf { it > 0 }?.let { result.add(TitleId(type == "movie", it)) }
                "episode" -> item.getAttribute("grandparentRatingKey").toLongOrNull()?.let(series::add)
                "season" -> item.getAttribute("parentRatingKey").toLongOrNull()?.let(series::add)
            }
        }
        pages(account, "$path?includeGuids=1").forEach(::add)
        for (batch in series.chunked(50))
            pages(account, "library/metadata/${batch.joinToString(",")}?includeGuids=1").forEach(::add)
        return result.toList()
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
