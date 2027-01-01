package tv.lobbycard

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryModelTest {
    private val active = LibraryList("mdblist:1", "Asian TV", MediaFilter.SERIES)
    private val saved = listOf(
        active,
        LibraryList("mdblist:2", "Later", MediaFilter.MOVIES),
        LibraryList("mdblist:3", "Rewatch", MediaFilter.BOTH)
    )

    @Test fun migrationKeepsOnlyTheCurrentListEnabled() {
        val state = LibraryState.migrate(
            activeSource = Source.TRAKT_CUSTOM,
            activeList = active,
            activeMedia = active.media,
            saved = mapOf(
                Source.TRAKT_CUSTOM to saved,
                Source.SIMKL_CUSTOM to listOf(LibraryList("simkl:9", "Simkl list", MediaFilter.BOTH))
            ),
            titleCap = 12
        )

        assertFalse(state.entries.isEmpty())
        assertEquals(listOf("mdblist:1"), state.enabled.map { it.list?.key })
        assertEquals(4, state.entries.size)
        assertTrue(state.entries.filter { it.enabled }.all { it.titleCap == 12 })
        assertTrue(state.entries.filterNot { it.enabled }.none { it.enabled })
        val activeEntry = state.enabled.single()
        assertEquals(Source.TRAKT_CUSTOM, activeEntry.source)
        assertEquals(MediaFilter.SERIES, activeEntry.media)
        assertEquals(ListFilterSource.GLOBAL, activeEntry.filterSource)
    }

    @Test fun migrationOfABuiltInFeedCreatesOneEnabledEntry() {
        val state = LibraryState.migrate(
            activeSource = Source.TRENDING,
            activeList = null,
            activeMedia = MediaFilter.MOVIES,
            saved = mapOf(Source.TRAKT_CUSTOM to saved),
            titleCap = 40
        )
        assertEquals(4, state.entries.size)
        val enabled = state.enabled.single()
        assertEquals(Source.TRENDING, enabled.source)
        assertNull(enabled.list)
        assertEquals(MediaFilter.MOVIES, enabled.media)
    }

    @Test fun migrationAddsTheActiveListWhenItWasNotInSavedLists() {
        val state = LibraryState.migrate(
            activeSource = Source.TRAKT_CUSTOM,
            activeList = active,
            activeMedia = active.media,
            saved = emptyMap()
        )
        assertEquals(1, state.entries.size)
        assertEquals(active, state.enabled.single().list)
    }

    @Test fun filtersAndEntriesSurviveJsonRoundTrip() {
        val filters = LibraryFilters(
            includeLanguages = setOf("ko", "ja"),
            excludeCountries = setOf("PH"),
            includeGenres = setOf("romance"),
            releaseFrom = LocalDate.of(2010, 1, 1),
            minRating = 7.5,
            minVotes = 500,
            minPopularity = 10.0,
            includeCertifications = setOf("15")
        )
        val entry = LibraryEntry(
            source = Source.TMDB_LIST,
            list = LibraryList("31", "Best of TV", MediaFilter.SERIES),
            media = MediaFilter.SERIES,
            enabled = true,
            titleCap = 15,
            filterSource = ListFilterSource.CUSTOM,
            customFilters = LibraryFilters(excludeGenres = setOf("horror"))
        )
        val state = LibraryState(
            entries = listOf(
                entry,
                LibraryEntry(Source.TRENDING, null, MediaFilter.MOVIES, enabled = false)
            ),
            globalFilters = filters,
            certificationCountry = "GB"
        )

        val restored = LibraryState.read(state.json().toString())
        assertEquals(state, restored)
        assertEquals(LibraryFilters(excludeGenres = setOf("horror")),
            restored!!.entries.single { it.source == Source.TMDB_LIST }.filters(filters))
        assertEquals("GB", restored.certificationCountry)
    }

    @Test fun customFiltersReplaceGlobalInsteadOfCombiningWithThem() {
        val global = LibraryFilters(includeCountries = setOf("KR"))
        val custom = LibraryFilters(includeCountries = setOf("JP"))
        val entry = LibraryEntry(Source.TRENDING, null, MediaFilter.BOTH, true,
            filterSource = ListFilterSource.CUSTOM, customFilters = custom)
        assertEquals(custom, entry.filters(global))
        assertEquals(global, entry.copy(filterSource = ListFilterSource.GLOBAL).filters(global))
    }

    @Test fun fingerprintTracksEnabledSelectionAndFiltersButNotDisabledEntries() {
        val enabled = LibraryEntry(Source.TRENDING, null, MediaFilter.BOTH, enabled = true, titleCap = 10)
        val disabled = LibraryEntry(Source.TMDB_POPULAR, null, MediaFilter.BOTH, enabled = false, titleCap = 5)
        val base = LibraryState(listOf(enabled, disabled))
        assertEquals(base.fingerprint, LibraryState(listOf(enabled, disabled.copy(titleCap = 50))).fingerprint)
        assertTrue(base.fingerprint != LibraryState(listOf(enabled.copy(titleCap = 11), disabled)).fingerprint)
        assertTrue(base.fingerprint != LibraryState(listOf(enabled, disabled), LibraryFilters(minRating = 7.0)).fingerprint)
        assertTrue(base.fingerprint != LibraryState(listOf(enabled, disabled), certificationCountry = "GB").fingerprint)
        assertTrue(base.fingerprint != LibraryState(listOf(enabled.copy(enabled = false), disabled)).fingerprint)
    }

    @Test fun malformedOrUnknownVersionsDoNotBecomeAnEmptyLibrary() {
        assertNull(LibraryState.read(null))
        assertNull(LibraryState.read("not json"))
        assertNull(LibraryState.read("""{"version":1,"entries":[]}"""))
        assertNotNull(LibraryState.read("""{"version":2,"entries":[]}"""))
    }

    @Test fun modelRejectsDuplicateEntriesAndWrongSourceShapes() {
        val feed = LibraryEntry(Source.TRENDING, null, MediaFilter.BOTH, true)
        assertThrows(IllegalArgumentException::class.java) {
            LibraryState(listOf(feed, feed))
        }
        assertThrows(IllegalArgumentException::class.java) {
            LibraryEntry(Source.TRAKT_CUSTOM, null, MediaFilter.BOTH, true)
        }
        assertThrows(IllegalArgumentException::class.java) {
            LibraryEntry(Source.TRENDING, active, MediaFilter.BOTH, true)
        }
        assertThrows(IllegalArgumentException::class.java) {
            LibraryEntry(Source.TRENDING, null, MediaFilter.BOTH, true, titleCap = 0)
        }
    }
}
