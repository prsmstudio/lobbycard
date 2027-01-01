package tv.lobbycard

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToInt

internal enum class BoxFinish(val title: String) {
    FROSTED("Frosted glass"), GLASS("Glass"), CLEAR("Clear glass"),
    LIQUID("Liquid glass"), OUTLINE("Clear + stroke")
}

internal enum class LookPage(val title: String) {
    BACKDROP("Backdrop"), ADJUSTMENTS("Adjustments"), BOXES("Rating boxes"), SIZES("Size & labels"),
    MOVIES("Movie ratings"), TV("TV ratings"),
    FALLBACK("Rating fallback"), RELEASE("Availability"), STREAMING("Where to watch");

    fun reset(look: Look): Look {
        val defaults = Look.DEFAULT
        val availability = defaults.availability
        return when (this) {
            BACKDROP -> look.copy(artworkOnly = defaults.artworkOnly, showInformation = defaults.showInformation,
                gradientEnabled = defaults.gradientEnabled)
            ADJUSTMENTS -> look.copy(backdropScale = defaults.backdropScale, grain = defaults.grain,
                gradient = defaults.gradient)
            BOXES -> look.copy(boxStyle = defaults.boxStyle)
            SIZES -> look.copy(ratingSize = defaults.ratingSize, ratingLabels = defaults.ratingLabels,
                ratingLabelSize = defaults.ratingLabelSize)
            MOVIES -> look.copy(movieRatings = defaults.movieRatings, splitMovieRt = defaults.splitMovieRt)
            TV -> look.copy(tvRatings = defaults.tvRatings, splitTvRt = defaults.splitTvRt)
            FALLBACK -> look.copy(ratingFallback = defaults.ratingFallback, movieMinimum = defaults.movieMinimum,
                tvMinimum = defaults.tvMinimum, backups = defaults.backups)
            RELEASE -> look.copy(availability = look.availability.copy(mode = availability.mode,
                region = availability.region, dates = availability.dates, countdown = availability.countdown,
                cinemas = availability.cinemas))
            STREAMING -> look.copy(availability = look.availability.copy(streaming = availability.streaming,
                purchases = availability.purchases, servicesFirst = availability.servicesFirst,
                divider = availability.divider, limit = availability.limit))
        }
    }
}

internal data class BoxStyle(
    val finish: BoxFinish = BoxFinish.FROSTED,
    val radius: Int = 25,
    val strength: Int = 50,
    val dark: Boolean = false,
) {
    fun normalized() = copy(radius = radius.coerceIn(0, 100), strength = strength.coerceIn(0, 100))
    fun toJson() = JSONObject().put("finish", finish.name).put("radius", radius)
        .put("strength", strength).put("tint", if (dark) "DARK" else "BRIGHT")

    companion object {
        fun parse(obj: JSONObject?) = if (obj == null) BoxStyle() else BoxStyle(
            finish = BoxFinish.entries.find { it.name == obj.optString("finish") } ?: BoxFinish.FROSTED,
            radius = obj.optInt("radius", 25), strength = obj.optInt("strength", 50),
            dark = obj.optString("tint") == "DARK",
        ).normalized()
    }
}

/** Custom wallpaper look. Defaults reproduce the original Lobbycard design. */
internal data class Look(
    val backdropScale: Float = DEFAULT_BACKDROP_SCALE,
    val grain: Int = DEFAULT_GRAIN,
    val gradient: Int = DEFAULT_GRADIENT,
    val ratingSize: Int = 100,
    val ratingLabels: Boolean = true,
    val ratingLabelSize: Int = 100,
    val availability: Availability = Availability(),
    val movieRatings: List<String> = DEFAULT_MOVIE_RATINGS,
    val tvRatings: List<String> = DEFAULT_TV_RATINGS,
    val splitMovieRt: Boolean = false,
    val splitTvRt: Boolean = false,
    val ratingFallback: Boolean = false,
    val movieMinimum: Int = 3,
    val tvMinimum: Int = 3,
    val backups: List<String> = DEFAULT_BACKUPS,
    val boxStyle: BoxStyle = BoxStyle(),
    val artworkOnly: Boolean = false,
    val showInformation: Boolean = true,
    val gradientEnabled: Boolean = true,
) {
    // The preset overrides the two switches without replacing the saved custom look.
    val drawsInformation get() = !artworkOnly && showInformation
    val drawsGradient get() = !artworkOnly && gradientEnabled

    fun backdropLabel(theme: Theme) = when {
        drawsGradient -> theme.name
        drawsInformation -> "Full image"
        else -> "Artwork only"
    }

    fun ratings(movie: Boolean): List<String> = if (movie) movieRatings else tvRatings

    fun withRatings(movie: Boolean, keys: List<String>): Look =
        normalize(if (movie) copy(movieRatings = keys) else copy(tvRatings = keys))

    fun splitRt(movie: Boolean) = if (movie) splitMovieRt else splitTvRt

    fun setSplitRt(movie: Boolean, split: Boolean): Look {
        if (split == splitRt(movie)) return this
        val order = ratings(movie).flatMap { key ->
            when (key) {
                "rt" -> RT_PARTS
                in RT_PARTS -> listOf("rt")
                else -> listOf(key)
            }
        }.distinct()
        return if (movie) copy(movieRatings = order, splitMovieRt = split)
            else copy(tvRatings = order, splitTvRt = split)
    }

    /** Active providers are in wallpaper order. Hidden providers follow in catalog order. */
    fun rows(movie: Boolean): List<String> {
        val active = ratings(movie)
        val hidden = if (splitRt(movie)) listOf("rt") else RT_PARTS
        return active + (RATING_KEYS - active.toSet() - hidden.toSet())
    }

    fun move(movie: Boolean, key: String, delta: Int): Look {
        val order = ratings(movie)
        val index = order.indexOf(key)
        if (index < 0 || index + delta !in order.indices) return this
        return rank(movie, key, index + delta + 1)
    }

    fun orderBadges(movie: Boolean, badges: List<Badge>): List<Badge> {
        val (rating, other) = badges.partition { ratingKey(it.icon) != null }
        val byKey = rating.associateBy { ratingKey(it.icon) }
        val ordered = ratings(movie).mapNotNull { byKey[it] }.toMutableList()
        if (ratingFallback) {
            val minimum = if (movie) movieMinimum else tvMinimum
            for (key in backups) {
                val choices = if (key == "rt" && splitRt(movie)) RT_PARTS else listOf(key)
                for (choice in choices) {
                    if (ordered.size >= minimum) return ordered + other
                    if (choice !in ratings(movie)) byKey[choice]?.let(ordered::add)
                }
            }
        } else if (ordered.isEmpty() && movie && movieRatings == DEFAULT_MOVIE_RATINGS) {
            // Preserve the existing TMDB-only Standalone experience without MDBList.
            rating.firstOrNull { it.icon == "tmdb" }?.let(ordered::add)
        }
        return ordered + other
    }

    fun toJson(): JSONObject = JSONObject()
        .put("backdropScale", (backdropScale * 100).roundToInt() / 100.0)
        .put("grain", grain)
        .put("gradient", gradient)
        .apply {
            if (artworkOnly) put("artworkOnly", true)
            if (!showInformation) put("showInformation", false)
            if (!gradientEnabled) put("gradientEnabled", false)
        }
        .put("ratingSize", ratingSize)
        .put("ratingLabels", ratingLabels)
        .put("ratingLabelSize", ratingLabelSize)
        .apply { if (boxStyle != BoxStyle()) put("boxStyle", boxStyle.toJson()) }
        .put("availability", availability.toJson())
        .put("ratings", JSONObject()
            .put("movie", JSONArray(movieRatings))
            .put("fallback", ratingFallback)
            .put("movieMinimum", movieMinimum)
            .put("tvMinimum", tvMinimum)
            .put("backups", JSONArray(backups))
            .put("tv", JSONArray(tvRatings)).apply {
                if (splitMovieRt) put("splitMovieRt", true)
                if (splitTvRt) put("splitTvRt", true)
            })

    fun signature(): String = if (this == DEFAULT) "" else toJson().toString()

    /** Rank zero hides the provider. Other providers keep their relative order. */
    fun rank(movie: Boolean, key: String, position: Int): Look {
        val order = (ratings(movie) - key).toMutableList()
        if (position > 0) order.add(minOf(position - 1, order.size), key)
        return withRatings(movie, order)
    }

    fun artworkLight(light: Float): Float =
        (1f - (1f - light) * (gradient / 100f)).coerceIn(0f, 1f)

    companion object {
        const val PREFS_KEY = "look"
        private const val THEME_KEY = "lookTheme"
        const val DEFAULT_BACKDROP_SCALE = 0.90f
        const val DEFAULT_GRAIN = 14
        const val DEFAULT_GRADIENT = 100
        const val MIN_BACKDROP_SCALE = 0.66f
        const val MAX_BACKDROP_SCALE = 1.00f
        const val MIN_GRAIN = 0
        const val MAX_GRAIN = 25
        val RATING_SIZES = 70..130
        const val MIN_GRADIENT = 0
        const val MAX_GRADIENT = 200
        val DEFAULT_MOVIE_RATINGS = listOf("imdb", "letterboxd", "rt")
        val DEFAULT_TV_RATINGS = listOf("imdb", "tmdb", "rt", "trakt")
        private val RT_PARTS = listOf("rt_critics", "rt_audience")
        val RATING_LABELS = linkedMapOf(
            "imdb" to "IMDb",
            "letterboxd" to "Letterboxd",
            "tmdb" to "TMDB",
            "rt" to "Rotten Tomatoes",
            "rt_critics" to "RT Critics",
            "rt_audience" to "RT Audience",
            "trakt" to "Trakt",
            "metacritic" to "Metacritic",
            "rogerebert" to "Roger Ebert",
            "myanimelist" to "MyAnimeList",
            "score" to "MDBList",
        )
        val RATING_KEYS = RATING_LABELS.keys.toList()
        val BACKUP_KEYS = RATING_KEYS - RT_PARTS.toSet()
        val DEFAULT_BACKUPS = listOf("letterboxd", "imdb", "tmdb", "rt", "trakt", "metacritic", "score", "rogerebert")
        val DEFAULT = Look()

        fun normalize(look: Look): Look {
            fun split(movie: Boolean) = look.splitRt(movie) || look.ratings(movie).any { it in RT_PARTS }
            fun order(movie: Boolean) = look.ratings(movie).filter {
                it in RATING_KEYS && !(it == "rt" && split(movie))
            }.distinct()
            return look.copy(
                backdropScale = look.backdropScale.let {
                    if (it.isFinite()) it.coerceIn(MIN_BACKDROP_SCALE, MAX_BACKDROP_SCALE)
                    else DEFAULT_BACKDROP_SCALE
                },
                grain = look.grain.coerceIn(MIN_GRAIN, MAX_GRAIN),
                gradient = look.gradient.coerceIn(MIN_GRADIENT, MAX_GRADIENT),
                ratingSize = look.ratingSize.coerceIn(RATING_SIZES),
                ratingLabelSize = look.ratingLabelSize.coerceIn(RATING_SIZES),
                boxStyle = look.boxStyle.normalized(),
                movieRatings = order(true), tvRatings = order(false),
                movieMinimum = look.movieMinimum.coerceIn(0, 10),
                tvMinimum = look.tvMinimum.coerceIn(0, 10),
                backups = look.backups.filter { it in BACKUP_KEYS }.distinct(),
                splitMovieRt = split(true), splitTvRt = split(false),
            )
        }

        fun fromJson(obj: JSONObject): Look {
            val ratings = obj.optJSONObject("ratings")
            fun keys(name: String, fallback: List<String>): List<String> {
                val array = ratings?.optJSONArray(name) ?: return fallback
                return buildList {
                    for (i in 0 until array.length()) {
                        val value = array.optString(i)
                        if (value in RATING_KEYS && value !in this) add(value)
                    }
                }
            }
            val scale = obj.optDouble("backdropScale", DEFAULT_BACKDROP_SCALE.toDouble())
            val grain = obj.optDouble("grain", DEFAULT_GRAIN.toDouble())
            val gradient = obj.optDouble("gradient", DEFAULT_GRADIENT.toDouble())
            return normalize(Look(
                backdropScale = if (scale.isFinite()) scale.toFloat() else DEFAULT_BACKDROP_SCALE,
                grain = if (grain.isFinite()) grain.roundToInt() else DEFAULT_GRAIN,
                ratingSize = obj.optInt("ratingSize", 100),
                ratingLabels = obj.optBoolean("ratingLabels", true),
                ratingLabelSize = obj.optInt("ratingLabelSize", 100),
                boxStyle = BoxStyle.parse(obj.optJSONObject("boxStyle")),
                availability = Availability.parse(obj.optJSONObject("availability")),
                gradient = if (gradient.isFinite()) gradient.roundToInt() else DEFAULT_GRADIENT,
                artworkOnly = obj.opt("artworkOnly") == true,
                showInformation = obj.opt("showInformation") != false,
                gradientEnabled = obj.opt("gradientEnabled") != false,
                movieRatings = keys("movie", DEFAULT_MOVIE_RATINGS),
                tvRatings = keys("tv", DEFAULT_TV_RATINGS),
                ratingFallback = ratings?.optBoolean("fallback") == true,
                movieMinimum = ratings?.optInt("movieMinimum", 3) ?: 3,
                tvMinimum = ratings?.optInt("tvMinimum", 3) ?: 3,
                backups = keys("backups", DEFAULT_BACKUPS),
                splitMovieRt = ratings?.optBoolean("splitMovieRt") == true,
                splitTvRt = ratings?.optBoolean("splitTvRt") == true,
            ))
        }

        fun parse(text: String?): Look = runCatching {
            if (text.isNullOrBlank()) DEFAULT else fromJson(JSONObject(text))
        }.getOrDefault(DEFAULT)

        fun load(c: Context): Look = parse(Wallpapers.prefs(c).getString(PREFS_KEY, null))

        // The original "theme" key describes the generated batch, including pending server imports.
        fun theme(prefs: Map<String, *>, useRendered: Boolean = false): Theme {
            val selected = if (useRendered) null else prefs[THEME_KEY]
            val name = selected ?: prefs["theme"]
            return Theme.entries.firstOrNull { it.name == name } ?: Theme.COLOR
        }

        fun save(c: Context, look: Look, theme: Theme) {
            val normalized = normalize(look)
            Wallpapers.prefs(c).edit().putString(PREFS_KEY, normalized.toJson().toString())
                .putString(THEME_KEY, theme.name).apply()
        }
    }
}

internal fun ratingKey(icon: String): String? = when {
    icon in Look.RATING_KEYS -> icon
    icon in listOf("rt1", "rt2", "rt3", "rt4") -> "rt"
    else -> null
}
