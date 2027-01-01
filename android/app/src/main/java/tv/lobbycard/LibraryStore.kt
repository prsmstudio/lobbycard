package tv.lobbycard

import android.content.SharedPreferences

/** The Library lives in one versioned preference; 1.7.2 keys remain untouched for fallback. */
internal object LibraryStore {
    const val KEY = "library_v2"

    fun load(prefs: SharedPreferences): LibraryState {
        @Suppress("DEPRECATION")
        val raw = prefs.getString(KEY, null)
        if (raw != null) {
            LibraryState.read(raw)?.let { return it }
            // Do not overwrite an unreadable v2 value with a fresh migration on every read.
            return migrate(prefs)
        }
        return migrate(prefs).also { save(prefs, it) }
    }

    fun save(prefs: SharedPreferences, state: LibraryState) {
        prefs.edit().putString(KEY, state.json().toString()).apply()
    }

    fun update(prefs: SharedPreferences, change: (LibraryState) -> LibraryState): LibraryState =
        change(load(prefs)).also { save(prefs, it) }

    private fun migrate(prefs: SharedPreferences): LibraryState {
        val activeSource = runCatching {
            Source.valueOf(prefs.getString("source", Source.TRENDING.name) ?: Source.TRENDING.name)
        }.getOrNull()
        val activeMedia = runCatching {
            MediaFilter.valueOf(prefs.getString("sourceMedia", MediaFilter.BOTH.name) ?: MediaFilter.BOTH.name)
        }.getOrDefault(MediaFilter.BOTH)
        val activeList = activeSource?.takeIf { it.custom }?.let { LibraryList.applied(prefs, it) }
        val saved = Source.entries.filter { it.custom }.associateWith { LibraryList.saved(prefs, it) }
        return LibraryState.migrate(
            activeSource = activeSource,
            activeList = activeList,
            activeMedia = activeMedia,
            saved = saved,
            titleCap = prefs.getInt("batch", 40)
        )
    }
}
