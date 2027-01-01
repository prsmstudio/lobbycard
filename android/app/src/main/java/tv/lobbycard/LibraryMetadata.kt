package tv.lobbycard

import java.io.File
import java.time.LocalDate
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

/** One filter category that works for both movies and TV series. */
internal data class LibraryGenre(
    val key: String,
    val label: String,
    val movieIds: Set<Int> = emptySet(),
    val tvIds: Set<Int> = emptySet(),
    val keywordIds: Set<Int> = emptySet()
)

internal val libraryGenres = listOf(
    LibraryGenre("action", "Action", movieIds = setOf(28), tvIds = setOf(10759)),
    LibraryGenre("adventure", "Adventure", movieIds = setOf(12), tvIds = setOf(10759)),
    LibraryGenre("animation", "Animation", movieIds = setOf(16), tvIds = setOf(16)),
    LibraryGenre("comedy", "Comedy", movieIds = setOf(35), tvIds = setOf(35)),
    LibraryGenre("crime", "Crime", movieIds = setOf(80), tvIds = setOf(80)),
    LibraryGenre("documentary", "Documentary", movieIds = setOf(99), tvIds = setOf(99)),
    LibraryGenre("drama", "Drama", movieIds = setOf(18), tvIds = setOf(18)),
    LibraryGenre("family", "Family", movieIds = setOf(10751), tvIds = setOf(10751)),
    LibraryGenre("fantasy", "Fantasy", movieIds = setOf(14), tvIds = setOf(10765)),
    LibraryGenre("kids", "Kids", tvIds = setOf(10762)),
    LibraryGenre("mystery", "Mystery", movieIds = setOf(9648), tvIds = setOf(9648)),
    LibraryGenre("news", "News", tvIds = setOf(10763)),
    LibraryGenre("reality", "Reality", tvIds = setOf(10764)),
    LibraryGenre("romance", "Romance", movieIds = setOf(10749), keywordIds = setOf(9840)),
    LibraryGenre("science-fiction", "Science fiction", movieIds = setOf(878), tvIds = setOf(10765)),
    LibraryGenre("soap", "Soap", tvIds = setOf(10766)),
    LibraryGenre("talk", "Talk", tvIds = setOf(10767)),
    LibraryGenre("war", "War", movieIds = setOf(10752), tvIds = setOf(10768)),
    LibraryGenre("western", "Western", movieIds = setOf(37), tvIds = setOf(37))
)

internal fun libraryGenreKeys(movie: Boolean, genreIds: Set<Int>, keywordIds: Set<Int> = emptySet()): Set<String> =
    libraryGenres.mapNotNullTo(linkedSetOf()) { genre ->
        val byGenre = if (movie) genre.movieIds else genre.tvIds
        if (genreIds.any { it in byGenre } || keywordIds.any { it in genre.keywordIds }) genre.key else null
    }

private fun JSONArray.libObjects(): List<JSONObject> = (0 until length()).mapNotNull { optJSONObject(it) }
private fun JSONArray.libStrings(): List<String> = (0 until length()).mapNotNull { optString(it).takeIf(String::isNotBlank) }
private fun JSONObject.libText(name: String): String = optString(name).trim()
private fun JSONObject.nullableNumber(name: String): Double? =
    if (!has(name) || isNull(name)) null else runCatching { getDouble(name) }.getOrNull()
private fun JSONObject.nullableInt(name: String): Int? =
    if (!has(name) || isNull(name)) null else runCatching { getInt(name) }.getOrNull()

/** Reads the TMDB fields already used by the renderer plus release/content ratings and keywords. */
internal fun tmdbTitleFacts(movie: Boolean, obj: JSONObject): TitleFacts {
    val language = obj.libText("original_language").lowercase(Locale.ROOT).ifBlank { null }

    val countries = when {
        obj.has("origin_country") && !obj.isNull("origin_country") ->
            obj.optJSONArray("origin_country")?.let { rows ->
                rows.libStrings().mapTo(linkedSetOf()) { it.uppercase(Locale.ROOT) }
            }
        obj.has("production_countries") && !obj.isNull("production_countries") ->
            obj.optJSONArray("production_countries")?.let { rows ->
                rows.libObjects().mapNotNullTo(linkedSetOf()) { row ->
                    row.libText("iso_3166_1").takeIf { it.isNotEmpty() }?.uppercase(Locale.ROOT)
                }
            }
        else -> null
    }

    val genreArray = obj.optJSONArray("genres")
    val genreIds = genreArray?.let { rows ->
        rows.libObjects().mapNotNullTo(linkedSetOf()) { row ->
            row.optInt("id").takeIf { id -> id > 0 }
        }
    }
    val keywordContainer = obj.optJSONObject("keywords")
    val keywordRows = keywordContainer?.optJSONArray("keywords") ?: keywordContainer?.optJSONArray("results")
    val keywordIds = keywordRows?.libObjects()?.mapNotNullTo(linkedSetOf()) { row ->
        row.optInt("id").takeIf { id -> id > 0 }
    } ?: emptySet()
    val genres = genreIds?.let { libraryGenreKeys(movie, it, keywordIds) }

    val date = obj.libText(if (movie) "release_date" else "first_air_date")
        .takeIf { it.length == 10 }
        ?.let { runCatching { LocalDate.parse(it) }.getOrNull() }

    return TitleFacts(
        originalLanguage = language,
        originCountries = countries,
        genres = genres,
        releaseDate = date,
        tmdbRating = obj.nullableNumber("vote_average"),
        tmdbVotes = obj.nullableInt("vote_count"),
        popularity = obj.nullableNumber("popularity"),
        certifications = tmdbCertifications(movie, obj)
    )
}

private fun tmdbCertifications(movie: Boolean, obj: JSONObject): Map<String, String>? {
    val container = obj.optJSONObject(if (movie) "release_dates" else "content_ratings") ?: return null
    val results = container.optJSONArray("results") ?: return null
    val certifications = linkedMapOf<String, String>()
    results.libObjects().forEach { row ->
        val country = row.libText("iso_3166_1").uppercase(Locale.ROOT).takeIf { it.length == 2 } ?: return@forEach
        val value = if (movie) {
            row.optJSONArray("release_dates")?.libObjects()
                ?.map { it.libText("certification") }
                ?.firstOrNull { it.isNotEmpty() }
        } else row.libText("rating").takeIf { it.isNotEmpty() }
        if (!value.isNullOrEmpty()) certifications.putIfAbsent(country, value.uppercase(Locale.ROOT))
    }
    return certifications
}

/** JSON form used by the on-device metadata cache; null keeps "unknown" distinct from empty. */
internal fun TitleFacts.json(): JSONObject = JSONObject()
    .put("originalLanguage", originalLanguage ?: JSONObject.NULL)
    .put("originCountries", originCountries?.let { values -> JSONArray(values.sorted()) } ?: JSONObject.NULL)
    .put("genres", genres?.let { values -> JSONArray(values.sorted()) } ?: JSONObject.NULL)
    .put("releaseDate", releaseDate?.toString() ?: JSONObject.NULL)
    .put("tmdbRating", tmdbRating ?: JSONObject.NULL)
    .put("tmdbVotes", tmdbVotes ?: JSONObject.NULL)
    .put("popularity", popularity ?: JSONObject.NULL)
    .put("certifications", certifications?.let { values ->
        JSONObject().apply { values.toSortedMap().forEach { (key, value) -> put(key, value) } }
    } ?: JSONObject.NULL)

private fun JSONObject.stringOrNull(name: String): String? =
    if (!has(name) || isNull(name)) null else optString(name).takeIf { it.isNotEmpty() }

private fun JSONObject.stringSetOrNull(name: String): Set<String>? {
    val array = optJSONArray(name) ?: return null
    return (0 until array.length()).mapTo(linkedSetOf()) { array.getString(it) }
}

private fun JSONObject.mapOrNull(name: String): Map<String, String>? {
    val value = optJSONObject(name) ?: return null
    return value.keys().asSequence().associateWithTo(linkedMapOf()) { value.getString(it) }
}

private fun JSONObject.dateOrNull(name: String): LocalDate? =
    stringOrNull(name)?.let { runCatching { LocalDate.parse(it) }.getOrNull() }

private fun JSONObject.doubleOrNull(name: String): Double? =
    if (!has(name) || isNull(name)) null else runCatching { getDouble(name) }.getOrNull()

private fun JSONObject.intOrNull(name: String): Int? =
    if (!has(name) || isNull(name)) null else runCatching { getInt(name) }.getOrNull()

internal fun TitleFacts.Companion.read(value: JSONObject): TitleFacts = TitleFacts(
    originalLanguage = value.stringOrNull("originalLanguage"),
    originCountries = value.stringSetOrNull("originCountries"),
    genres = value.stringSetOrNull("genres"),
    releaseDate = value.dateOrNull("releaseDate"),
    tmdbRating = value.doubleOrNull("tmdbRating"),
    tmdbVotes = value.intOrNull("tmdbVotes"),
    popularity = value.doubleOrNull("popularity"),
    certifications = value.mapOrNull("certifications")
)

/** Caches TMDB filter metadata on disk so a title is not fetched again for every rotation. */
internal class LibraryFactsCache(
    private val file: File,
    private val ttlMs: Long = 7L * 24 * 3_600_000L,
    private val now: () -> Long = System::currentTimeMillis
) {
    private data class Row(val fetchedAt: Long, val facts: TitleFacts)

    private val rows = linkedMapOf<String, Row>()
    private var dirty = false

    init {
        runCatching {
            if (file.isFile) {
                val root = JSONObject(file.readText())
                val entries = root.optJSONObject("entries") ?: JSONObject()
                entries.keys().forEach { key ->
                    val row = entries.optJSONObject(key) ?: return@forEach
                    val facts = row.optJSONObject("facts") ?: return@forEach
                    rows[key] = Row(row.optLong("fetchedAt", 0L), TitleFacts.read(facts))
                }
            }
        }
        prune()
    }

    @Synchronized fun get(key: String): TitleFacts? {
        val row = rows[key] ?: return null
        if (now() - row.fetchedAt >= ttlMs) {
            rows.remove(key)
            dirty = true
            return null
        }
        return row.facts
    }

    @Synchronized fun put(key: String, facts: TitleFacts) {
        rows[key] = Row(now(), facts)
        dirty = true
    }

    @Synchronized fun save() {
        if (!dirty) return
        runCatching {
            prune()
            val entries = JSONObject()
            rows.forEach { (key, row) ->
                entries.put(key, JSONObject()
                    .put("fetchedAt", row.fetchedAt)
                    .put("facts", row.facts.json()))
            }
            val text = JSONObject().put("version", 1).put("entries", entries).toString()
            file.parentFile?.mkdirs()
            val temp = File(file.parentFile, file.name + ".tmp")
            temp.writeText(text)
            if (!temp.renameTo(file)) {
                file.writeText(text)
                temp.delete()
            }
            dirty = false
        }
    }

    private fun prune() {
        val cutoff = now() - ttlMs
        val removed = rows.entries.removeAll { it.value.fetchedAt <= cutoff }
        if (removed) dirty = true
    }
}
