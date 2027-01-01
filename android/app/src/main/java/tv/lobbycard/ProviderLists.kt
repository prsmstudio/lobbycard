package tv.lobbycard

import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

internal enum class ListSection(val label: String) {
    PERSONAL("Browse my lists"), LIKED("Liked lists"), FOLLOWED("Followed lists"),
    COLLECTIONS("Collections"), PLAYLISTS("Video playlists")
}

/** Uses the TV's authenticated, size-limited transport for both browsing and generation. */
internal class ProviderLists(private val account: Account, private val send: (Request) -> String) {
    private fun named(row: JSONObject): LibraryList? {
        val id = row.optLong("id")
        return if (id > 0) LibraryList("$id", row.text("name").ifBlank { "List $id" }) else null
    }

    private fun trakt(owner: String, id: String? = null, page: Int = 1, liked: Boolean = false): List<JSONObject> {
        val oauth = account.refresh.isNotEmpty()
        if (liked && !oauth) throw SourceError("Connect Trakt to browse liked lists.")
        val user = if (owner == "me" && !oauth) account.access else owner
        if (user.isBlank()) throw SourceError("Connect Trakt to browse your lists.")
        val url = "https://api.trakt.tv/users/".toHttpUrl().newBuilder().addPathSegment(user)
        if (liked) url.addPathSegment("likes")
        url.addPathSegment("lists")
        if (id != null) url.addPathSegment(id).addPathSegment("items")
        if (id != null || liked) url.addQueryParameter("page", "$page").addQueryParameter("limit", "100")
        val req = Request.Builder().url(url.build()).header("trakt-api-version", "2")
            .header("trakt-api-key", account.client).header("Content-Type", "application/json")
        if (oauth) req.header("Authorization", "Bearer ${account.access}")
        return JSONArray(send(req.build())).objects()
    }

    fun traktLists(liked: Boolean = false): List<LibraryList> = buildList {
        for (page in 1..100) {
            val rows = trakt("me", page = page, liked = liked)
            for (entry in rows) {
                val row = if (liked) entry.optJSONObject("list") ?: continue else entry
                val id = row.optJSONObject("ids")?.optLong("trakt") ?: 0
                val owner = if (liked) row.optJSONObject("user")?.optJSONObject("ids")?.text("slug")
                    ?.takeIf { it.isNotEmpty() } ?: continue else "me"
                if (id > 0) add(LibraryList("$owner/$id", row.text("name").ifBlank { "List $id" }))
            }
            if (!liked || rows.size < 100) break
        }
    }

    fun traktItems(key: String): List<TitleId> {
        val owner = key.substringBefore('/')
        val id = key.substringAfter('/')
        require(listKey("Trakt", "trakt.tv/users/$owner/lists/$id") == key)
        val found = linkedSetOf<TitleId>()
        var previous: List<TitleId>? = null
        for (page in 1..100) {
            val rows = trakt(owner, id, page)
            val items = traktIds(rows.filter { it.has("movie") || it.has("show") })
            if (items.isNotEmpty() && items == previous) break
            previous = items
            found += items
            if (rows.size != 100) break // Older endpoints may return the whole list.
        }
        return found.toList()
    }

    private fun simkl(path: String): JSONObject {
        val url = "https://api.simkl.com/$path".toHttpUrl().newBuilder()
            .addQueryParameter("client_id", account.client)
            .addQueryParameter("app-name", "lobbycard")
            .addQueryParameter("app-version", BuildConfig.VERSION_NAME).build()
        val request = Request.Builder().url(url).header("Authorization", "Bearer ${account.access}")
            .header("User-Agent", "Lobbycard/${BuildConfig.VERSION_NAME}").build()
        val data = JSONObject(send(request))
        if (data.text("error") == "premium_only") throw SourceError("Simkl custom lists require PRO or VIP.")
        return data
    }

    private fun simklPages(path: String, field: String): Sequence<JSONObject> = sequence {
        for (page in 1..20) {
            val data = simkl("$path&limit=500&page=$page")
            yieldAll(data.getJSONArray(field).objects())
            if (page >= (data.optJSONObject("pagination")?.optInt("total_pages") ?: 1)) break
        }
    }

    fun simklLists(): List<LibraryList> {
        val userId = simkl("users/settings").getJSONObject("account").getLong("id")
        return simklPages("lists/user/$userId?followed=true&collaborants=true", "lists").mapNotNull(::named).toList()
    }

    fun simklItems(key: String): List<TitleId> {
        require(listKey("Simkl", key) == key)
        return simklPages("lists/$key?extended=full", "items").mapNotNull { row ->
            val movie = when (row.text("type")) {
                "movie" -> true
                "tv" -> false
                "anime" -> row.text("anime_type").equals("movie", true)
                else -> return@mapNotNull null
            }
            val id = row.optJSONObject("ids")?.optInt("tmdb") ?: 0
            if (id > 0) TitleId(movie, id) else null
        }.distinct().toList()
    }
}
