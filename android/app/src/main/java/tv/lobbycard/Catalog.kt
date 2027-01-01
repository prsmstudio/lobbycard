package tv.lobbycard

import android.content.Context
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.time.LocalDate
import java.util.Locale
import java.util.concurrent.TimeUnit

internal data class TitleId(val movie: Boolean, val id: Int, val action: String? = null,
                            val backdrop: String = "") {
    val path get() = "${if (movie) "movie" else "tv"}/$id"
    val artworkKey get() = path + backdrop

    companion object {
        fun fromArtworkKey(key: String, action: String? = null): TitleId {
            val parts = key.split('/', limit = 3)
            require(parts.size >= 2 && parts[0] in listOf("movie", "tv"))
            val art = parts.getOrNull(2)?.let { "/$it" }.orEmpty()
            require(art.isEmpty() || BACKDROP_PATH.matches(art))
            return TitleId(parts[0] == "movie", parts[1].toInt(), action, art)
        }
    }
}

private val BACKDROP_PATH = Regex("/[A-Za-z0-9_-]{1,100}\\.(jpg|png|webp)")

/** Prefer language-neutral HD stills, then resolution and TMDB's original order. */
internal fun backdropPaths(data: JSONObject, artworkOnly: Boolean = false): List<String> {
    val images = data.optJSONObject("images")?.optJSONArray("backdrops").objects()
        .filter { BACKDROP_PATH.matches(it.text("file_path")) && it.optInt("width") > it.optInt("height") }
    if (artworkOnly) {
        val neutral = images.filter { it.isNull("iso_639_1") }.sortedByDescending { it.optInt("width") }
            .map { it.text("file_path") }.distinct()
        return neutral.ifEmpty { listOf(data.text("backdrop_path")).filter { BACKDROP_PATH.matches(it) } }
    }
    val ordered = images
        .sortedWith(compareByDescending<JSONObject> { it.optInt("width") >= 1920 }
            .thenByDescending { it.text("iso_639_1").isBlank() }
            .thenByDescending { it.optInt("width") })
    return (ordered.map { it.text("file_path") } + data.text("backdrop_path"))
        .filter { BACKDROP_PATH.matches(it) }.distinct()
}

internal data class Badge(val icon: String, val label: String, val value: String, val logo: String = icon)

/** Only the standard icons use the 60% threshold. The two awards require metadata. */
internal fun rtLogo(critics: Int?, audience: Int?, certified: Boolean = false, verified: Boolean = false): String {
    val tomato = when {
        critics == null -> null
        certified -> "certified"
        critics >= 60 -> "fresh"
        else -> "rotten"
    }
    val popcorn = when {
        audience == null -> null
        verified -> "verified"
        audience >= 60 -> "hot"
        else -> "stale"
    }
    return when {
        tomato == null && popcorn == null -> "rt1"
        tomato == null -> "rt-$popcorn"
        popcorn == null -> "rt-$tomato"
        certified || verified -> "rt-$tomato-$popcorn"
        else -> "rt${1 + (if (tomato == "rotten") 2 else 0) + (if (popcorn == "stale") 1 else 0)}"
    }
}

internal data class Film(
    val title: String, val movie: Boolean, val backdrop: String, val logo: String?,
    val director: String, val year: String, val duration: String, val tagline: String,
    val overview: String, val certification: String, val genres: String,
    val badges: List<Badge>,
    val providerLogos: Map<String, ByteArray> = emptyMap(),
    val backdrops: List<String> = emptyList(),
)

internal fun JSONArray?.objects() = (0 until (this?.length() ?: 0)).mapNotNull { this?.optJSONObject(it) }
internal fun JSONObject.text(name: String) = if (isNull(name)) "" else optString(name).trim()

internal fun badgeList(movie: Boolean, score: Double, ratings: JSONArray?) =
    Look.DEFAULT.orderBadges(movie, allRatingBadges(score, ratings))

/** Every rating available for a title; the active Look chooses which and in what order. */
internal fun allRatingBadges(score: Double, ratings: JSONArray?, metadata: JSONObject? = null,
                             verifiedHot: Boolean = false) = buildList {
    val rows = ratings.objects().filter {
        val source = it.text("source")
        val value = it.optDouble("value")
        val valid = when (source) {
            "tomatoes", "tomatoesaudience", "popcorn" -> value in 0.0..100.0
            else -> value > 0
        }
        valid && (it.optInt("votes") > 0 || source == "rogerebert")
    }
    val values = rows.associate { it.text("source") to it.text("value") }
    values["imdb"]?.let { add(Badge("imdb", "IMDB", it)) }
    values["letterboxd"]?.let { add(Badge("letterboxd", "Letterboxd", it)) }
    val tmdb = if (score > 0) score else (values["tmdb"]?.toDoubleOrNull() ?: 0.0) / 10
    if (tmdb > 0) add(Badge("tmdb", "TMDB", String.format(Locale.US, "%.1f", tmdb)))
    val critics = values["tomatoes"]?.toDoubleOrNull()?.toInt()
    val audience = (values["popcorn"] ?: values["tomatoesaudience"])?.toDoubleOrNull()?.toInt()
    val certified = rows.any { it.text("source") == "tomatoes" && it.optInt("fresh") == 1 }
    if (critics != null || audience != null) {
        val icon = 1 + (if ((critics ?: 0) < 60) 2 else 0) + (if ((audience ?: 0) < 60) 1 else 0)
        val label = when {
            critics == null -> "RT Audience"
            audience == null -> "RT Critics"
            else -> "Rotten Tomatoes"
        }
        add(Badge("rt$icon", label, listOfNotNull(critics, audience).joinToString(" - ") { "$it%" },
            rtLogo(critics, audience, certified, verifiedHot)))
        if (critics != null) add(Badge("rt_critics", "RT Critics", "$critics%", rtLogo(critics, null, certified)))
        if (audience != null) add(Badge("rt_audience", "RT Audience", "$audience%", rtLogo(null, audience, verified = verifiedHot)))
    }
    for (key in listOf("trakt", "metacritic", "rogerebert", "myanimelist")) {
        values[key]?.let { add(Badge(key, Look.RATING_LABELS.getValue(key), it)) }
    }
    metadata?.optDouble("score")?.takeIf { it > 0 }?.let {
        add(Badge("score", Look.RATING_LABELS.getValue("score"), String.format(Locale.US, "%.1f", it / 10)))
    }
}

internal fun mediaIds(items: JSONArray?, today: LocalDate, forcedMovie: Boolean? = null,
                      allowUnreleased: Boolean = false, includeAnime: Boolean = false): List<TitleId> = items.objects().mapNotNull {
    val type = it.text("media_type")
    val movie = when {
        forcedMovie != null -> {
            if (type.isNotEmpty() && type != if (forcedMovie) "movie" else "tv") return@mapNotNull null
            forcedMovie
        }
        type == "movie" -> true
        type == "tv" -> false
        else -> return@mapNotNull null
    }
    val date = it.text(if (movie) "release_date" else "first_air_date")
    val id = it.optInt("id")
    val anime = it.text("original_language") == "ja" &&
        it.optJSONArray("genre_ids")?.let { genres -> (0 until genres.length()).any { n -> genres.optInt(n) == 16 } } == true
    if (id <= 0 || it.optBoolean("adult") || (anime && !includeAnime) || it.text("backdrop_path").isBlank() ||
        date.length != 10 || (!allowUnreleased && date > today.toString())) null
    else TitleId(movie, id)
}

internal fun trending(items: JSONArray?, today: LocalDate): List<TitleId> = mediaIds(items, today)

internal fun filmDetails(movie: Boolean, obj: JSONObject, ratings: JSONArray?,
                         metadata: JSONObject? = null, verifiedHot: Boolean = false,
                         look: Look = Look.DEFAULT, today: LocalDate = LocalDate.now(),
                         nowPlaying: () -> Boolean = { false }): Film {
    val logos = obj.optJSONObject("images")?.optJSONArray("logos").objects()
        .filter { it.text("file_path").endsWith(".png") }
    val logo = logos.maxWithOrNull(compareBy<JSONObject> {
        when (it.text("iso_639_1")) { "en" -> 2; "" -> 1; else -> 0 }
    }.thenBy { it.optDouble("vote_average", 0.0) })
    val director = if (movie) obj.optJSONObject("credits")?.optJSONArray("crew").objects()
        .firstOrNull { it.text("job") == "Director" } else obj.optJSONArray("created_by").objects().firstOrNull()
    val country = obj.optJSONObject(if (movie) "release_dates" else "content_ratings")
        ?.optJSONArray("results").objects().firstOrNull { it.text("iso_3166_1") == "US" }
    val cert = if (movie) country?.optJSONArray("release_dates").objects()
        .map { it.text("certification") }.firstOrNull { it.isNotBlank() } else country?.text("rating")
    val count = obj.optInt(if (movie) "runtime" else "number_of_seasons")
    val duration = when {
        count < 1 -> ""
        movie -> "$count min"
        count == 1 -> "1 Season"
        else -> "$count Seasons"
    }
    val allRatings = allRatingBadges(obj.optDouble("vote_average"), ratings, metadata, movie && verifiedHot)
    val badges = if (look.drawsInformation) {
        look.availability.badges(movie, obj, look.orderBadges(movie, allRatings).isNotEmpty(),
            today, nowPlaying).withRatings(allRatings)
    } else emptyList()
    return Film(obj.text(if (movie) "title" else "name"), movie, obj.text("backdrop_path"),
        logo?.text("file_path"), director?.text("name").orEmpty(),
        obj.text(if (movie) "release_date" else "first_air_date").take(4), duration,
        obj.text("tagline"), obj.text("overview"), cert.orEmpty(),
        obj.optJSONArray("genres").objects().joinToString(", ") { it.text("name") },
        badges)
}

internal fun filterMedia(items: List<TitleId>, media: MediaFilter): List<TitleId> =
    items.filter { if (it.movie) media.movies else media.series }

private val familyCertifications = setOf("G", "PG", "TV-Y", "TV-Y7", "TV-Y7-FV", "TV-G", "TV-PG")

internal fun isFamilyRated(certification: String?): Boolean =
    certification?.trim()?.uppercase(Locale.US) in familyCertifications

internal class Catalog(private var keys: Credentials, private val focusCalls: FocusCalls? = null) {
    companion object {
        private val client = OkHttpClient.Builder().followRedirects(false)
            .callTimeout(20, TimeUnit.SECONDS).build()
        private val idPattern = Regex("[A-Za-z0-9_-]{4,128}")
    }

    private val screenings = mutableMapOf<String, MutableSet<Int>>()
    private val providerLogos = mutableMapOf<String, ByteArray>()

    private fun inTheaters(country: String, id: Int): Boolean {
        val ids = screenings.getOrPut(country) {
            val found = mutableSetOf<Int>()
            for (page in 1..5) {
                val data = runCatching {
                    tmdb("movie/now_playing", page = page, query = mapOf("region" to country))
                }.getOrNull() ?: break
                data.optJSONArray("results").objects().mapTo(found) { it.optInt("id") }
                if (page >= data.optInt("total_pages", 1)) break
            }
            found
        }
        return id in ids
    }

    private class ProviderHttpError(val status: Int) : IOException(
        if (status in 401..403) "Check the provider credentials." else "Provider returned HTTP $status.")

    private fun read(request: Request, limit: Long): ByteArray =
        client.newCall(request).readResponse(focusCalls) { response ->
            if (response.code in 401..403) throw ProviderHttpError(response.code)
            if (!response.isSuccessful) throw ProviderHttpError(response.code)
            val source = response.body?.source() ?: throw IOException("Empty response.")
            if (source.request(limit + 1)) throw IOException("Response too large.")
            source.readByteArray()
        }

    private fun json(builder: Request.Builder) =
        JSONObject(read(builder.build(), 4L * 1024 * 1024).decodeToString())

    val jellyfin = Jellyfin { JSONObject(read(it, 8L * 1024 * 1024).decodeToString()) }
    private val plex = Plex()

    private fun tmdbRequest(path: String, append: String? = null, page: Int? = null,
                            query: Map<String, String> = emptyMap()): Request {
        val url = "https://api.themoviedb.org/3/".toHttpUrl().newBuilder()
            .addPathSegments(path).addQueryParameter("language", "en-US")
        if (page != null) url.addQueryParameter("page", page.toString())
        if (append != null) url.addQueryParameter("append_to_response", append)
            .addQueryParameter("include_image_language", "en,null")
        query.forEach { (name, value) -> url.addQueryParameter(name, value) }
        val req = Request.Builder()
        if (keys.tmdb.matches(Regex("[a-fA-F0-9]{32}"))) url.addQueryParameter("api_key", keys.tmdb)
        else req.header("Authorization", "Bearer ${keys.tmdb}")
        return req.url(url.build()).build()
    }

    private fun tmdb(path: String, append: String? = null, page: Int? = null,
                     query: Map<String, String> = emptyMap()): JSONObject =
        JSONObject(read(tmdbRequest(path, append, page, query), 4L * 1024 * 1024).decodeToString())

    private fun tmdbTitles(source: Source, media: MediaFilter, count: Int, look: Look,
                           discover: Discover? = null): List<TitleId> {
        val today = LocalDate.now()
        val pool = linkedSetOf<TitleId>()
        val kinds = buildList {
            if (media.movies) add(true)
            if (media.series) add(false)
        }
        for (movie in kinds) {
            val endpoint = when (source) {
                Source.TRENDING -> if (movie) "trending/movie/week" else "trending/tv/week"
                Source.TMDB_POPULAR -> if (movie) "movie/popular" else "tv/popular"
                Source.TMDB_TOP_RATED -> if (movie) "movie/top_rated" else "tv/top_rated"
                Source.TMDB_IN_CINEMAS -> if (movie) "movie/now_playing" else "tv/airing_today"
                Source.TMDB_UPCOMING -> if (movie) "movie/upcoming" else "discover/tv"
                Source.TMDB_DISCOVER -> if (movie) "discover/movie" else "discover/tv"
                else -> continue
            }
            val allowUnreleased = source == Source.TMDB_UPCOMING || discover != null
            val part = linkedSetOf<TitleId>()
            var page = 1
            do {
                val query = when {
                    discover != null -> discover.query()
                    !movie && source == Source.TMDB_UPCOMING -> mapOf("first_air_date.gte" to today.toString(),
                        "first_air_date.lte" to today.plusDays(90).toString(), "sort_by" to "popularity.desc")
                    movie && source in listOf(Source.TMDB_UPCOMING, Source.TMDB_IN_CINEMAS) ->
                        mapOf("region" to look.availability.country)
                    else -> emptyMap()
                }
                val result = tmdb(endpoint, page = page, query = query)
                if (result.optInt("page", page) != page) break
                part.addAll(mediaIds(result.optJSONArray("results"), today, movie, allowUnreleased,
                    includeAnime = "myanimelist" in look.ratings(movie)))
                page++
            } while (part.size < count + 5 && page <= result.optInt("total_pages", 1).coerceAtMost(10))
            pool.addAll(part)
        }
        return pool.toList()
    }

    private fun traktClient(c: Context): String {
        keys.trakt?.client?.trim()?.takeIf { it.matches(idPattern) }?.let { return it }
        BuildConfig.TRAKT_CLIENT_ID.takeIf { it.isNotEmpty() }?.let { return it }
        val prefs = Wallpapers.prefs(c)
        prefs.getString("publicTraktClient", null)?.trim()?.takeIf { it.matches(idPattern) }?.let { return it }
        val id = runCatching { Activation().publicClient(true) }.getOrNull()?.trim()
            ?.takeIf { it.matches(idPattern) }
            ?: throw SourceError("Trakt public lists need the activation service or a saved Trakt client ID.")
        prefs.edit().putString("publicTraktClient", id).apply()
        return id
    }

    private fun simklClient(c: Context): String {
        keys.simkl?.takeIf { it.issuer == Activation.simklIssuer }
            ?.client?.trim()?.takeIf { it.matches(idPattern) }?.let { return it }
        val prefs = Wallpapers.prefs(c)
        prefs.getString("publicSimklClient", null)?.trim()?.takeIf { it.matches(idPattern) }?.let { return it }
        val id = runCatching { Activation().publicClient(false) }.getOrNull()?.trim()
            ?.takeIf { it.matches(idPattern) }
        if (id != null) prefs.edit().putString("publicSimklClient", id).apply()
        return id
            ?: BuildConfig.SIMKL_CLIENT_ID.trim().takeIf { it.matches(idPattern) }
            ?: throw SourceError("Simkl public lists need the activation service or a saved Simkl Client ID.")
    }

    private fun traktPublicTitles(c: Context, source: Source, media: MediaFilter): List<TitleId> {
        val clientId = traktClient(c)
        val tracking = Tracking(Account(clientId, "")) { read(it, 16L * 1024 * 1024).decodeToString() }
        val pool = mutableListOf<TitleId>()
        fun add(endpoint: List<String>, movie: Boolean, topRated: Boolean = false) {
            pool.addAll(tracking.traktPublic(endpoint, movie, topRated))
        }
        when (source) {
            Source.TRAKT_TRENDING -> {
                if (media.movies) add(listOf("movies", "trending"), true)
                if (media.series) add(listOf("shows", "trending"), false)
            }
            Source.TRAKT_POPULAR -> {
                if (media.movies) add(listOf("movies", "popular"), true)
                if (media.series) add(listOf("shows", "popular"), false)
            }
            Source.TRAKT_IN_CINEMAS -> {
                if (media.movies) add(listOf("movies", "boxoffice"), true)
            }
            Source.TRAKT_TOP_RATED -> {
                if (media.movies) add(listOf("movies", "popular"), true, topRated = true)
                if (media.series) add(listOf("shows", "popular"), false, topRated = true)
            }
            Source.TRAKT_UPCOMING -> {
                if (media.movies) add(listOf("movies", "anticipated"), true)
                if (media.series) add(listOf("shows", "anticipated"), false)
            }
            else -> Unit
        }
        return pool.distinct()
    }

    private fun saveRenewed(c: Context, source: Source, active: Account) {
        val updated = Vault.load(c).replace(source, active)!!
        Vault.save(c, updated)
        keys = keys.replace(source, active)!!
    }

    private fun activeAccount(c: Context, source: Source, account: Account): Account {
        val active = when {
            account.refresh.isEmpty() -> account
            account.issuer == "wetrakr" -> WeTrakrApi().renew(account)
            else -> Activation().renew(account)
        }
        if (active !== account) saveRenewed(c, source, active)
        return active
    }

    private fun traktAccountTitles(c: Context, source: Source, media: MediaFilter): List<TitleId> {
        val account = keys.trakt ?: throw SourceError("Set up Trakt access first.")
        val active = activeAccount(c, source, account)
        val tracking = Tracking(active) { read(it, 16L * 1024 * 1024).decodeToString() }
        val found = when (source) {
            Source.TRAKT_HISTORY -> tracking.trakt(true)
            Source.TRAKT_LIST -> tracking.trakt(false)
            Source.TRAKT_FAVORITES -> buildList {
                if (media.movies) addAll(tracking.traktFavorites(true))
                if (media.series) addAll(tracking.traktFavorites(false))
            }
            else -> emptyList()
        }
        return if (source == Source.TRAKT_FAVORITES) found.distinct() else filterMedia(found, media)
    }

    private fun simklAccountTitles(c: Context, source: Source, media: MediaFilter): List<TitleId> {
        val account = keys.simkl ?: throw SourceError("Set up Simkl access first.")
        if (account.issuer != Activation.simklIssuer || account.refresh.isEmpty())
            throw SourceError("Please reconnect Simkl with AUTH V2.")
        val active = activeAccount(c, source, account)
        fun fetch(credentials: Account): List<TitleId> {
            val tracking = Tracking(credentials) { read(it, 16L * 1024 * 1024).decodeToString() }
            return filterMedia(tracking.simkl(c, source == Source.SIMKL_PLANNED), media)
        }
        return try {
            fetch(active)
        } catch (error: ProviderHttpError) {
            if (error.status != 401) throw error
            val renewed = Activation().renew(active, force = true)
            saveRenewed(c, source, renewed)
            try {
                fetch(renewed)
            } catch (retry: ProviderHttpError) {
                if (retry.status == 401) throw SourceError("Please reconnect Simkl.")
                throw retry
            }
        }
    }

    private fun simklTrendingTitles(c: Context, source: Source, media: MediaFilter): List<TitleId> {
        val period = when (source) {
            Source.SIMKL_TRENDING_TODAY -> "today"
            Source.SIMKL_TRENDING_WEEK -> "week"
            Source.SIMKL_TRENDING_MONTH -> "month"
            else -> return emptyList()
        }
        val clientId = simklClient(c)
        val pool = mutableListOf<TitleId>()
        for (movie in listOf(true, false)) {
            if (movie && !media.movies || !movie && !media.series) continue
            val kind = if (movie) "movies" else "tv"
            val url = "https://data.simkl.in/discover/trending/$kind/${period}_100.json".toHttpUrl()
                .newBuilder()
                .addQueryParameter("client_id", clientId)
                .addQueryParameter("app-name", "lobbycard")
                .addQueryParameter("app-version", BuildConfig.VERSION_NAME).build()
            val request = Request.Builder().url(url)
                .header("User-Agent", "Lobbycard/${BuildConfig.VERSION_NAME}").build()
            val items = JSONArray(read(request, 4L * 1024 * 1024).decodeToString())
            pool.addAll(simklTrendingIds(items, movie))
        }
        return pool.distinct()
    }

    private fun wetrakrTitles(c: Context, source: Source, media: MediaFilter): List<TitleId> {
        val account = keys.wetrakr ?: throw SourceError("Set up WeTrakr access first.")
        val active = activeAccount(c, source, account)
        val api = WeTrakrApi()
        val status = when (source) {
            Source.WETRAKR_WATCHING -> "watching"
            Source.WETRAKR_WAITING -> "waiting"
            Source.WETRAKR_PLANNING -> "planning"
            Source.WETRAKR_WATCHED -> "watched"
            else -> null
        }
        return if (status != null) filterMedia(api.tracking(active, status, media), media)
            else api.discover(active, source == Source.WETRAKR_TRENDING, media)
    }

    private fun plexTitles(source: Source, media: MediaFilter): List<TitleId> {
        val account = keys.plex ?: throw SourceError("Connect Plex first.")
        return plex.titles(account, media, source == Source.PLEX_RECENT)
    }

    private fun mediaServerTitles(provider: String, media: MediaFilter): List<TitleId> {
        val account = keys.account(provider) ?: throw SourceError("Set up $provider access first.")
        return filterMedia(jellyfin.library(account), media)
    }

    private fun listAccount(c: Context, source: Source): Account {
        val account = keys.account(source) ?: throw SourceError("Connect ${source.provider} first.")
        if (source == Source.SIMKL_CUSTOM && (account.issuer != Activation.simklIssuer || account.refresh.isEmpty()))
            throw SourceError("Please reconnect Simkl with AUTH V2.")
        return when (source) {
            Source.TRAKT_CUSTOM, Source.SIMKL_CUSTOM, Source.WETRAKR_CUSTOM ->
                activeAccount(c, source, account)
            else -> account
        }
    }

    private fun lists(account: Account) = ProviderLists(account) { read(it, 16L * 1024 * 1024).decodeToString() }

    fun accountLists(c: Context, source: Source, section: ListSection): List<LibraryList> {
        val account = listAccount(c, source)
        return when (source) {
            Source.TRAKT_CUSTOM -> lists(account).traktLists(section == ListSection.LIKED)
            Source.SIMKL_CUSTOM -> lists(account).simklLists()
            Source.WETRAKR_CUSTOM -> WeTrakrApi().lists(account, section)
            Source.JELLYFIN_LIST, Source.EMBY_LIST ->
                jellyfin.lists(account, section == ListSection.PLAYLISTS)
            Source.PLEX_LIST -> plex.lists(account, section == ListSection.PLAYLISTS)
            else -> emptyList()
        }
    }

    private fun listTitles(c: Context, source: Source, key: String, media: MediaFilter,
                           count: Int, look: Look): List<TitleId> {
        val account = if (source == Source.TRAKT_CUSTOM && !key.startsWith("me/") && keys.trakt == null)
            Account(traktClient(c), "") else listAccount(c, source)
        val items = when (source) {
            Source.TMDB_LIST -> tmdbListItems(key, media, count) { path, page -> tmdb(path, page = page) }
            Source.TMDB_DISCOVER -> {
                val filters = Discover.read(key)
                tmdbTitles(source, filters.media, count, look, filters)
            }
            Source.TRAKT_CUSTOM -> lists(account).traktItems(key)
            Source.SIMKL_CUSTOM -> lists(account).simklItems(key)
            Source.WETRAKR_CUSTOM -> WeTrakrApi().listItems(account, key)
            Source.JELLYFIN_LIST, Source.EMBY_LIST -> jellyfin.library(account, key)
            Source.PLEX_LIST -> plex.listItems(account, key)
            else -> throw SourceError("Choose a list.")
        }
        return filterMedia(items, media)
    }

    fun titles(c: android.content.Context, source: Source, count: Int = 1,
               media: MediaFilter = MediaFilter.BOTH, look: Look = Look.DEFAULT,
               list: LibraryList? = null): List<TitleId> {
        val found = when (source) {
            Source.TMDB_LIST, Source.TMDB_DISCOVER, Source.TRAKT_CUSTOM, Source.SIMKL_CUSTOM,
            Source.WETRAKR_CUSTOM, Source.JELLYFIN_LIST, Source.EMBY_LIST, Source.PLEX_LIST ->
                listTitles(c, source, list?.key ?: throw SourceError("Select a ${source.provider} list first."),
                    media, count, look)
            Source.TRENDING, Source.TMDB_POPULAR, Source.TMDB_TOP_RATED,
            Source.TMDB_IN_CINEMAS, Source.TMDB_UPCOMING -> tmdbTitles(source, media, count, look)
            Source.TRAKT_TRENDING, Source.TRAKT_POPULAR, Source.TRAKT_IN_CINEMAS,
            Source.TRAKT_TOP_RATED, Source.TRAKT_UPCOMING -> traktPublicTitles(c, source, media)
            Source.TRAKT_HISTORY, Source.TRAKT_LIST, Source.TRAKT_FAVORITES ->
                traktAccountTitles(c, source, media)
            Source.SIMKL_TRENDING_TODAY, Source.SIMKL_TRENDING_WEEK, Source.SIMKL_TRENDING_MONTH ->
                simklTrendingTitles(c, source, media)
            Source.SIMKL_PLANNED, Source.SIMKL_HISTORY -> simklAccountTitles(c, source, media)
            Source.WETRAKR_TRENDING, Source.WETRAKR_POPULAR, Source.WETRAKR_WATCHING,
            Source.WETRAKR_WAITING, Source.WETRAKR_PLANNING, Source.WETRAKR_WATCHED ->
                wetrakrTitles(c, source, media)
            Source.JELLYFIN -> mediaServerTitles("Jellyfin", media)
            Source.EMBY -> mediaServerTitles("Emby", media)
            Source.PLEX_LIBRARY, Source.PLEX_RECENT -> plexTitles(source, media)
        }
        return found.distinctBy { it.path to it.action }.shuffled()
    }

    // MDBList's popcorn response has no award flag. Load Kometa's public award list
    // only once per catalog, and only for movies that could still hold the award.
    private val verifiedHot: Set<Int> by lazy {
        runCatching {
            val ids = mutableSetOf<Int>()
            var cursor = ""
            do {
                val url = "https://api.mdblist.com/lists/k0meta/verifiedhotmovies/items".toHttpUrl().newBuilder()
                    .addQueryParameter("apikey", keys.ratings).addQueryParameter("extended", "ids_only")
                    .addQueryParameter("limit", "1000")
                if (cursor.isNotEmpty()) url.addQueryParameter("cursor", cursor)
                val page = json(Request.Builder().url(url.build()))
                page.getJSONArray("movies").objects().map { it.optInt("tmdb") }.filterTo(ids) { it > 0 }
                val next = page.optJSONObject("pagination")?.text("next_cursor").orEmpty()
                if (next == cursor) break
                cursor = next
            } while (cursor.isNotEmpty())
            ids
        }.getOrElse {
            android.util.Log.w("Lobbycard", "Verified Hot list unavailable; using regular audience icons.")
            emptySet()
        }
    }

    fun backdrops(id: TitleId, artworkOnly: Boolean = false) = backdropPaths(tmdb(id.path, "images"), artworkOnly)

    /** TMDB metadata used by v2 Library filters. Callers cache results for the batch. */
    fun facts(id: TitleId): TitleFacts {
        val appended = if (id.movie) "release_dates,keywords" else "content_ratings,keywords"
        return tmdbTitleFacts(id.movie, tmdb(id.path, appended))
    }

    fun focusedTitle(title: FocusedTitle, excluded: Set<String>): TitleId? =
        title.resolve(tmdb("search/multi", query = mapOf("query" to title.name, "include_adult" to "false")), excluded)

    fun details(id: TitleId, look: Look = Look.DEFAULT, includeBackdrops: Boolean = false): Film {
        if (!look.drawsInformation) {
            // Keep certification for family filtering; skip credits, logos, offers and MDBList.
            val fields = if (id.movie) "release_dates" else "content_ratings"
            val obj = tmdb(id.path, if (includeBackdrops || look.artworkOnly) "$fields,images" else fields)
            val film = filmDetails(id.movie, obj, null, look = look)
            val backdrops = if (includeBackdrops || look.artworkOnly) backdropPaths(obj, look.artworkOnly) else emptyList()
            return film.copy(backdrop = if (look.artworkOnly) backdrops.firstOrNull().orEmpty() else film.backdrop,
                backdrops = if (includeBackdrops) backdrops else emptyList())
        }
        val fields = if (id.movie) "images,credits,release_dates" else "images,external_ids,content_ratings"
        val obj = tmdb(id.path, if (look.availability.providers) "$fields,watch/providers" else fields)
        val imdb = if (id.movie) obj.text("imdb_id") else obj.optJSONObject("external_ids")?.text("imdb_id")
        val ratings = if (keys.ratings.isEmpty() || imdb.isNullOrBlank()) null else runCatching {
            val url = "https://api.mdblist.com/imdb/".toHttpUrl().newBuilder()
                .addPathSegment(if (id.movie) "movie" else "show").addPathSegment(imdb)
                .addQueryParameter("apikey", keys.ratings).build()
            json(Request.Builder().url(url))
        }.getOrNull()
        val rows = ratings?.optJSONArray("ratings")
        val verified = id.movie && rows.objects().any {
            it.text("source") == "popcorn" && it.optInt("value") >= 80
        } && id.id in verifiedHot
        val film = filmDetails(id.movie, obj, rows, ratings, verified, look) {
            inTheaters(look.availability.country, id.id)
        }
        val logos = mutableMapOf<String, ByteArray>()
        for (badge in film.badges.filter { it.icon == "provider" }) {
            val path = badge.logo
            if (!path.matches(Regex("/[A-Za-z0-9_-]+\\.(jpg|png|webp)"))) continue
            runCatching {
                providerLogos.getOrPut(path) {
                    read(Request.Builder().url("https://image.tmdb.org/t/p/w92$path").build(), 128 * 1024)
                }
            }.getOrNull()?.let { logos[path] = it }
        }
        return film.copy(providerLogos = logos, backdrops = if (includeBackdrops) backdropPaths(obj) else emptyList())
    }

    fun artwork(path: String): ByteArray {
        if (!path.matches(Regex("/[A-Za-z0-9_-]+\\.(jpg|png|webp)"))) throw IOException("Invalid artwork path.")
        return read(Request.Builder().url("https://image.tmdb.org/t/p/original$path").build(), 20L * 1024 * 1024)
    }
}
