package tv.lobbycard

import java.security.MessageDigest
import java.time.LocalDate
import org.json.JSONArray
import org.json.JSONObject

internal enum class ListFilterSource { GLOBAL, CUSTOM }

/** One source in the v2 Library. Custom sources carry a [list]; built-in feeds leave it null. */
internal data class LibraryEntry(
    val source: Source,
    val list: LibraryList?,
    val media: MediaFilter,
    val enabled: Boolean,
    val titleCap: Int = 40,
    val filterSource: ListFilterSource = ListFilterSource.GLOBAL,
    val customFilters: LibraryFilters = LibraryFilters()
) {
    init {
        require(source.custom == (list != null)) {
            if (source.custom) "A custom source needs a list." else "A built-in feed cannot carry a list."
        }
        require(titleCap in 1..100) { "A list's title cap must be between 1 and 100." }
    }

    val id get() = "${source.name}|${list?.key.orEmpty()}"
    val title get() = list?.title ?: source.display
    val provider get() = source.provider

    fun filters(global: LibraryFilters) =
        if (filterSource == ListFilterSource.CUSTOM) customFilters else global

    fun json() = JSONObject()
        .put("source", source.name)
        .put("media", media.name)
        .put("enabled", enabled)
        .put("titleCap", titleCap)
        .put("filterSource", filterSource.name)
        .put("filters", customFilters.json())
        .apply { if (list != null) put("list", list.json()) }

    companion object {
        fun read(value: JSONObject): LibraryEntry? = runCatching {
            val source = Source.valueOf(value.getString("source"))
            LibraryEntry(
                source = source,
                list = if (source.custom) LibraryList.read(value.getJSONObject("list").toString())
                    ?: return null else null,
                media = MediaFilter.valueOf(value.getString("media")),
                enabled = value.getBoolean("enabled"),
                titleCap = value.getInt("titleCap"),
                filterSource = ListFilterSource.valueOf(value.getString("filterSource")),
                customFilters = LibraryFilters.read(value.optJSONObject("filters"))
            )
        }.getOrNull()
    }
}

internal data class LibraryState(
    val entries: List<LibraryEntry>,
    val globalFilters: LibraryFilters = LibraryFilters(),
    val certificationCountry: String = "US"
) {
    init {
        require(entries.distinctBy { it.id }.size == entries.size) { "A source can appear in the Library only once." }
        require(certificationCountry.matches(Regex("[A-Z]{2}"))) { "Choose a certification country." }
    }

    val enabled get() = entries.filter { it.enabled }

    /** Stable fingerprint of the enabled library, used to decide when cached rotations can be reused. */
    val fingerprint: String by lazy {
        val value = certificationCountry + "|" + globalFilters.json().toString() + "|" +
            enabled.joinToString("|") { it.json().toString() }
        val digest = MessageDigest.getInstance("SHA-256").digest(value.toByteArray())
        digest.joinToString("") { "%02x".format(it) }
    }

    fun json() = JSONObject()
        .put("version", VERSION)
        .put("certificationCountry", certificationCountry)
        .put("entries", JSONArray().apply { entries.forEach { put(it.json()) } })
        .put("globalFilters", globalFilters.json())

    companion object {
        const val VERSION = 2

        fun read(raw: String?): LibraryState? = runCatching {
            val value = JSONObject(raw ?: return null)
            if (value.getInt("version") != VERSION) return null
            val entries = value.getJSONArray("entries")
            LibraryState(
                entries = (0 until entries.length()).mapNotNull { index ->
                    entries.optJSONObject(index)?.let(LibraryEntry::read)
                },
                globalFilters = LibraryFilters.read(value.optJSONObject("globalFilters")),
                certificationCountry = value.optString("certificationCountry", "US")
            )
        }.getOrNull()

        /**
         * 1.7.2 stored one active source and a separate saved-list array per custom source.
         * The active list is enabled if still supported. Other supported lists stay disabled.
         */
        fun migrate(activeSource: Source?, activeList: LibraryList?, activeMedia: MediaFilter,
                    saved: Map<Source, List<LibraryList>>, titleCap: Int = 40): LibraryState {
            val cap = titleCap.coerceIn(1, 100)
            val entries = linkedMapOf<String, LibraryEntry>()
            fun add(entry: LibraryEntry) { entries.putIfAbsent(entry.id, entry) }

            saved.forEach { (source, lists) ->
                if (!source.custom) return@forEach
                lists.forEach { list ->
                    val active = source == activeSource && list.key == activeList?.key
                    add(LibraryEntry(source, list, list.media, enabled = active, titleCap = cap))
                }
            }
            if (activeSource == null) return LibraryState(entries.values.toList())
            if (activeSource.custom) {
                if (activeList != null) {
                    val active = LibraryEntry(activeSource, activeList, activeList.media, enabled = true,
                        titleCap = cap)
                    entries[active.id] = active
                }
            } else {
                add(LibraryEntry(activeSource, null, activeMedia, enabled = true, titleCap = cap))
            }
            return LibraryState(entries.values.toList())
        }
    }
}

internal fun LibraryFilters.json() = JSONObject()
    .put("includeLanguages", includeLanguages.array())
    .put("excludeLanguages", excludeLanguages.array())
    .put("includeCountries", includeCountries.array())
    .put("excludeCountries", excludeCountries.array())
    .put("includeGenres", includeGenres.array())
    .put("excludeGenres", excludeGenres.array())
    .put("releaseFrom", releaseFrom?.toString() ?: JSONObject.NULL)
    .put("releaseThrough", releaseThrough?.toString() ?: JSONObject.NULL)
    .put("minRating", minRating ?: JSONObject.NULL)
    .put("minVotes", minVotes ?: JSONObject.NULL)
    .put("minPopularity", minPopularity ?: JSONObject.NULL)
    .put("includeCertifications", includeCertifications.array())
    .put("excludeCertifications", excludeCertifications.array())

private fun Set<String>.array() = JSONArray().apply { sorted().forEach { put(it) } }

private fun JSONObject.date(name: String): LocalDate? =
    if (isNull(name)) null else runCatching { LocalDate.parse(getString(name)) }.getOrNull()

private fun JSONObject.number(name: String): Double? =
    if (isNull(name) || !has(name)) null else runCatching { getDouble(name) }.getOrNull()

private fun JSONObject.integer(name: String): Int? =
    if (isNull(name) || !has(name)) null else runCatching { getInt(name) }.getOrNull()

private fun JSONObject.strings(name: String): Set<String> = runCatching {
    val values = optJSONArray(name) ?: return@runCatching emptySet()
    (0 until values.length()).mapTo(linkedSetOf()) { values.getString(it) }
}.getOrDefault(emptySet())

internal fun LibraryFilters.Companion.read(value: JSONObject?): LibraryFilters = runCatching {
    if (value == null) return@runCatching LibraryFilters()
    LibraryFilters(
        includeLanguages = value.strings("includeLanguages"),
        excludeLanguages = value.strings("excludeLanguages"),
        includeCountries = value.strings("includeCountries"),
        excludeCountries = value.strings("excludeCountries"),
        includeGenres = value.strings("includeGenres"),
        excludeGenres = value.strings("excludeGenres"),
        releaseFrom = value.date("releaseFrom"),
        releaseThrough = value.date("releaseThrough"),
        minRating = value.number("minRating"),
        minVotes = value.integer("minVotes"),
        minPopularity = value.number("minPopularity"),
        includeCertifications = value.strings("includeCertifications"),
        excludeCertifications = value.strings("excludeCertifications")
    )
}.getOrDefault(LibraryFilters())
