package tv.lobbycard

import android.content.Context
import android.util.AtomicFile
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.temporal.ChronoUnit

internal enum class MediaFilter(val label: String) {
    MOVIES("Movies"), SERIES("TV series"), BOTH("Both");

    val movies get() = this != SERIES
    val series get() = this != MOVIES
}

internal fun MediaFilter.labelFor(provider: String): String = label

/** Plain-language media labels for the v2 Library screen. */
internal fun MediaFilter.libraryLabelFor(provider: String): String = when (this) {
    MediaFilter.MOVIES -> "Movies"
    MediaFilter.SERIES -> "Series"
    MediaFilter.BOTH -> "Movies & series"
}

internal enum class Source(val label: String, val provider: String, val custom: Boolean = false) {
    TRENDING("Weekly trending", "TMDB"),
    TMDB_POPULAR("Popular", "TMDB"),
    TMDB_TOP_RATED("Top rated", "TMDB"),
    TMDB_IN_CINEMAS("In cinemas", "TMDB"),
    TMDB_UPCOMING("Upcoming", "TMDB"),
    TMDB_LIST("Public lists", "TMDB", true),
    TMDB_DISCOVER("Discover", "TMDB", true),
    TRAKT_TRENDING("Trending", "Trakt"),
    TRAKT_POPULAR("Popular", "Trakt"),
    TRAKT_IN_CINEMAS("In cinemas", "Trakt"),
    TRAKT_TOP_RATED("Top rated", "Trakt"),
    TRAKT_UPCOMING("Upcoming", "Trakt"),
    TRAKT_LIST("Watchlist", "Trakt"),
    TRAKT_FAVORITES("Favorites", "Trakt"),
    TRAKT_HISTORY("History", "Trakt"),
    TRAKT_CUSTOM("My lists", "Trakt", true),
    SIMKL_TRENDING_TODAY("Trending today", "Simkl"),
    SIMKL_TRENDING_WEEK("Trending this week", "Simkl"),
    SIMKL_TRENDING_MONTH("Trending this month", "Simkl"),
    SIMKL_PLANNED("Plan to Watch", "Simkl"),
    SIMKL_HISTORY("History", "Simkl"),
    SIMKL_CUSTOM("My lists", "Simkl", true),
    WETRAKR_TRENDING("Trending", "WeTrakr"),
    WETRAKR_POPULAR("Popular", "WeTrakr"),
    WETRAKR_WATCHING("Watching", "WeTrakr"),
    WETRAKR_WAITING("Waiting", "WeTrakr"),
    WETRAKR_PLANNING("Plan to Watch", "WeTrakr"),
    WETRAKR_WATCHED("Watched history", "WeTrakr"),
    WETRAKR_CUSTOM("My lists", "WeTrakr", true),
    JELLYFIN("Library", "Jellyfin"),
    JELLYFIN_LIST("Collections & playlists", "Jellyfin", true),
    EMBY("Library", "Emby"),
    EMBY_LIST("Collections & playlists", "Emby", true),
    PLEX_LIBRARY("Library", "Plex"),
    PLEX_RECENT("Recently added", "Plex"),
    PLEX_LIST("Collections & playlists", "Plex", true);

    val display get() = "$provider $label"
    val requiresAccount get() = when (this) {
        TRAKT_TRENDING, TRAKT_POPULAR, TRAKT_IN_CINEMAS, TRAKT_TOP_RATED, TRAKT_UPCOMING,
        SIMKL_TRENDING_TODAY, SIMKL_TRENDING_WEEK, SIMKL_TRENDING_MONTH -> false
        else -> true
    }

    companion object {
        fun forProvider(provider: String) = entries.filter { it.provider == provider }
        val providers get() = entries.map { it.provider }.distinct()
    }
}

internal class SourceError(message: String) : IOException(message)
internal fun simklCache(c: Context) = AtomicFile(File(c.noBackupFilesDir, "simkl-items.json"))

private fun JSONArray.rows() = (0 until length()).mapNotNull { optJSONObject(it) }

internal fun traktIds(items: JSONArray): List<TitleId> = traktIds(items.rows())

internal fun traktIds(rows: List<JSONObject>, forcedMovie: Boolean? = null): List<TitleId> =
    rows.mapNotNull { row ->
        val movie = row.optJSONObject("movie")
        val show = row.optJSONObject("show")
        val wrapped = movie ?: show
        val ids = (wrapped ?: row).optJSONObject("ids")
        val id = ids?.optString("tmdb")?.toIntOrNull()?.takeIf { it > 0 }
            ?: ids?.optInt("tmdb") ?: 0
        val isMovie = when {
            movie != null -> true
            show != null || row.optJSONObject("episode") != null -> false
            else -> forcedMovie ?: (row.optString("type").lowercase() != "show")
        }
        if (id > 0) TitleId(isMovie, id) else null
    }.distinct()

internal fun simklTrendingIds(items: JSONArray, movie: Boolean): List<TitleId> =
    items.rows().mapNotNull { row ->
        val ids = row.optJSONObject("ids") ?: return@mapNotNull null
        val id = ids.optString("tmdb").toIntOrNull()?.takeIf { it > 0 }
            ?: ids.optInt("tmdb") ?: 0
        if (id > 0) TitleId(movie, id) else null
    }.distinct()

// Store only IDs and status timestamps. Changed statuses replace old memberships.
internal fun mergeSimkl(index: JSONObject, changes: JSONObject) {
    for (type in listOf("movies", "shows")) {
        val movie = type == "movies"
        for (row in changes.optJSONArray(type)?.rows().orEmpty()) {
            val ids = row.optJSONObject(if (movie) "movie" else "show")?.optJSONObject("ids") ?: continue
            val id = ids.optInt("tmdb")
            val key = "$type/${ids.optString("simkl", "tmdb$id")}"
            index.remove(key)
            if (id <= 0 || row.optString("status") !in setOf("plantowatch", "watching", "completed")) continue
            index.put(key, JSONObject().put("movie", movie).put("id", id)
                .put("status", row.optString("status")).put("watched", row.optString("last_watched_at")))
        }
    }
}

internal fun simklIds(index: JSONObject, planned: Boolean, cutoff: Instant): List<TitleId> =
    index.keys().asSequence().mapNotNull { key ->
        val item = index.getJSONObject(key)
        val queued = item.getString("status") == "plantowatch"
        if (queued != planned) return@mapNotNull null
        if (!planned) {
            val watched = runCatching { Instant.parse(item.getString("watched")) }.getOrNull()
            if (watched == null || watched < cutoff) return@mapNotNull null
        }
        TitleId(item.getBoolean("movie"), item.getInt("id"))
    }.distinct().toList()

internal fun syncSimkl(state: JSONObject, call: (String) -> JSONObject): JSONObject {
    val activity = call("activities")
    val previous = state.optJSONObject("activity")
    val items = state.optJSONObject("items") ?: JSONObject()
    val stamp = activity.getString("all")
    if (stamp == previous?.optString("all")) return items
    val delta = previous?.let { "?date_from=${it.getString("all")}" }.orEmpty()
    mergeSimkl(items, call("all-items$delta"))
    if (previous != null && listOf("movies", "tv_shows").any {
        activity.optJSONObject(it)?.optString("removed_from_list") !=
            previous.optJSONObject(it)?.optString("removed_from_list")
    }) {
        val current = call("all-items?extended=simkl_ids_only")
        val live = mutableSetOf<String>()
        for (type in listOf("movies", "shows")) {
            for (row in current.optJSONArray(type)?.rows().orEmpty()) {
                val obj = row.optJSONObject(if (type == "movies") "movie" else "show") ?: row
                live.add("$type/${obj.getJSONObject("ids").get("simkl")}")
            }
        }
        items.keys().asSequence().toList().filterNot(live::contains).forEach(items::remove)
    }
    state.put("activity", activity).put("items", items)
    return items
}

internal class Tracking(private val account: Account, private val request: (Request) -> String) {
    private val now = Instant.now().truncatedTo(ChronoUnit.SECONDS)
    private val since = now.minus(30, ChronoUnit.DAYS)

    private fun traktRequest(url: okhttp3.HttpUrl.Builder, access: String? = null): Request {
        val builder = Request.Builder().url(url.build()).header("trakt-api-version", "2")
            .header("trakt-api-key", account.client).header("Content-Type", "application/json")
        if (!access.isNullOrEmpty()) builder.header("Authorization", "Bearer $access")
        return builder.build()
    }

    private fun user() = if (account.refresh.isNotEmpty()) "me" else account.access

    private fun traktPrivate(path: List<String>, history: Boolean,
                             forcedMovie: Boolean? = null): List<TitleId> {
        val url = "https://api.trakt.tv/".toHttpUrl().newBuilder()
            .addPathSegment("users").addPathSegment(user())
        path.forEach { url.addPathSegment(it) }
        url.addQueryParameter("limit", "100")
        if (history) url.addQueryParameter("start_at", since.toString())
        val access = if (account.refresh.isNotEmpty()) account.access else null
        return traktIds(JSONArray(request(traktRequest(url, access))).rows(), forcedMovie)
    }

    fun trakt(history: Boolean) = traktPrivate(listOf(if (history) "history" else "watchlist"), history)

    fun traktFavorites(movie: Boolean) =
        traktPrivate(listOf("favorites", if (movie) "movies" else "shows"), false, movie)

    fun traktPublic(endpoint: List<String>, movie: Boolean, topRated: Boolean = false): List<TitleId> {
        val url = "https://api.trakt.tv/".toHttpUrl().newBuilder()
        endpoint.forEach { url.addPathSegment(it) }
        url.addQueryParameter("limit", "100")
        if (topRated) url.addQueryParameter("extended", "full")
        val rows = JSONArray(request(traktRequest(url))).rows()
        val ordered = if (topRated) rows.sortedByDescending {
            (it.optJSONObject("movie") ?: it.optJSONObject("show") ?: it).optDouble("rating", 0.0)
        } else rows
        return traktIds(ordered, movie)
    }

    fun simkl(c: Context, planned: Boolean): List<TitleId> {
        val cache = simklCache(c)
        val state = if (cache.baseFile.exists()) JSONObject(cache.readFully().decodeToString()) else JSONObject()
        val previous = state.optJSONObject("activity")
        val items = syncSimkl(state) { path ->
            val url = "https://api.simkl.com/sync/$path".toHttpUrl().newBuilder()
                .addQueryParameter("client_id", account.client)
                .addQueryParameter("app-name", "lobbycard")
                .addQueryParameter("app-version", BuildConfig.VERSION_NAME).build()
            val builder = Request.Builder().url(url)
                .header("Authorization", "Bearer ${account.access}")
                .header("User-Agent", "Lobbycard/${BuildConfig.VERSION_NAME}")
            val raw = request(builder.build())
            if (raw.trim() == "null") JSONObject() else JSONObject(raw)
        }
        if (previous !== state.optJSONObject("activity")) {
            val out = cache.startWrite()
            try {
                out.write(state.toString().encodeToByteArray())
                cache.finishWrite(out)
            } catch (e: IOException) {
                cache.failWrite(out)
                throw e
            }
        }
        return simklIds(items, planned, since)
    }
}
