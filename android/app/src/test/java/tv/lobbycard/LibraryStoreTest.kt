package tv.lobbycard

import android.content.SharedPreferences
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryStoreTest {
    private class MemoryPreferences : SharedPreferences {
        val values = linkedMapOf<String, Any?>()

        override fun getAll(): MutableMap<String, *> = values.toMutableMap()
        override fun getString(key: String, defValue: String?): String? = values[key] as? String ?: defValue
        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String, defValues: MutableSet<String>?): MutableSet<String>? =
            (values[key] as? Set<String>)?.toMutableSet() ?: defValues
        override fun getInt(key: String, defValue: Int): Int = values[key] as? Int ?: defValue
        override fun getLong(key: String, defValue: Long): Long = values[key] as? Long ?: defValue
        override fun getFloat(key: String, defValue: Float): Float = values[key] as? Float ?: defValue
        override fun getBoolean(key: String, defValue: Boolean): Boolean = values[key] as? Boolean ?: defValue
        override fun contains(key: String): Boolean = key in values
        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            private val next = linkedMapOf<String, Any?>()
            private val removed = mutableSetOf<String>()
            private var clear = false

            override fun putString(key: String, value: String?): SharedPreferences.Editor =
                apply { next[key] = value }
            override fun putStringSet(key: String, values: MutableSet<String>?): SharedPreferences.Editor =
                apply { next[key] = values?.toSet() }
            override fun putInt(key: String, value: Int): SharedPreferences.Editor = apply { next[key] = value }
            override fun putLong(key: String, value: Long): SharedPreferences.Editor = apply { next[key] = value }
            override fun putFloat(key: String, value: Float): SharedPreferences.Editor = apply { next[key] = value }
            override fun putBoolean(key: String, value: Boolean): SharedPreferences.Editor =
                apply { next[key] = value }
            override fun remove(key: String): SharedPreferences.Editor = apply { removed += key }
            override fun clear(): SharedPreferences.Editor = apply { clear = true }
            override fun commit(): Boolean { apply(); return true }
            override fun apply() {
                if (clear) values.clear()
                removed.forEach(values::remove)
                values.putAll(next)
            }
        }
        override fun registerOnSharedPreferenceChangeListener(
            listener: SharedPreferences.OnSharedPreferenceChangeListener?
        ) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(
            listener: SharedPreferences.OnSharedPreferenceChangeListener?
        ) = Unit
    }

    @Test fun firstLoadMigrates177AndKeepsOldKeys() {
        val prefs = MemoryPreferences()
        val active = LibraryList("mdblist:1", "Asian TV", MediaFilter.SERIES)
        val other = LibraryList("mdblist:2", "Movies", MediaFilter.MOVIES)
        val trakt = LibraryList("trakt:9", "Trakt list", MediaFilter.BOTH)
        with(prefs.edit()) {
            putString("source", Source.TRAKT_CUSTOM.name)
            putString("sourceDetail", active.json().toString())
            putString("sourceMedia", MediaFilter.SERIES.name)
            putInt("batch", 12)
            putString("lists_TRAKT_CUSTOM", JSONArray().put(active.json()).put(other.json()).toString())
            putString("lists_SIMKL_CUSTOM", JSONArray().put(trakt.json()).toString())
            putString("token_trakt", "secret")
            apply()
        }

        val state = LibraryStore.load(prefs)
        assertEquals(listOf(active.key), state.enabled.map { it.list?.key })
        assertEquals(3, state.entries.size)
        assertTrue(prefs.contains("lists_SIMKL_CUSTOM"))
        assertTrue(prefs.contains("token_trakt"))
        assertNotNull(prefs.getString(LibraryStore.KEY, null))
        assertEquals("12", state.enabled.single().titleCap.toString())
    }

    @Test fun removedActiveSourceDoesNotEnableAReplacement() {
        val prefs = MemoryPreferences()
        val saved = LibraryList("user/noir", "Noir", MediaFilter.MOVIES)
        prefs.edit()
            .putString("source", "MDBLIST_CUSTOM")
            .putString("lists_TRAKT_CUSTOM", JSONArray().put(saved.json()).toString())
            .apply()

        val state = LibraryStore.load(prefs)
        assertTrue(state.enabled.isEmpty())
        assertEquals(saved, state.entries.single().list)
        assertEquals("MDBLIST_CUSTOM", prefs.getString("source", null))
    }

    @Test fun subsequentLoadsUseSavedV2StateInsteadOfRepeatingMigration() {
        val prefs = MemoryPreferences()
        with(prefs.edit()) {
            putString("source", Source.TRENDING.name)
            putString("sourceMedia", MediaFilter.BOTH.name)
            putInt("batch", 40)
            apply()
        }
        val first = LibraryStore.load(prefs)
        val changed = first.copy(
            entries = first.entries.map { it.copy(enabled = false, titleCap = 7) },
            globalFilters = LibraryFilters(includeCountries = setOf("KR"))
        )
        LibraryStore.save(prefs, changed)
        assertEquals(changed, LibraryStore.load(prefs))
    }

    @Test fun saveAndLoadRoundTrip() {
        val prefs = MemoryPreferences()
        val state = LibraryState.migrate(Source.TRENDING, null, MediaFilter.MOVIES, emptyMap(), titleCap = 9)
        LibraryStore.save(prefs, state)
        assertEquals(state, LibraryStore.load(prefs))
    }

    @Test fun generationReportRoundTripsPerLibraryEntry() {
        val prefs = MemoryPreferences()
        val reports = mapOf(
            "TMDB_LIST|a" to LibraryListReport(selected = 12, excluded = 3, missingMetadata = 2),
            "TRENDING|" to LibraryListReport(selected = 4)
        )
        LibraryReportStore.save(prefs, reports)
        assertEquals(reports, LibraryReportStore.read(prefs))

        prefs.edit().putString(LibraryReportStore.KEY, "not json").apply()
        assertTrue(LibraryReportStore.read(prefs).isEmpty())
    }
}
