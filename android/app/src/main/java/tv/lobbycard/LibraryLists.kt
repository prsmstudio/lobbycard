package tv.lobbycard

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.util.Locale

/** Only provider-relative identifiers are stored. Never send requests to a pasted URL. */
internal data class LibraryList(val key: String, val title: String, val media: MediaFilter = MediaFilter.BOTH) {
    fun json() = JSONObject().put("key", key).put("title", title).put("media", media.name)

    companion object {
        fun read(raw: String?): LibraryList? = runCatching {
            val item = JSONObject(raw ?: return null)
            LibraryList(item.getString("key"), item.getString("title"), MediaFilter.valueOf(item.getString("media")))
        }.getOrNull()

        fun saved(prefs: SharedPreferences, source: Source): List<LibraryList> {
            val data = prefs.getString("lists_${source.name}", null)
            return runCatching { JSONArray(data ?: "[]").objects() }
                .getOrDefault(emptyList()).mapNotNull { read(it.toString()) }
        }

        fun applied(prefs: SharedPreferences, source: Source): LibraryList? =
            read(prefs.getString("sourceDetail", null))

        @Synchronized
        fun update(prefs: SharedPreferences, source: Source, item: LibraryList?, replace: String? = null) {
            val lists = listOfNotNull(item) + saved(prefs, source).filterNot { it.key == replace }
            val json = JSONArray()
            lists.distinctBy { it.key }.forEach { json.put(it.json()) }
            prefs.edit().putString("lists_${source.name}", json.toString()).apply()
        }
    }
}

internal val Source.listSections get() = when (this) {
    Source.JELLYFIN_LIST, Source.EMBY_LIST, Source.PLEX_LIST ->
        listOf(ListSection.COLLECTIONS, ListSection.PLAYLISTS)
    Source.TRAKT_CUSTOM -> listOf(ListSection.PERSONAL, ListSection.LIKED)
    Source.WETRAKR_CUSTOM -> listOf(ListSection.PERSONAL, ListSection.LIKED, ListSection.FOLLOWED)
    Source.SIMKL_CUSTOM -> listOf(ListSection.PERSONAL)
    else -> emptyList()
}

internal fun Source.sections(connected: Boolean) =
    if (connected) listSections else emptyList()

internal fun Source.browseLists(c: Context, section: ListSection): List<LibraryList> =
    Catalog(Vault.load(c)).accountLists(c, this, section)

internal val Source.listExample get() = when (this) {
    Source.TRAKT_CUSTOM -> "trakt.tv/users/user/lists/list-name"
    Source.TMDB_LIST -> "themoviedb.org/list/… or ID"
    Source.SIMKL_CUSTOM, Source.WETRAKR_CUSTOM -> "Numeric list ID"
    else -> ""
}

internal fun Source.resolveLink(c: Context, link: String, name: String, media: MediaFilter): LibraryList =
    publicList(link, name, media) ?: throw SourceError("Check the $provider list link or ID.")

internal fun Source.publicList(link: String, name: String, media: MediaFilter): LibraryList? {
    if (listExample.isEmpty()) return null
    val key = listKey(provider, link) ?: return null
    val fallback = if ('/' in key) key.substringAfterLast('/').replace('-', ' ') else "List $key"
    return LibraryList(key, name.trim().take(100).ifEmpty { fallback }, media)
}

private const val number = "[1-9][0-9]{0,17}"
private const val slug = "[A-Za-z0-9_-][A-Za-z0-9_.-]{0,149}"
internal fun listKey(provider: String, input: String): String? {
    val text = input.trim().substringBefore('?').substringBefore('#').trimEnd('/')
    val path = text.replace(Regex("^(?:https?://)?(?:www\\.)?", RegexOption.IGNORE_CASE), "")
    fun match(pattern: String) = Regex(pattern, RegexOption.IGNORE_CASE).matchEntire(path)?.groupValues
    return when (provider) {
        "TMDB" -> match("(?:(?:themoviedb|tmdb)\\.org/list/)?($number)(?:-$slug)?")?.get(1)
        "Trakt" -> match("trakt\\.tv/users/($slug)/lists/($slug)")?.let { "${it[1]}/${it[2]}" }
        "Simkl" -> match("(?:simkl\\.com/(?:$number/)?lists?/)?($number)(?:[-/]$slug)?")?.get(1)
        "WeTrakr" -> match("(?:wetrakr\\.com/lists?/)?($number)(?:[-/]$slug)?")?.get(1)
        else -> null
    }
}

internal fun tmdbListItems(key: String, media: MediaFilter, count: Int,
                          fetch: (String, Int) -> JSONObject): List<TitleId> {
    require(listKey("TMDB", key) == key)
    val found = linkedSetOf<TitleId>()
    var seen = 0
    for (page in 1..500) {
        val data = fetch("list/$key", page)
        val rows = data.getJSONArray("items").objects()
        if (rows.isEmpty() || data.optInt("page", page) != page) break
        for (item in rows) {
            val movie = when (item.text("media_type")) {
                "movie" -> true
                "tv" -> false
                "" -> item.has("title") && !item.has("first_air_date")
                else -> continue
            }
            val id = item.optInt("id")
            if (id > 0 && !item.optBoolean("adult") && (if (movie) media.movies else media.series))
                found += TitleId(movie, id)
        }
        seen += rows.size
        if (seen >= data.optInt("item_count", Int.MAX_VALUE) || found.size >= count + 5 ||
            page >= data.optInt("total_pages", if (data.has("item_count")) 500 else 1)) break
    }
    return found.toList()
}

/** One movie or TV Discover query, with the API field names chosen locally. */
internal data class Discover(
    val movie: Boolean, val genre: String, val sort: String, val language: String,
    val country: String, val from: String, val until: String, val score: String,
    val votes: String, val certification: String, val region: String
) {
    companion object {
        val sorts = listOf("Popularity", "Newest", "Oldest", "Rating", "Vote count")
        private val common = linkedMapOf("Any" to 0, "Animation" to 16, "Comedy" to 35,
            "Crime" to 80, "Documentary" to 99, "Drama" to 18, "Family" to 10751,
            "Mystery" to 9648, "Western" to 37)
        fun genres(movie: Boolean) = common + if (movie) mapOf("Action" to 28, "Adventure" to 12,
            "Fantasy" to 14, "History" to 36, "Horror" to 27, "Music" to 10402, "Romance" to 10749,
            "Science fiction" to 878, "TV movie" to 10770, "Thriller" to 53, "War" to 10752)
        else mapOf("Action & Adventure" to 10759, "Kids" to 10762, "News" to 10763, "Reality" to 10764,
            "Sci-Fi & Fantasy" to 10765, "Soap" to 10766, "Talk" to 10767, "War & Politics" to 10768)

        fun read(key: String): Discover {
            val a = JSONArray(key)
            return Discover(a.getBoolean(0), a.getString(1), a.getString(2), a.getString(3),
                a.getString(4), a.getString(5), a.getString(6), a.getString(7), a.getString(8),
                a.getString(9), a.getString(10))
        }
    }

    val media get() = if (movie) MediaFilter.MOVIES else MediaFilter.SERIES
    fun asList(name: String): LibraryList {
        query() // Validate before saving from either keyboard.
        val title = name.trim().take(100).ifEmpty { "${genre.takeUnless { it == "Any" } ?: media.label} · $sort" }
        return LibraryList(key, title, media)
    }
    val key get() = JSONArray(listOf(movie, genre, sort, language, country, from, until, score, votes,
        certification, region)).toString()

    fun query(): Map<String, String> = buildMap {
        val date = if (movie) "primary_release_date" else "first_air_date"
        put("sort_by", when (sort) {
            "Newest" -> "$date.desc"
            "Oldest" -> "$date.asc"
            "Rating" -> "vote_average.desc"
            "Vote count" -> "vote_count.desc"
            else -> "popularity.desc"
        })
        put("include_adult", "false")
        val genreId = genres(movie)[genre] ?: throw SourceError("Choose a genre.")
        if (genreId > 0) put("with_genres", genreId.toString())
        if (language.isNotEmpty()) {
            if (language.lowercase() !in Locale.getISOLanguages()) throw SourceError("Use a language code, e.g. en.")
            put("with_original_language", language.lowercase())
        }
        if (country.isNotEmpty()) {
            if (country.uppercase() !in Locale.getISOCountries()) throw SourceError("Use a country code, e.g. GB.")
            put("with_origin_country", country.uppercase())
        }
        fun dateValue(text: String, end: Boolean): String {
            val value = if (text.length == 4) text + if (end) "-12-31" else "-01-01" else text
            return runCatching { LocalDate.parse(value).toString() }
                .getOrElse { throw SourceError("Use YYYY or YYYY-MM-DD for dates.") }
        }
        if (from.isNotEmpty()) put("$date.gte", dateValue(from, false))
        if (until.isNotEmpty()) put("$date.lte", dateValue(until, true))
        if (from.isNotEmpty() && until.isNotEmpty() && getValue("$date.gte") > getValue("$date.lte"))
            throw SourceError("The start date must be before the end date.")
        if (score.isNotEmpty()) {
            if (score.toDoubleOrNull()?.let { it in 0.0..10.0 } != true) throw SourceError("Use a rating from 0 to 10.")
            put("vote_average.gte", score)
        }
        if (votes.isNotEmpty()) {
            if ((votes.toIntOrNull() ?: -1) < 0) throw SourceError("Enter a valid minimum vote count.")
            put("vote_count.gte", votes)
        }
        if (movie && certification.isNotEmpty()) {
            if (region.uppercase() !in Locale.getISOCountries()) throw SourceError("Choose a certification country.")
            put("region", region.uppercase())
            put("certification_country", region.uppercase())
            put("certification", certification.uppercase())
        }
    }
}
