package tv.lobbycard

import org.junit.Assert.*
import org.junit.Test

class LibraryListsTest {
    @Test fun publicTmdbListPagesPastFilteredTitles() {
        val items = tmdbListItems("31", MediaFilter.SERIES, 1) { path, page ->
            assertEquals("list/31", path)
            val rows = when (page) {
                1 -> """{"media_type":"movie","id":10},{"media_type":"tv","id":11,"adult":true}"""
                2 -> """{"media_type":"tv","id":10},{"media_type":"person","id":5}"""
                else -> error("Read past end")
            }
            org.json.JSONObject("""{"item_count":4,"items":[$rows]}""")
        }
        assertEquals(listOf(TitleId(false, 10)), items)
    }

    @Test fun jellyfinPlaylistsUseSeriesIdsAndRetainDeepLinks() {
        val id = "a".repeat(32)
        val user = Account("https://example.org", "fixture", "user")
        val api = Jellyfin {
            assertEquals("user", it.url.queryParameter("userId"))
            val row = when {
                it.url.queryParameter("ids") == id -> """{"Type":"Series","Id":"$id","ProviderIds":{"Tmdb":99}}"""
                it.url.encodedPath == "/Playlists/$id/Items" -> """{"Type":"Episode","SeriesId":"$id","ProviderIds":{"Tmdb":22}}"""
                it.url.queryParameter("parentId") == id -> """{"Type":"Movie","Id":"$id","ProviderIds":{"Tmdb":10}}"""
                else -> """{"Id":"$id","Name":"Highlights"}"""
            }
            org.json.JSONObject("""{"Items":[$row],"TotalRecordCount":1}""")
        }
        assertEquals(TitleId(false, 99, "jellyfin://items/$id"), api.library(user, api.lists(user, true).single().key).single())
        assertEquals(TitleId(true, 10, "jellyfin://items/$id"), api.library(user, api.lists(user, false).single().key).single())
    }

    @Test fun traktUsesListIdsAndIgnoresPeople() {
        val api = ProviderLists(Account("fixture", "test", refresh = "unused")) {
            when (it.url.encodedPath) {
                "/users/me/lists" -> """[{"ids":{"trakt":82},"name":"Crime"}]"""
                "/users/me/likes/lists" -> """[{"list":{"name":"Liked","ids":{"trakt":46},"user":{"ids":{"slug":"other"}}}}]"""
                "/users/me/lists/82/items", "/users/other/lists/crime/items", "/users/other/lists/46/items" ->
                    """[{"movie":{"ids":{"tmdb":1}}},{"show":{"ids":{"tmdb":2}}},{"type":"person","ids":{"tmdb":3}}]"""
                else -> error("Unexpected path")
            }
        }
        val items = listOf(TitleId(true, 1), TitleId(false, 2))
        assertEquals(items, api.traktItems(api.traktLists().single().key))
        assertEquals(items, api.traktItems(api.traktLists(true).single().key))
        assertEquals(items, api.traktItems("other/crime"))
    }

    @Test fun simklFollowsPagesAndRecognizesUpgradeResponse() {
        val api = ProviderLists(Account("fixture", "test")) {
            when (it.url.encodedPath) {
                "/users/settings" -> """{"account":{"id":7}}"""
                "/lists/user/7" -> """{"lists":[{"id":912,"name":"Films"}]}"""
                "/lists/912" -> if (it.url.queryParameter("page") == "1")
                    """{"items":[{"type":"tv","ids":{"tmdb":"8"}}],"pagination":{"total_pages":2}}"""
                    else """{"items":[{"type":"anime","anime_type":"movie","ids":{"tmdb":4}}]}"""
                else -> """{"error":"premium_only"}"""
            }
        }
        assertEquals(listOf(TitleId(false, 8), TitleId(true, 4)), api.simklItems(api.simklLists().single().key))
        assertTrue(runCatching { api.simklItems("1") }.exceptionOrNull()?.message.orEmpty().contains("PRO"))
    }

    @Test fun linksOnlyProduceProviderIds() {
        assertEquals("162", listKey("TMDB", "www.themoviedb.org/list/162-sci-fi?language=nl"))
        assertEquals("user/noir", listKey("Trakt", "https://trakt.tv/users/user/lists/noir"))
        assertEquals("47", listKey("Simkl", "47"))
        assertEquals("58", listKey("WeTrakr", "https://wetrakr.com/lists/58-test"))
        for (bad in listOf("https://other.example/lists/x/y", "../x", "a/..", "a/%2f",
            "https://trakt.tv@invalid.example/users/a/lists/b")) assertNull(listKey("Trakt", bad))
        assertNull(listKey("TMDB", "https://www.themoviedb.org/movie/12"))
    }

    @Test fun discoverRoundTripAndTypeSpecificQuery() {
        val movie = Discover(true, "Action", "Newest", "EN", "gb", "2024", "2026-03-01", "7.5", "50", "pg", "us")
        val entry = LibraryList(movie.key, "Recent action", movie.media)
        assertEquals(entry, LibraryList.read(entry.json().toString()))
        assertEquals(movie, Discover.read(entry.key))
        assertEquals(mapOf("with_genres" to "28", "sort_by" to "primary_release_date.desc",
            "include_adult" to "false", "with_original_language" to "en", "with_origin_country" to "GB",
            "primary_release_date.gte" to "2024-01-01", "primary_release_date.lte" to "2026-03-01",
            "vote_average.gte" to "7.5", "vote_count.gte" to "50", "certification" to "PG",
            "region" to "US", "certification_country" to "US"), movie.query())
        val tv = movie.copy(movie = false, genre = "Any", until = "2025").query()
        assertEquals("2025-12-31", tv["first_air_date.lte"])
        assertEquals("first_air_date.desc", tv["sort_by"])
        assertFalse(tv.containsKey("certification"))
        for (invalid in listOf(movie.copy(score = "12"), movie.copy(votes = "-1"), movie.copy(from = "2030"),
            movie.copy(country = "xyz"), movie.copy(until = "2026-02-30")))
            assertTrue(runCatching { invalid.query() }.exceptionOrNull() is SourceError)
    }
}
