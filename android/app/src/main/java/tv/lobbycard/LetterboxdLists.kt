package tv.lobbycard

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

internal data class LetterboxdList(val title: String, val path: String) {
    val official get() = path.startsWith("official/list/")
}

/** Letterboxd list selection, official feed cache and user-added list storage. */
internal object LetterboxdLists {
    private const val OFFICIAL_KEY = "letterboxdOfficialLists"
    private const val OFFICIAL_AT = "letterboxdOfficialAt"
    private const val CUSTOM_KEY = "letterboxdCustomLists"
    private const val ACTIVE_PATH = "letterboxdList"
    private const val ACTIVE_TITLE = "letterboxdListTitle"
    const val TOP_500_PATH = "official/list/letterboxds-top-500-films"

    /** The curated official lists shown in the TV menu. */
    val curatedOfficial = listOf(
        LetterboxdList("Letterboxd's Top 500 Films", TOP_500_PATH),
        LetterboxdList("Top 250 Films with the Most Fans",
            "official/list/top-250-films-with-the-most-fans"),
        LetterboxdList("Top 250 Animated Films", "official/list/top-250-animated-films"),
        LetterboxdList("Top 250 Miniseries", "official/list/top-250-miniseries"),
        LetterboxdList("Movies everyone should watch at least once",
            "fcbarcelona/list/movies-everyone-should-watch-at-least-once"),
        LetterboxdList("Letterboxd Four Favorites Interviews",
            "andregps/list/letterboxd-four-favorites-interviews")
    )
    private val curatedOfficialPaths = curatedOfficial.map { it.path }.toSet()

    private fun parse(raw: String?): List<LetterboxdList> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            val found = linkedMapOf<String, LetterboxdList>()
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val title = obj.optString("title").trim()
                val path = obj.optString("path").trim('/')
                if (title.isBlank() || letterboxdListPath(path) != path) continue
                found.putIfAbsent(path, LetterboxdList(title, path))
            }
            found.values.toList()
        }.getOrDefault(emptyList())
    }

    private fun encode(lists: List<LetterboxdList>): String {
        val array = JSONArray()
        lists.forEach { list ->
            array.put(JSONObject().put("title", list.title).put("path", list.path))
        }
        return array.toString()
    }

    /** The curated official lists shown in the TV menu, always the same six. */
    fun official(c: Context): List<LetterboxdList> = curatedOfficial

    fun saveOfficial(c: Context, lists: List<LetterboxdListRef>) {
        val seen = linkedMapOf<String, LetterboxdList>()
        lists.forEach { ref ->
            val path = letterboxdListPath(ref.path) ?: return@forEach
            if (path == ref.path && ref.title.isNotBlank() && path in curatedOfficialPaths) {
                seen.putIfAbsent(path, LetterboxdList(ref.title, path))
            }
        }
        if (seen.isEmpty()) return
        Wallpapers.prefs(c).edit()
            .putString(OFFICIAL_KEY, encode(seen.values.toList()))
            .putLong(OFFICIAL_AT, System.currentTimeMillis()).apply()
    }

    fun officialUpdatedAt(c: Context): Long =
        Wallpapers.prefs(c).getLong(OFFICIAL_AT, 0L)

    fun custom(c: Context): List<LetterboxdList> =
        parse(Wallpapers.prefs(c).getString(CUSTOM_KEY, null))

    fun addCustom(c: Context, list: LetterboxdList): Boolean {
        val current = custom(c).toMutableList()
        if (current.any { it.path == list.path }) return false
        current.add(list)
        Wallpapers.prefs(c).edit().putString(CUSTOM_KEY, encode(current)).apply()
        return true
    }

    fun removeCustom(c: Context, path: String): Boolean {
        val current = custom(c)
        val kept = current.filter { it.path != path }
        if (kept.size == current.size) return false
        val edit = Wallpapers.prefs(c).edit().putString(CUSTOM_KEY, encode(kept))
        if (active(c)?.path == path) {
            val fallback = official(c).firstOrNull() ?: curatedOfficial.first()
            edit.putString(ACTIVE_PATH, fallback.path)
                .putString(ACTIVE_TITLE, fallback.title)
        }
        edit.apply()
        return true
    }

    fun active(c: Context): LetterboxdList? {
        val p = Wallpapers.prefs(c)
        val path = p.getString(ACTIVE_PATH, "").orEmpty().trim('/')
        if (path.isEmpty()) return null
        val title = p.getString(ACTIVE_TITLE, "").orEmpty().ifBlank {
            path.substringAfterLast('/').replace('-', ' ').replaceFirstChar { it.uppercase() }
        }
        return LetterboxdList(title, path)
    }

    fun select(c: Context, list: LetterboxdList) {
        Wallpapers.prefs(c).edit()
            .putString(ACTIVE_PATH, list.path)
            .putString(ACTIVE_TITLE, list.title).apply()
    }

    internal fun mediaKey(path: String): String =
        "media_${Source.LETTERBOXD_LIST.name}_" + path.trim('/').replace('/', '_')

    fun media(c: Context, path: String): MediaFilter {
        val p = Wallpapers.prefs(c)
        val saved = p.getString(mediaKey(path), null)
            ?: p.getString("media_${Source.LETTERBOXD_LIST.name}_${path.substringAfterLast('/')}", null)
            ?: MediaFilter.BOTH.name
        return runCatching { MediaFilter.valueOf(saved) }.getOrDefault(MediaFilter.BOTH)
    }

    fun setMedia(c: Context, path: String, media: MediaFilter) {
        Wallpapers.prefs(c).edit().putString(mediaKey(path), media.name).apply()
    }

    /** Move an old saved Top 500 choice into Official lists, keeping its media preference. */
    fun migrate(c: Context) {
        val p = Wallpapers.prefs(c)
        if (p.getString("source", "") != Source.LETTERBOXD_TOP.name) return
        val top = curatedOfficial.first { it.path == TOP_500_PATH }
        val oldMedia = p.getString("media_${Source.LETTERBOXD_TOP.name}", MediaFilter.BOTH.name)
            ?: MediaFilter.BOTH.name
        p.edit()
            .putString("source", Source.LETTERBOXD_LIST.name)
            .putString(ACTIVE_PATH, top.path)
            .putString(ACTIVE_TITLE, top.title)
            .putString("sourceMedia", oldMedia)
            .putString(mediaKey(top.path), oldMedia)
            .apply()
    }
}
