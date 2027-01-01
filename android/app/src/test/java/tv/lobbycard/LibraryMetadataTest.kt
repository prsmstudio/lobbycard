package tv.lobbycard

import java.time.LocalDate
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryMetadataTest {
    @Test fun tvRomanceMatchesThroughItsKeyword() {
        val facts = tmdbTitleFacts(false, JSONObject("""
            {
              "original_language":"ko",
              "origin_country":["KR"],
              "genres":[{"id":18,"name":"Drama"}],
              "keywords":{"results":[{"id":9840,"name":"romance"}]},
              "first_air_date":"2024-02-14",
              "vote_average":8.2,
              "vote_count":1200,
              "popularity":55.4,
              "content_ratings":{"results":[{"iso_3166_1":"US","rating":"TV-14"}]}
            }
        """))
        assertEquals("ko", facts.originalLanguage)
        assertEquals(setOf("KR"), facts.originCountries)
        assertEquals(setOf("drama", "romance"), facts.genres)
        assertEquals(LocalDate.of(2024, 2, 14), facts.releaseDate)
        assertEquals(8.2, facts.tmdbRating!!, 0.0001)
        assertEquals(1200, facts.tmdbVotes)
        assertEquals("TV-14", facts.certifications?.get("US"))

        val filters = LibraryFilters(
            includeLanguages = setOf("ko", "ja"),
            includeCountries = setOf("KR", "JP"),
            includeGenres = setOf("romance")
        )
        assertEquals(FilterOutcome.PASS, filters.evaluate(facts))
    }

    @Test fun movieOriginAndCertificationComeFromTmdbDetailFields() {
        val facts = tmdbTitleFacts(true, JSONObject("""
            {
              "original_language":"ja",
              "production_countries":[{"iso_3166_1":"JP","name":"Japan"}],
              "genres":[{"id":10749,"name":"Romance"},{"id":18,"name":"Drama"}],
              "keywords":{"keywords":[{"id":1000,"name":"something else"}]},
              "release_date":"2021-07-01",
              "vote_average":7.4,
              "vote_count":800,
              "popularity":22.1,
              "release_dates":{"results":[
                {"iso_3166_1":"US","release_dates":[{"certification":""},{"certification":"PG-13"}]},
                {"iso_3166_1":"GB","release_dates":[{"certification":"12A"}]}
              ]}
            }
        """))
        assertEquals(setOf("JP"), facts.originCountries)
        assertEquals(setOf("drama", "romance"), facts.genres)
        assertEquals(mapOf("US" to "PG-13", "GB" to "12A"), facts.certifications)
        assertEquals(FilterOutcome.PASS, LibraryFilters(
            includeCountries = setOf("JP"),
            includeGenres = setOf("romance"),
            includeCertifications = setOf("12A")
        ).evaluate(facts, "GB"))
    }

    @Test fun compositeTvGenresMapToEachFilterCategory() {
        val facts = tmdbTitleFacts(false, JSONObject("""
            {
              "genres":[{"id":10765,"name":"Sci-Fi & Fantasy"},{"id":10759,"name":"Action & Adventure"}],
              "keywords":{"results":[]}
            }
        """))
        assertEquals(setOf("action", "adventure", "fantasy", "science-fiction"), facts.genres)
        assertEquals(setOf("romance"), libraryGenreKeys(false, emptySet(), setOf(9840)))
        assertTrue(libraryGenreKeys(false, setOf(10765), emptySet()).contains("science-fiction"))
    }

    @Test fun factsCodecKeepsUnknownSeparateFromKnownEmpty() {
        val facts = TitleFacts(
            originalLanguage = "ko",
            originCountries = emptySet(),
            genres = setOf("drama", "romance"),
            releaseDate = LocalDate.of(2024, 2, 14),
            tmdbRating = 8.2,
            tmdbVotes = 1200,
            popularity = 55.4,
            certifications = mapOf("US" to "TV-14")
        )
        assertEquals(facts, TitleFacts.read(facts.json()))
        assertEquals(TitleFacts(), TitleFacts.read(TitleFacts().json()))
    }

    @Test fun factsCachePersistsAndExpiresEntries() {
        val file = java.nio.file.Files.createTempFile("lobby-facts", ".json").toFile()
        try {
            var clock = 1_000L
            val facts = TitleFacts(originCountries = setOf("KR"), genres = setOf("romance"))
            val first = LibraryFactsCache(file, ttlMs = 100L) { clock }
            first.put("tv/10", facts)
            first.save()

            clock = 1_050L
            val second = LibraryFactsCache(file, ttlMs = 100L) { clock }
            assertEquals(facts, second.get("tv/10"))
            clock = 1_200L
            assertNull(second.get("tv/10"))

            file.writeText("{broken")
            val third = LibraryFactsCache(file, ttlMs = 100L) { clock }
            assertNull(third.get("tv/10"))
        } finally {
            file.delete()
        }
    }

    @Test fun absentMetadataStaysUnknownInsteadOfBecomingAnEmptyValue() {
        val facts = tmdbTitleFacts(true, JSONObject("{}"))
        assertNull(facts.originalLanguage)
        assertNull(facts.originCountries)
        assertNull(facts.genres)
        assertNull(facts.releaseDate)
        assertNull(facts.tmdbRating)
        assertNull(facts.tmdbVotes)
        assertNull(facts.popularity)
        assertNull(facts.certifications)
        assertEquals(FilterOutcome.MISSING_METADATA, LibraryFilters(minVotes = 100).evaluate(facts))
        assertEquals(FilterOutcome.PASS, LibraryFilters().evaluate(facts))

        val noRating = tmdbTitleFacts(false, JSONObject("""
            {"content_ratings":{"results":[{"iso_3166_1":"US","rating":""}]}}
        """))
        assertEquals(emptyMap<String, String>(), noRating.certifications)
    }
}
