package tv.lobbycard

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class CatalogTest {
    @Test fun familyRatingsAreConservative() {
        for (cert in listOf("G", "PG", "TV-Y", "TV-Y7", "TV-Y7-FV", "TV-G", "TV-PG", " pg ")) {
            assertTrue(cert, isFamilyRated(cert))
        }
        for (cert in listOf("PG-13", "R", "NC-17", "TV-14", "TV-MA", "", "NR")) {
            assertFalse(cert, isFamilyRated(cert))
        }
        assertFalse(isFamilyRated(null))
    }

    @Test fun unratedReleaseCardsRespectDatesAndCurrentListings() {
        val today = LocalDate.parse("2026-12-18")
        fun badges(date: String, showing: Boolean = false) = filmDetails(true,
            JSONObject().put("release_date", date).put("revenue", 12500000), null, today = today) { showing }.badges
        val upcoming = badges("2026-12-19")
        assertEquals(listOf("19 Dec 2026", "Tomorrow"), upcoming.map { it.value })
        assertEquals("As of 18 Dec 2026", upcoming.last().label)
        assertEquals(listOf("Now showing", "$12.5M"), badges("2026-12-17", true).map { it.value })
        assertTrue(badges("", true).isEmpty())
        assertTrue(badges("2000-10-10").isEmpty())
        val rated = JSONObject("""{"vote_average":8.2,"release_date":"2026-12-18"}""")
        assertEquals("tmdb", filmDetails(true, rated, null, today = today.plusDays(1)).badges.single().icon)
    }
    @Test fun trendingFiltersMissingArtworkAndUnreleased() {
        val items = JSONArray("""[
          {"media_type":"tv","id":1,"first_air_date":"2022-01-01","backdrop_path":"/a.jpg"},
          {"media_type":"movie","id":2,"release_date":"2030-01-01","backdrop_path":"/b.jpg"},
          {"media_type":"movie","id":3,"release_date":"2024-01-01","backdrop_path":null},
          {"media_type":"movie","id":4,"release_date":"2023-01-01","backdrop_path":"/c.jpg"}
        ]""")
        assertEquals(listOf(TitleId(false,1), TitleId(true,4)), trending(items, LocalDate.parse("2026-01-01")))
    }

    @Test fun seriesMetadata() {
        val film = filmDetails(false, JSONObject("""{"name":"Test","number_of_seasons":1,
          "vote_average":8.44,"images":{"logos":[{"file_path":"/c.png","iso_639_1":null},
          {"file_path":"/a.png","iso_639_1":"en"}]},"content_ratings":{"results":[
          {"iso_3166_1":"US","rating":"TV-MA"}]}}"""), null)
        assertEquals("1 Season", film.duration)
        assertEquals("/a.png", film.logo)
        assertEquals("TV-MA", film.certification)
        assertEquals("8.4", film.badges.single().value)
    }

    @Test fun movieUsesTmdbWhenNoDisplayableScoresAreAvailable() {
        val ratings = JSONArray("""[{"source":"trakt","votes":22,"value":82}]""")
        assertEquals(Badge("tmdb", "TMDB", "8.1"), badgeList(true, 8.1, ratings).single())
    }

    @Test fun movieBadges() {
        val badges = badgeList(true, 8.0, JSONArray("""[{"source":"imdb","votes":22,"value":8.2},
          {"source":"tomatoes","votes":12,"value":70},{"source":"tomatoesaudience","votes":10,"value":45}]"""))
        assertEquals(listOf("imdb", "rt2"), badges.map { it.icon })
        assertEquals("70% - 45%", badges.last().value)
    }
    @Test fun mediaIdsFilterByForcedTypeAndAllowUpcoming() {
        val items = JSONArray("""[
          {"id":1,"release_date":"2030-01-01","backdrop_path":"/a.jpg","media_type":"movie"},
          {"id":2,"first_air_date":"2020-01-01","backdrop_path":"/b.jpg","media_type":"tv"},
          {"id":3,"release_date":"2020-01-01","backdrop_path":"/c.jpg"}
        ]""")
        val today = LocalDate.parse("2026-01-01")
        assertEquals(listOf(TitleId(true, 3)), mediaIds(items, today, forcedMovie = true))
        assertEquals(listOf(TitleId(false, 2)), mediaIds(items, today, forcedMovie = false))
        assertEquals(listOf(TitleId(true, 1), TitleId(true, 3)),
            mediaIds(items, today, forcedMovie = true, allowUnreleased = true))
    }

}
