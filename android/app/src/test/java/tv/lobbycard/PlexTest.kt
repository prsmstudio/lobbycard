package tv.lobbycard

import org.junit.Assert.assertEquals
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
}
