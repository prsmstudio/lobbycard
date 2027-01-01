package tv.lobbycard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class PlexTest {
    @Test fun parsesMovieAndShowTmdbGuidsAndSkipsEpisodes() {
        val xml = """<?xml version="1.0" encoding="UTF-8"?>
            <MediaContainer size="4">
              <Video type="movie" guid="plex://movie/abc">
                <Guid id="tmdb://12"/>
              </Video>
              <Directory type="show" guid="plex://show/def">
                <Guid id="themoviedb://34"/>
              </Directory>
              <Video type="episode" guid="plex://episode/ghi">
                <Guid id="tmdb://99"/>
              </Video>
              <Video type="movie" guid="tmdb://56"/>
            </MediaContainer>"""
        assertEquals(listOf(TitleId(true, 12), TitleId(false, 34), TitleId(true, 56)),
            parsePlexItems(xml))
    }

    @Test fun pairsWithPlexAndPreservesTheAccountWhenOtherSettingsChange() {
        var polls = 0
        val api = Plex { request ->
            assertEquals("device-id", request.header("X-Plex-Client-Identifier"))
            when (request.url.encodedPath) {
                "/api/v2/pins" -> {
                    assertEquals("POST", request.method)
                    """{"id":12,"code":"TV+1"}"""
                }
                "/api/v2/pins/12" -> {
                    assertEquals("TV+1", request.url.queryParameter("code"))
                    if (polls++ == 0) """{"authToken":null}""" else """{"authToken":"test-session"}"""
                }
                "/api/v2/resources" -> {
                    assertEquals("test-session", request.header("X-Plex-Token"))
                    """[{"provides":"server","owned":true,"name":"Test server","clientIdentifier":"server-id",
                        "connections":[{"uri":"https://plex.example.org/","local":true}]}]"""
                }
                else -> error("Unexpected Plex request")
            }
        }
        val pin = api.startPin("device-id")
        assertNull(api.pollPin("device-id", pin))
        val token = requireNotNull(api.pollPin("device-id", pin))
        val account = api.account("device-id", token)
        assertEquals("https://plex.example.org", account.client)
        val keys = requireNotNull(Credentials("sample", "").replace("Plex", account))
        assertSame(account, keys.withRatings("ratings").account("Plex"))
        assertNull(keys.replace("Plex", null)?.account("Plex"))
    }
}
