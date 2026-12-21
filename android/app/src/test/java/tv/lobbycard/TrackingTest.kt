package tv.lobbycard

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.time.Instant
import okio.Buffer

class TrackingTest {
    @Test fun rotationSkipsExcludedAndNonFamilyCardsWhenFilterEnabled() {
        val data = mapOf(
            "count" to 4,
            "file" to "a.jpg", "title" to "A", "cert" to "PG",
            "previous_file" to "b.jpg", "previous_title" to "B", "previous_cert" to "R",
            "card2_file" to "c.jpg", "card2_title" to "C", "card2_cert" to "TV-G",
            "card3_file" to "d.jpg", "card3_title" to "D"
        )
        assertEquals(listOf("A", "C"), rotationCards(data, true, emptySet()).map { it.title })
        assertEquals(listOf("C"), rotationCards(data, true, setOf("A")).map { it.title })
        assertEquals(listOf("A", "B", "C", "D"), rotationCards(data, false, emptySet()).map { it.title })
        assertEquals("TV-G", cachedCards(data)[2].cert)
    }

    @Test fun batchRefreshKeepsEligibleFilesAndAddsOneFreshTitle() {
        val old = (1..40).map { CachedCard("$it.jpg", "Title", "movie/$it", null) }
        val pool = (1..60).map { TitleId(true, it) }
        val order = batchOrder(pool + pool, old, 40)
        assertEquals(60, order.size)
        assertEquals(41, order.first().id)
        assertEquals(39, order.take(40).count { it.id <= 40 })
        assertEquals(pool.take(3), batchOrder(pool.take(3), old, 40))
        assertEquals(pool.drop(40), batchOrder(pool.drop(40), old, 1))
    }

    @Test fun rotationReadsFortyTitlesAndIgnoresStaleSlots() {
        val data = mutableMapOf<String, Any>("count" to 40)
        repeat(41) {
            val key = when (it) { 0 -> ""; 1 -> "previous_"; else -> "card${it}_" }
            data[key + "file"] = "$it.jpg"
            data[key + "title"] = "Title $it"
            data[key + "action"] = "jellyfin://items/$it"
        }
        val cards = cachedCards(data)
        assertEquals(40, cards.size)
        assertEquals("39", jellyfinItemId(cards.last().action))
        data.remove("count")
        assertEquals(2, cachedCards(data).size)
    }
    @Test fun jellyfinQuickConnectApprovesAndSignsIn() {
        val id = "1234567890abcdef1234567890abcdef"
        val api = Jellyfin { req ->
            assertTrue(req.header("Authorization")!!.contains("Client=\"Lobbycard\""))
            when (req.url.encodedPath) {
                "/base/QuickConnect/Initiate" -> {
                    assertEquals("POST", req.method)
                    JSONObject("""{"Secret":"s3","Code":"123456","Authenticated":false}""")
                }
                "/base/QuickConnect/Connect" -> {
                    assertEquals("GET", req.method)
                    assertEquals("s3", req.url.queryParameter("secret"))
                    JSONObject("""{"Secret":"s3","Code":"123456","Authenticated":true}""")
                }
                "/base/Users/AuthenticateWithQuickConnect" -> {
                    val buffer = Buffer()
                    req.body!!.writeTo(buffer)
                    assertEquals("s3", JSONObject(buffer.readUtf8()).getString("Secret"))
                    JSONObject("""{"AccessToken":"tok","User":{"Id":"$id"}}""")
                }
                else -> error(req.url.encodedPath)
            }
        }
        val start = api.startQuickConnect("https://example.org/base/", "device-1")
        assertEquals("123456", start.code)
        assertEquals("s3", start.secret)
        assertTrue(api.pollQuickConnect("https://example.org/base/", start.secret, "device-1"))
        val account = api.loginQuickConnect("https://example.org/base/", start.secret, "device-1")
        assertEquals("https://example.org/base", account.client)
        assertEquals("tok", account.access)
        assertEquals(id, account.userId)
        assertEquals("device-1", account.device)
    }

    @Test fun jellyfinQuickConnectDisabledAndExpiryExplainThemselves() {
        val disabled = Jellyfin { throw IOException("Check the provider credentials.") }
        try {
            disabled.startQuickConnect("https://example.org/", "d")
            fail()
        } catch (e: SourceError) {
            assertTrue(e.message!!.contains("disabled"))
        }
        val expired = Jellyfin { throw IOException("Provider returned HTTP 404.") }
        try {
            expired.pollQuickConnect("https://example.org/", "s", "d")
            fail()
        } catch (e: SourceError) {
            assertTrue(e.message!!.contains("expired"))
        }
    }

    @Test fun jellyfinPagesAreUserScopedAndDeduplicatedByType() {
        val id = "1234567890abcdef1234567890abcdef"
        val api = Jellyfin { req ->
            assertNull(req.url.queryParameter("api_key"))
            if (req.method == "POST") {
                assertEquals("/base/Users/AuthenticateByName", req.url.encodedPath)
                JSONObject("""{"User":{"Id":"$id"},"AccessToken":"sample"}""")
            } else {
                assertEquals(id, req.url.queryParameter("userId"))
                assertTrue(req.header("Authorization")!!.contains("Token=\"sample\""))
                val type = if (req.url.queryParameter("startIndex") == "0") "Movie" else "Series"
                JSONObject("""{"Items":[{"Id":"$id","Type":"$type","ProviderIds":{"Tmdb":"8"}},
                    {"Type":"Episode"},{"Type":"Movie","Id":"$id","ProviderIds":{"Tmdb":8}}],"TotalRecordCount":6}""")
            }
        }
        val account = api.login("https://example.org/base/", "test", "sample")
        val keys = Credentials("sample", "").replace(Source.JELLYFIN, account)!!
        assertSame(account, keys.replace(Source.TRAKT_LIST, null)!!.jellyfin)
        val titles = api.library(account)
        assertEquals(listOf("movie/8", "tv/8"), titles.map { it.path })
        assertEquals(id, jellyfinItemId(titles.first().action))
    }
    @Test fun simklUsesServerCursorAndReconcilesRemovals() {
        val state = JSONObject()
        val first = JSONObject("""{"all":"2026-01-01T00:00:00Z"}""")
        syncSimkl(state) {
            if (it == "activities") first else JSONObject("""{"movies":[
                {"movie":{"ids":{"simkl":1,"tmdb":1}},"status":"plantowatch"}]}""")
        }
        assertEquals(1, syncSimkl(state) { assertEquals("activities", it); first }.length())
        val items = syncSimkl(state) {
            when (it) {
                "activities" -> JSONObject("""{"all":"2026-01-03T00:00:00Z","movies":{"removed_from_list":"today"}}""")
                "all-items?date_from=2026-01-01T00:00:00Z" -> JSONObject()
                "all-items?extended=simkl_ids_only" -> JSONObject()
                else -> error(it)
            }
        }
        assertEquals(0, items.length())
    }
    @Test fun sourceChangeStartsFreshRotation() {
        val saved = mapOf("mode" to "STANDALONE", "theme" to "COLOR", "title" to "A", "file" to "a.jpg")
        assertNull(companionSlot(saved, "", Theme.COLOR, "B", Mode.STANDALONE, Source.TRAKT_LIST))
        assertEquals("", companionSlot(saved, "", Theme.COLOR, "B", Mode.STANDALONE, Source.TRENDING))
    }

    @Test fun trackingChangesPreserveOtherProviders() {
        val keys = Credentials("sample", "", Account("client", "tester"))
        val next = keys.replace(Source.SIMKL_PLANNED, Account("sample", "test"))!!
        assertSame(keys.trakt, next.trakt)
        assertSame(next.simkl, next.account(Source.SIMKL_HISTORY))
        assertNull(next.replace(Source.TRAKT_HISTORY, null)!!.trakt)
    }

    @Test fun traktWatchlistHasNoHistoryWindow() {
        val tracking = Tracking(Account("sample", "tester")) {
            assertEquals("/users/tester/watchlist", it.url.encodedPath)
            assertNull(it.url.queryParameter("start_at"))
            """[{"movie":{"ids":{"tmdb":2}}},{"show":{"ids":{"tmdb":2}}},
                {"show":{"ids":{"tmdb":2}}},{"movie":{"ids":{}}}]"""
        }
        assertEquals(listOf(TitleId(true, 2), TitleId(false, 2)), tracking.trakt(false))
    }

    @Test fun historyIncludesShowsFromEpisodes() {
        val tracking = Tracking(Account("sample", "tester")) {
            assertNotNull(it.url.queryParameter("start_at"))
            """[{"episode":{},"show":{"ids":{"tmdb":"7"}}}]"""
        }
        assertEquals(TitleId(false, 7), tracking.trakt(true).single())
    }

    @Test fun plannedAndHistoryStaySeparateAcrossStatusChanges() {
        val index = JSONObject()
        val cutoff = Instant.parse("2026-01-01T00:00:00Z")
        fun change(status: String) = mergeSimkl(index, JSONObject("""{"movies":[
            {"status":"$status","movie":{"ids":{"tmdb":2,"simkl":1}},"last_watched_at":"2026-01-05T00:00:00Z"}],
            "shows":[{"status":"watching","show":{"ids":{"tmdb":5}},"last_watched_at":"2020-01-01T00:00:00Z"}]}"""))
        change("plantowatch")
        assertTrue(simklIds(index, false, cutoff).isEmpty())
        assertEquals(TitleId(true, 2), simklIds(index, true, cutoff).single())
        change("completed")
        assertTrue(simklIds(index, true, cutoff).isEmpty())
        assertEquals(TitleId(true, 2), simklIds(index, false, cutoff).single())
        change("dropped")
        assertTrue(simklIds(index, false, cutoff).isEmpty())
    }
    @Test fun mediaFilterAndProviderRules() {
        assertEquals(listOf(TitleId(true, 1), TitleId(false, 2)),
            filterMedia(listOf(TitleId(true, 1), TitleId(false, 2)), MediaFilter.BOTH))
        assertEquals(listOf(TitleId(true, 1)),
            filterMedia(listOf(TitleId(true, 1), TitleId(false, 2)), MediaFilter.MOVIES))
        assertEquals(listOf(TitleId(false, 2)),
            filterMedia(listOf(TitleId(true, 1), TitleId(false, 2)), MediaFilter.SERIES))

        assertFalse(Source.TRAKT_TRENDING.requiresAccount)
        assertTrue(Source.TRAKT_HISTORY.requiresAccount)
        assertFalse(Source.SIMKL_TRENDING_WEEK.requiresAccount)
        assertTrue(Source.SIMKL_HISTORY.requiresAccount)
        assertTrue(Source.MDBLIST_WATCHLIST.requiresAccount)
        assertEquals("Mini Series", MediaFilter.SERIES.labelFor("Letterboxd"))
        assertEquals("TV series", MediaFilter.SERIES.labelFor("Trakt"))
        assertEquals("Movies", MediaFilter.MOVIES.labelFor("Letterboxd"))
        assertFalse(Source.LETTERBOXD_POPULAR.requiresAccount)
        assertFalse(Source.LETTERBOXD_TOP.requiresAccount)
        assertTrue(Source.LETTERBOXD_DIARY.requiresAccount)
        assertTrue(Source.LETTERBOXD_WATCHLIST.requiresAccount)
        assertTrue(Source.LETTERBOXD_LIST.requiresAccount)
        assertEquals(listOf("TMDB", "Trakt", "Simkl", "MDBList", "WeTrakr", "Letterboxd", "Jellyfin", "Plex"),
            Source.providers)
        assertTrue(Source.forProvider("Trakt").contains(Source.TRAKT_FAVORITES))
        assertTrue(Source.forProvider("TMDB").contains(Source.TMDB_UPCOMING))
        assertTrue(Source.WETRAKR_TRENDING.requiresAccount)
        assertTrue(Source.forProvider("WeTrakr").contains(Source.WETRAKR_WATCHED))
    }

    @Test fun autoGenerateFollowsSelectedIntervals() {
        val hour = 3_600_000L
        val now = 10_000 * hour
        assertTrue(autoGenerateDue(12, now - 12 * hour, now))
        assertFalse(autoGenerateDue(12, now - 12 * hour + 1, now))
        assertTrue(autoGenerateDue(24, now - 24 * hour, now))
        assertFalse(autoGenerateDue(24, now - 23 * hour, now))
        assertTrue(autoGenerateDue(48, now - 48 * hour, now))
        assertFalse(autoGenerateDue(48, now - 47 * hour, now))
        assertTrue(autoGenerateDue(168, now - 168 * hour, now))
        assertFalse(autoGenerateDue(168, now - 167 * hour, now))
        assertFalse(autoGenerateDue(0, now - 1000 * hour, now))
        assertFalse(autoGenerateDue(24, 0L, now))
    }

    @Test fun traktFavoritesUseEndpointTypeForDirectRows() {
        val tracking = Tracking(Account("client", "tester")) { req ->
            assertEquals("client", req.header("trakt-api-key"))
            assertNull(req.header("Authorization"))
            when (req.url.encodedPath) {
                "/users/tester/favorites/movies" -> """[{"ids":{"tmdb":3}}]"""
                "/users/tester/favorites/shows" -> """[{"ids":{"tmdb":4}}]"""
                else -> error(req.url.encodedPath)
            }
        }
        assertEquals(listOf(TitleId(true, 3)), tracking.traktFavorites(true))
        assertEquals(listOf(TitleId(false, 4)), tracking.traktFavorites(false))
    }

    @Test fun traktPublicTopRatedSortsNestedRatings() {
        val tracking = Tracking(Account("public-client", "")) { req ->
            assertEquals("/movies/popular", req.url.encodedPath)
            assertEquals("100", req.url.queryParameter("limit"))
            assertEquals("full", req.url.queryParameter("extended"))
            assertEquals("public-client", req.header("trakt-api-key"))
            assertNull(req.header("Authorization"))
            """[{"movie":{"ids":{"tmdb":1},"rating":6.1}},
                {"movie":{"ids":{"tmdb":2},"rating":9.0}}]"""
        }
        assertEquals(listOf(TitleId(true, 2), TitleId(true, 1)),
            tracking.traktPublic(listOf("movies", "popular"), true, topRated = true))
    }

    @Test fun simklTrendingParsesTmdbIdsFromJsonNumbersAndStrings() {
        val items = JSONArray("""[
          {"title":"A","ids":{"tmdb":"2"}},
          {"title":"B","ids":{"tmdb":3}},
          {"title":"C","ids":{}},
          {"title":"D","ids":{"tmdb":0}},
          {"title":"E","ids":{"tmdb":"2"}}
        ]""")
        assertEquals(listOf(TitleId(true, 2), TitleId(true, 3)), simklTrendingIds(items, true))
        assertEquals(listOf(TitleId(false, 2), TitleId(false, 3)), simklTrendingIds(items, false))
    }

    @Test fun providerAccountsAreSeparateAndPreserveLegacyFields() {
        val base = Credentials("tmdb-key", "ratings-key")
        assertEquals("ratings-key", base.account(Source.MDBLIST_WATCHLIST)?.client)
        assertEquals("tmdb-key", base.account(Source.TMDB_POPULAR)?.client)
        val withList = base.replace(Source.MDBLIST_WATCHLIST, Account("new-key", ""))!!
        assertEquals("tmdb-key", withList.tmdb)
        assertEquals("new-key", withList.ratings)
        val withLetterboxd = withList.replace(Source.LETTERBOXD_DIARY, Account("cinephile", ""))!!
        val withPlex = withLetterboxd.replace(Source.PLEX_RECENT,
            Account("https://plex.local:32400", "token", "serverId", "deviceId", issuer = "Home"))!!
        assertEquals("cinephile", withPlex.account(Source.LETTERBOXD_DIARY)?.client)
        assertEquals("Home", withPlex.account(Source.PLEX_LIBRARY)?.issuer)
        assertNull(withPlex.trakt)
        val withoutLetterboxd = withPlex.replace(Source.LETTERBOXD_DIARY, null)!!
        assertNull(withoutLetterboxd.account(Source.LETTERBOXD_DIARY))
        assertNotNull(withoutLetterboxd.plex)
        val withoutMdblist = withoutLetterboxd.replace(Source.MDBLIST_WATCHLIST, null)!!
        assertEquals("", withoutMdblist.ratings)
        assertEquals("tmdb-key", withoutMdblist.tmdb)
        assertNull(withoutMdblist.replace(Source.PLEX_LIBRARY, null)!!.plex)
    }

}
