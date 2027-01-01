package tv.lobbycard

import okhttp3.Request
import okio.Buffer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class WeTrakrTest {
    private fun body(request: Request): JSONObject {
        val buffer = Buffer()
        request.body!!.writeTo(buffer)
        return JSONObject(buffer.readUtf8())
    }

    @Test fun deviceFlowPollsAndReceivesSession() {
        var polls = 0
        val api = WeTrakrApi { request ->
            assertEquals("1", request.header("wetrakr-api-version"))
            assertTrue(request.header("User-Agent")!!.startsWith("Lobbycard/"))
            when (request.url.encodedPath) {
                "/oauth/device/code" -> {
                    assertEquals("POST", request.method)
                    assertEquals("app-key", body(request).getString("client_id"))
                    200 to """{"device_code":"dev","user_code":"K7PX4M",
                        "verification_url":"https://wetrakr.com/activate",
                        "expires_in":600,"interval":5}"""
                }
                "/oauth/device/token" -> {
                    val payload = body(request)
                    assertEquals("dev", payload.getString("code"))
                    assertEquals("app-key", payload.getString("client_id"))
                    if (polls++ == 0) 400 to """{"error":"authorization_pending"}"""
                    else 200 to """{"access_token":"access","refresh_token":"refresh1","expires_in":604800}"""
                }
                else -> error(request.url.encodedPath)
            }
        }
        val device = api.startDevice("app-key")
        assertEquals("K7PX4M", device.userCode)
        assertEquals(600, device.lifetime)
        assertEquals(5, device.interval)
        assertNull(api.pollDevice("app-key", device))
        val account = api.pollDevice("app-key", device)!!
        assertEquals("app-key", account.client)
        assertEquals("access", account.access)
        assertEquals("refresh1", account.refresh)
        assertEquals("wetrakr", account.issuer)
        assertTrue(account.expires > System.currentTimeMillis() / 1000)
    }

    @Test fun deviceFlowExplainsTerminalStates() {
        val responses = listOf(
            404 to "no longer valid", 409 to "already used",
            410 to "expired", 418 to "denied"
        )
        for ((status, word) in responses) {
            val api = WeTrakrApi { _ -> status to """{"error":"bad"}""" }
            val device = WeTrakrDevice("dev", "CODE", "https://wetrakr.com/activate", 600, 5)
            try {
                api.pollDevice("app-key", device)
                fail("Expected error for $status")
            } catch (e: SourceError) {
                assertTrue(e.message!!.contains(word))
            }
        }
        val slow = WeTrakrApi { _ -> 429 to """{"error":"slow_down"}""" }
        val device = WeTrakrDevice("dev", "CODE", "https://wetrakr.com/activate", 600, 5)
        assertNull(slow.pollDevice("app-key", device))
        assertEquals(10, device.interval)
    }

    @Test fun refreshRotatesTokensForStoredAccounts() {
        val api = WeTrakrApi { request ->
            assertEquals("/oauth/token/refresh", request.url.encodedPath)
            assertEquals("refresh1", body(request).getString("refresh_token"))
            200 to """{"access_token":"access2","new_refresh_token":"refresh2","expires_in":604800}"""
        }
        val account = Account("app-key", "access", refresh = "refresh1",
            expires = 0, issuer = "wetrakr")
        val fresh = Account("app-key", "access", refresh = "refresh1",
            expires = Long.MAX_VALUE / 2, issuer = "wetrakr")
        assertSame(fresh, api.renew(fresh))
        val renewed = api.renew(account)
        assertEquals("access2", renewed.access)
        assertEquals("refresh2", renewed.refresh)
        assertEquals("wetrakr", renewed.issuer)
    }

    @Test fun discoverAndTrackingSendAppKeyAndBearerToken() {
        val account = Account("app-key", "access", issuer = "wetrakr")
        val api = WeTrakrApi { request ->
            assertEquals("app-key", request.header("wetrakr-api-key"))
            assertEquals("Bearer access", request.header("Authorization"))
            when (request.url.encodedPath) {
                "/discover/trending" -> {
                    assertEquals("100", request.url.queryParameter("limit"))
                    when (request.url.queryParameter("filter_type")) {
                        "movie" -> 200 to """[{"type":"movie","ids":{"tmdb":3}},
                            {"type":"movie","ids":{"tmdb":{"id":"4"}}}]"""
                        "show" -> 200 to """{"items":[{"ids":{"tmdb":5}}]}"""
                        else -> error("unexpected filter")
                    }
                }
                "/sync/tracking/watching/shows" -> 200 to """[{"ids":{"tmdb":6}}]"""
                "/sync/tracking/watched/movies" -> 200 to """{"items":[{"ids":{"tmdb":7}}]}"""
                "/sync/tracking/watched/shows" -> 200 to """[]"""
                else -> error(request.url.encodedPath)
            }
        }
        assertEquals(listOf(TitleId(true, 3), TitleId(true, 4), TitleId(false, 5)),
            api.discover(account, trending = true, media = MediaFilter.BOTH))
        assertEquals(listOf(TitleId(true, 3), TitleId(true, 4)),
            api.discover(account, trending = true, media = MediaFilter.MOVIES))
        assertEquals(listOf(TitleId(false, 6)),
            api.tracking(account, "watching", MediaFilter.BOTH))
        assertEquals(listOf(TitleId(true, 7)),
            api.tracking(account, "watched", MediaFilter.BOTH))
    }

    @Test fun listsKeepOwnAndFollowedIdentifiers() {
        val account = Account("app-key", "access", issuer = "wetrakr")
        val api = WeTrakrApi { request ->
            when (request.url.encodedPath) {
                "/sync/lists" -> 200 to """{"items":[{"id":11,"name":"Own"},{"id":12,"name":"Locked","locked":true}]}"""
                "/sync/lists/liked" -> 200 to """[{"id":21,"name":"Liked"}]"""
                "/sync/lists/followed" -> 200 to """[{"id":31,"name":"Followed"}]"""
                "/sync/lists/11/items" -> 200 to """{"items":[{"type":"movie","ids":{"tmdb":1}}]}"""
                "/lists/21/items/all" -> 200 to """[{"type":"show","ids":{"tmdb":2}}]"""
                else -> error(request.url.encodedPath)
            }
        }
        assertEquals(listOf("own/11"), api.lists(account).map { it.key })
        assertEquals(listOf("21"), api.lists(account, ListSection.LIKED).map { it.key })
        assertEquals(listOf("31"), api.lists(account, ListSection.FOLLOWED).map { it.key })
        assertEquals(listOf(TitleId(true, 1)), api.listItems(account, "own/11"))
        assertEquals(listOf(TitleId(false, 2)), api.listItems(account, "21"))
    }

    @Test fun mediaIdsAcceptNumericStringObjectAndDirectFields() {
        val rows = JSONArray("""[
            {"type":"movie","ids":{"tmdb":1}},
            {"type":"show","ids":{"tmdb":"2"}},
            {"type":"movie","ids":{"tmdb":{"id":3}}},
            {"type":"show","tmdb_id":"4"},
            {"type":"movie","ids":{}}
        ]""")
        assertEquals(listOf(TitleId(true, 1), TitleId(false, 2),
            TitleId(true, 3), TitleId(false, 4)), wetrakrMediaIds(rows))
        assertEquals(3, wetrakrTmdbId(JSONObject("""{"tmdb":{"id":"3"}}""")))
        assertEquals(0, wetrakrTmdbId(JSONObject("""{"tmdb":0}""")))
    }
}
