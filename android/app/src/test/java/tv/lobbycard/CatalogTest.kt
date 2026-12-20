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

    @Test fun unratedReleaseCardsRespectDatesAndSources() {
        val today = LocalDate.parse("2026-12-18")
        val upcoming = releaseBadges(Source.TRAKT_UPCOMING, "2026-12-19", 0, today)
        assertEquals(listOf("19 Dec 2026", "1 day left"), upcoming.map { it.value })
        assertEquals("As of 18 Dec 2026", upcoming.last().label)
        val cinema = releaseBadges(Source.TMDB_IN_CINEMAS, "2026-12-18", 12500000, today)
        assertEquals(listOf("Now showing", "18 Dec 2026", "$12.5M"), cinema.map { it.value })
        assertTrue(releaseBadges(Source.TMDB_IN_CINEMAS, "", 0, today).isEmpty())
        assertTrue(releaseBadges(Source.TRENDING, "2000-10-10", 0, today).isEmpty())
        val rated = JSONObject("""{"vote_average":8.2,"release_date":"2026-12-18"}""")
        assertEquals("tmdb", filmDetails(true, rated, null, Source.TMDB_IN_CINEMAS).badges.single().icon)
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

    @Test fun letterboxdRssReadsDistinctMovieIds() {
        val xml = """<feed><entry><tmdb:movieId>11</tmdb:movieId></entry>
            <entry><tmdb:movieId> 11 </tmdb:movieId></entry>
            <entry><tmdb:movieId>bad</tmdb:movieId></entry>
            <entry><tmdb:movieId>22</tmdb:movieId></entry></feed>"""
        assertEquals(listOf(TitleId(true, 11), TitleId(true, 22)), letterboxdMovieIds(xml))
    }

    @Test fun letterboxdHtmlItemsReadWatchlistAndListCards() {
        val html = """<html><body>
          <ul>
            <li class="poster-container"><div data-item-name="Nuisance Bear (2026)"
              data-item-slug="nuisance-bear-2026"></div></li>
            <li><div data-item-slug="the-human-condition-iii-a-soldiers-prayer"
              data-item-name="The Human Condition III: A Soldier&#039;s Prayer (1961)"></div></li>
            <li><div data-film-slug="dune-part-two" data-film-name="Dune: Part Two" data-film-year="2024"></div></li>
            <li><div data-item-link="/film/parasite-2019/" data-item-name="Parasite (2019)"></div></li>
          </ul></body></html>"""
        val items = letterboxdItems(html)
        assertEquals(listOf("nuisance-bear-2026", "the-human-condition-iii-a-soldiers-prayer",
            "dune-part-two", "parasite-2019"), items.map { it.slug })
        assertEquals("Nuisance Bear", items[0].title)
        assertEquals(2026, items[0].year)
        assertEquals("The Human Condition III: A Soldier's Prayer", items[1].title)
        assertEquals(1961, items[1].year)
        assertEquals(2024, items[2].year)
        assertEquals(2019, items[3].year)
        assertEquals(html, html)
        assertEquals(listOf(TitleId(true, 3)), listOf(TitleId(true, 3)))
    }

    @Test fun letterboxdRssListsExtractUserListsOnly() {
        val xml = """<feed>
          <item><title>Watch entry</title>
            <link>https://letterboxd.com/dave/film/dune/</link>
            <guid isPermaLink="false">letterboxd-watch-1</guid></item>
          <item><title>Oscars &amp; favorites</title>
            <link>https://letterboxd.com/Dave/list/oscars-2027/</link>
            <guid isPermaLink="false">letterboxd-list-1</guid></item>
          <item><title>Other member</title>
            <link>https://letterboxd.com/other/list/not-mine/</link>
            <guid isPermaLink="false">letterboxd-list-2</guid></item>
          <item><title>Duplicate</title>
            <link>https://letterboxd.com/dave/list/oscars-2027/</link>
            <guid isPermaLink="false">letterboxd-list-3</guid></item>
        </feed>"""
        assertEquals(listOf(LetterboxdListRef("Oscars & favorites", "dave/list/oscars-2027")),
            letterboxdUserLists(xml, "dave"))
    }

    @Test fun letterboxdListUrlsNormalizeAndRejectOtherPages() {
        assertEquals("official/list/top-50-underseen-horror-films",
            letterboxdListPath("https://letterboxd.com/official/list/top-50-underseen-horror-films/"))
        assertEquals("dave/list/oscars-2027",
            letterboxdListPath("letterboxd.com/Dave/list/oscars-2027/detail/"))
        assertEquals("dave/list/oscars-2027",
            letterboxdListPath("/dave/list/oscars-2027/"))
        assertEquals(null, letterboxdListPath("https://letterboxd.com/dave/film/dune/"))
        assertEquals(null, letterboxdListPath("https://example.com/dave/list/oscars/"))
        assertEquals(null, letterboxdListPath("https://boxd.it/abc123"))
        assertEquals(null, letterboxdListPath("dave/list/"))
        assertEquals(null, letterboxdListPath(""))
    }

    @Test fun letterboxdOfficialFeedExtractsListsOnly() {
        val xml = """<rss><channel>
          <item><title>Top 100 Fastest Films to One Million Watched</title>
            <link>https://letterboxd.com/official/list/top-100-fastest-films-to-one-million-watched/</link>
            <guid isPermaLink="false">letterboxd-list-84284042</guid></item>
          <item><title>Top 50 Underseen Horror &amp; Thrills</title>
            <link>https://letterboxd.com/official/list/top-50-underseen-horror-films/</link>
            <guid isPermaLink="false">letterboxd-list-49802773</guid></item>
          <item><title>Official Lists HQ Directory</title>
            <link>https://letterboxd.com/official/story/official-lists-hq-directory/</link>
            <guid isPermaLink="false">letterboxd-story-55776</guid></item>
          <item><title>Someone else's list</title>
            <link>https://letterboxd.com/dave/list/my-list/</link>
            <guid isPermaLink="false">letterboxd-list-1</guid></item>
          <item><title>Duplicate</title>
            <link>https://letterboxd.com/official/list/top-50-underseen-horror-films/</link>
            <guid isPermaLink="false">letterboxd-list-9</guid></item>
        </channel></rss>"""
        assertEquals(listOf(
            LetterboxdListRef("Top 100 Fastest Films to One Million Watched",
                "official/list/top-100-fastest-films-to-one-million-watched"),
            LetterboxdListRef("Top 50 Underseen Horror & Thrills",
                "official/list/top-50-underseen-horror-films")),
            letterboxdOfficialLists(xml))
    }

    @Test fun letterboxdListTitleReadsOgTitleAndCleansFallbacks() {
        val html = """<html><head>
          <meta property="og:title" content="Top 50 Underseen Horror Films">
          <title>&lrm;Top 50 Underseen Horror Films, a list of films by Official Lists &bull; Letterboxd</title>
          </head></html>"""
        assertEquals("Top 50 Underseen Horror Films", letterboxdListTitle(html, "fallback"))
        assertEquals("Cozy Autumn Movies", letterboxdListTitle(
            "<title>Cozy Autumn Movies, a list of films by dave &bull; Letterboxd</title>", "fallback"))
        assertEquals("My List", letterboxdListTitle("<html></html>", "my-list"))
    }

    @Test fun letterboxdListsPageExtractsMemberListsOnly() {
        val html = """<div class="list-summary">
          <h3><a href="/dave/list/oscars-2027/">Oscars 2027 <em>priority</em></a></h3>
          <a href="https://letterboxd.com/dave/list/sci-fi/">Sci-Fi &amp; Space</a>
          <a href="/other/list/not-mine/">Other member</a>
        </div>"""
        assertEquals(listOf(
            LetterboxdListRef("Oscars 2027 priority", "dave/list/oscars-2027"),
            LetterboxdListRef("Sci-Fi & Space", "dave/list/sci-fi")),
            letterboxdUserListsHtml(html, "dave"))
    }

}
