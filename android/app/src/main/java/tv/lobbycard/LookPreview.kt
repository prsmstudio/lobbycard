package tv.lobbycard

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.util.Log
import android.widget.ImageView
import android.widget.TextView

internal fun previewThemeCaption(theme: String, title: String): CharSequence =
    boxed("", theme).append("  ").append(title)

/** One editor session. Only the original art is fetched; slider changes stay on the TV. */
internal class LookPreview(
    private val activity: Activity, private val image: ImageView, private val caption: TextView,
) {
    private val context = activity.applicationContext
    private val renderer by lazy { Renderer(context) }
    private val scenery by lazy {
        Bitmap.createBitmap(960, 540, Bitmap.Config.ARGB_8888).also { bitmap ->
            requireNotNull(context.getDrawable(R.drawable.scenery)).apply {
                setBounds(0, 0, bitmap.width, bitmap.height)
                draw(Canvas(bitmap))
            }
        }
    }
    private fun sample(movie: Boolean) = Renderer.Preview(
        Film(if (movie) "The Crossing" else "Beyond the Ridge", movie, "", null,
            "Alex Rivera", "2026", if (movie) "104 min" else "2 Seasons",
            "How far would you go?", "Two friends retrace a lost route through the mountains.",
            if (movie) "PG" else "TV-PG", "Adventure, Drama",
            listOf(Badge("imdb", "IMDB", "8.1"), Badge("letterboxd", "Letterboxd", "4.2"),
                Badge("rt1", "Rotten Tomatoes", "82% - 94%", rtLogo(82, 94, true, movie)), Badge("tmdb", "TMDB", "8.0"),
                Badge("trakt", "Trakt", "83"), Badge("rt_critics", "RT Critics", "82%", rtLogo(82, null, true)),
                Badge("rt_audience", "RT Audience", "94%", rtLogo(null, 94, verified = movie)), Badge("metacritic", "Metacritic", "78"),
                Badge("rogerebert", "Roger Ebert", "3.5"), Badge("myanimelist", "MyAnimeList", "8.7"),
                Badge("score", Look.RATING_LABELS.getValue("score"), "8.2"))), scenery)

    enum class Example { RELEASE, STREAMING, FALLBACK, BOXES }
    private var example: Example? = null
    private val serviceLogos by lazy {
        listOf("apple", "plex", "prime", "disney", "netflix").associate { name ->
            "/$name.png" to context.assets.open("services/$name.png").use { it.readBytes() }
        }
    }

    private fun fallbackSample(movie: Boolean, look: Look): Renderer.Preview {
        val sample = sample(movie)
        val selected = look.ratings(movie)
        val rows = sample.film.badges.filter {
            val key = ratingKey(it.icon)
            key !in selected || key == selected.firstOrNull()
        }.map {
            if (ratingKey(it.icon) == "rt") Badge("rt1", "RT Critics", "82%", "rt-certified") else it
        }
        return Renderer.Preview(sample.film.copy(badges = rows), sample.art)
    }

    private fun availabilitySample(kind: Example, look: Look): Renderer.Preview {
        val options = look.availability
        val sample = sample(true)
        val today = java.time.LocalDate.now()
        val data = org.json.JSONObject()
        if (kind == Example.RELEASE) {
            val date = today.plusDays(27)
            data.put("release_date", date.toString())
            data.put("release_dates", org.json.JSONObject("""{"results":[{"iso_3166_1":"${options.country}",
                "release_dates":[{"type":3,"release_date":"$date"}]}]}"""))
        } else {
            data.put("release_date", today.minusYears(1).toString())
            data.put("watch/providers", org.json.JSONObject("""{"results":{"${options.country}":{
                "flatrate":[{"provider_id":350,"logo_path":"/apple.png"},{"provider_id":538,"logo_path":"/plex.png"},
                    {"provider_id":9,"logo_path":"/prime.png"},{"provider_id":337,"logo_path":"/disney.png"},
                    {"provider_id":8,"logo_path":"/netflix.png"}],
                "rent":[{"provider_id":538,"logo_path":"/plex.png"}],
                "buy":[{"provider_id":2,"logo_path":"/apple.png"}]}}}"""))
        }
        val ratings = if (options.mode == AvailabilityMode.MISSING) emptyList() else sample.film.badges
        val rows = options.badges(true, data, look.orderBadges(true, ratings).isNotEmpty(), today) { false }
        val logos = if (kind == Example.STREAMING) serviceLogos else emptyMap()
        return Renderer.Preview(sample.film.copy(badges = rows.withRatings(ratings), providerLogos = logos), sample.art)
    }

    private var current: Renderer.Preview? = null
    private var loading = false
    private var draft = Look.DEFAULT
    private var draftTheme = Theme.COLOR
    private var ratingsMovie: Boolean? = null
    @Volatile private var revision = 0
    @Volatile private var closed = false

    fun load(card: CachedCard?) {
        val path = card?.id ?: return
        val id = runCatching { TitleId.fromArtworkKey(path) }.getOrNull() ?: return
        if (!Vault.configured(context)) return
        loading = true
        Wallpapers.worker.execute {
            if (closed) return@execute
            val input = runCatching {
                renderer.preparePreview(Catalog(Vault.load(context)), id)
            }.onFailure { Log.w("Lobbycard", "Look sample fallback: ${it.javaClass.simpleName}") }.getOrNull()
            activity.runOnUiThread {
                if (closed || activity.isDestroyed) return@runOnUiThread
                current = input
                loading = false
                if (ratingsMovie == null && example == null) update(draft, draftTheme, null)
            }
        }
    }

    private val draw = Runnable {
        val version = revision
        val settings = draft
        val theme = draftTheme
        val movie = ratingsMovie
        val kind = example
        val title = current.takeIf { movie == null }
        val description = when {
            kind == Example.BOXES -> "Sample ratings · Close-up · ${settings.boxStyle.finish.title}"
            kind == Example.FALLBACK -> "Sample ${if (movie == true) "movie" else "TV show"} · Missing ratings"
            kind == Example.RELEASE -> "Upcoming movie · ${settings.availability.countryName} · Sample"
            kind == Example.STREAMING -> "Sample · ${settings.availability.countryName} · JustWatch via TMDB"
            movie != null -> if (movie) "Sample movie ratings" else "Sample TV ratings"
            title != null -> title.film.title
            loading -> "Sample · Loading selected title…"
            else -> "Sample wallpaper"
        }
        Wallpapers.previews.execute {
            if (closed || version != revision) return@execute
            val bitmap = runCatching {
                val input = when (kind) {
                    Example.BOXES -> sample(movie == true)
                    Example.FALLBACK -> fallbackSample(movie == true, settings)
                    null -> title ?: sample(movie ?: true)
                    else -> availabilitySample(kind, settings)
                }
                renderer.preview(input, theme, settings, closeUp = kind == Example.BOXES)
            }
                .onFailure { Log.w("Lobbycard", "Look preview failed: ${it.javaClass.simpleName}") }.getOrNull()
            activity.runOnUiThread {
                if (closed || activity.isDestroyed || version != revision) {
                    bitmap?.recycle()
                    return@runOnUiThread
                }
                if (bitmap != null) image.setImageBitmap(bitmap)
                caption.text = if (bitmap != null) previewThemeCaption(settings.backdropLabel(theme), description)
                    else "Preview unavailable"
            }
        }
    }

    fun update(look: Look, theme: Theme, movie: Boolean?, sample: Example? = null) {
        example = sample
        draft = look
        draftTheme = theme
        ratingsMovie = movie
        revision++
        image.removeCallbacks(draw)
        image.postDelayed(draw, 70)
    }

    fun close() {
        closed = true
        image.removeCallbacks(draw)
        current = null
    }
}
