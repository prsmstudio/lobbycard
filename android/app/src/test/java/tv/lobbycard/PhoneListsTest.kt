package tv.lobbycard

import org.junit.Assert.*
import org.junit.Test

class PhoneListsTest {
    @Test fun sessionsAreUniqueAndCloseWithTheMenu() {
        val a = PhoneLists(Source.TMDB_LIST, true) {}
        val b = PhoneLists(Source.TMDB_LIST, true) {}
        assertTrue(a.matches(a.path))
        assertFalse(a.matches(b.path))
        a.close()
        assertFalse(a.matches(a.path))
    }

    @Test fun linksAndMediaUseTvRules() {
        val form = mapOf("op" to "add", "link" to "https://trakt.tv/users/vladskz/lists/latest-movies", "media" to "MOVIES")
        val item = phoneListChange(Source.TRAKT_CUSTOM, form, null, null)
        assertEquals(LibraryList("vladskz/latest-movies", "latest movies", MediaFilter.MOVIES), item)
        assertTrue(runCatching { phoneListChange(Source.TMDB_LIST, form, null, null) }.isFailure)
        assertEquals(MediaFilter.SERIES, phoneListChange(Source.TRAKT_CUSTOM,
            mapOf("op" to "media", "media" to "SERIES"), item, null)?.media)
        assertNull(phoneListChange(Source.TRAKT_CUSTOM, mapOf("op" to "remove"), item, null))
    }

    @Test fun accountImportsRequireAnEntryFromTheCurrentSession() {
        val form = mapOf("op" to "import", "media" to "BOTH", "key" to "arbitrary")
        val entry = LibraryList("collection/23", "Classics")
        assertTrue(runCatching { phoneListChange(Source.JELLYFIN_LIST, form, null, null) }.isFailure)
        assertEquals(entry, phoneListChange(Source.JELLYFIN_LIST, form, null, entry))
    }

    @Test fun discoverValidatesAndDropsMovieFieldsForSeries() {
        val form = mapOf("op" to "discover", "media" to "SERIES", "sort" to "Newest",
            "genre" to "Drama", "from" to "2024", "certification" to "PG", "region" to "US")
        val item = requireNotNull(phoneListChange(Source.TMDB_DISCOVER, form, null, null))
        val filters = Discover.read(item.key)
        assertEquals("Drama · Newest", item.title)
        assertEquals("", filters.certification)
        assertEquals("2024-01-01", filters.query()["first_air_date.gte"])
        assertTrue(runCatching { phoneListChange(Source.TMDB_DISCOVER, form + ("score" to "13"), null, null) }.isFailure)
    }

}
