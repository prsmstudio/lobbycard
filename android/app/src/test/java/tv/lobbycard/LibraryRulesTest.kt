package tv.lobbycard

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class LibraryRulesTest {
    private fun movie(id: Int, action: String? = null) = TitleId(true, id, action)

    @Test fun globalIncludeFiltersNeedEveryActiveCategory() {
        val filters = LibraryFilters(
            includeCountries = setOf("KR", "JP"),
            includeGenres = setOf("romance")
        )
        assertEquals(FilterOutcome.PASS, filters.evaluate(TitleFacts(
            originCountries = setOf("JP"), genres = setOf("romance", "drama"))))
        assertEquals(FilterOutcome.EXCLUDED, filters.evaluate(TitleFacts(
            originCountries = setOf("JP"), genres = setOf("comedy"))))
        assertEquals(FilterOutcome.EXCLUDED, filters.evaluate(TitleFacts(
            originCountries = setOf("PH"), genres = setOf("romance"))))
    }

    @Test fun excludedCountryWinsAndExcludeWinsOverInclude() {
        val excluded = LibraryFilters(excludeCountries = setOf("PH"))
        assertEquals(FilterOutcome.EXCLUDED, excluded.evaluate(TitleFacts(
            originCountries = setOf("PH"))))

        val both = LibraryFilters(
            includeCountries = setOf("PH", "KR"),
            excludeCountries = setOf("PH")
        )
        assertEquals(FilterOutcome.EXCLUDED, both.evaluate(TitleFacts(
            originCountries = setOf("PH", "KR"))))
    }

    @Test fun missingMetadataForAnActiveFilterExcludesTheTitle() {
        val filters = LibraryFilters(
            includeLanguages = setOf("ko", "ja"),
            includeGenres = setOf("romance"),
            includeCertifications = setOf("15")
        )
        assertEquals(FilterOutcome.MISSING_METADATA, filters.evaluate(TitleFacts(
            originalLanguage = "ko", genres = setOf("romance"), certifications = emptyMap())))
        assertEquals(FilterOutcome.PASS, filters.evaluate(TitleFacts(
            originalLanguage = "ko", genres = setOf("romance"), certifications = mapOf("US" to "15"))))

        val onlyCountry = LibraryFilters(includeCountries = setOf("KR"))
        assertEquals(FilterOutcome.MISSING_METADATA, onlyCountry.evaluate(TitleFacts()))
    }

    @Test fun inactiveFiltersIgnoreMissingMetadata() {
        val filters = LibraryFilters(includeCountries = setOf("KR"))
        assertEquals(FilterOutcome.PASS, filters.evaluate(TitleFacts(
            originCountries = setOf("KR"), originalLanguage = null, genres = null,
            releaseDate = null, tmdbRating = null, tmdbVotes = null, popularity = null,
            certifications = null)))
        assertEquals(FilterOutcome.PASS, LibraryFilters().evaluate(TitleFacts()))
    }

    @Test fun aKnownExclusionIsNotCountedAsMissingMetadata() {
        val filters = LibraryFilters(
            includeCountries = setOf("KR"),
            excludeGenres = setOf("horror"),
            minRating = 7.0
        )
        assertEquals(FilterOutcome.EXCLUDED, filters.evaluate(TitleFacts(
            originCountries = setOf("KR"), genres = setOf("horror"), tmdbRating = 8.0)))
        assertEquals(FilterOutcome.MISSING_METADATA, filters.evaluate(TitleFacts(
            originCountries = setOf("KR"), genres = setOf("drama"), tmdbRating = null)))
    }

    @Test fun numericAndDateFiltersUseMinimumsAndInclusiveBounds() {
        val filters = LibraryFilters(
            releaseFrom = LocalDate.of(2020, 1, 1),
            releaseThrough = LocalDate.of(2024, 12, 31),
            minRating = 7.0,
            minVotes = 500,
            minPopularity = 10.0
        )
        val passing = TitleFacts(
            releaseDate = LocalDate.of(2020, 1, 1), tmdbRating = 7.0,
            tmdbVotes = 500, popularity = 10.0)
        assertEquals(FilterOutcome.PASS, filters.evaluate(passing))
        assertEquals(FilterOutcome.EXCLUDED, filters.evaluate(passing.copy(
            releaseDate = LocalDate.of(2025, 1, 1))))
        assertEquals(FilterOutcome.EXCLUDED, filters.evaluate(passing.copy(tmdbRating = 6.9)))
        assertEquals(FilterOutcome.EXCLUDED, filters.evaluate(passing.copy(tmdbVotes = 499)))
        assertEquals(FilterOutcome.EXCLUDED, filters.evaluate(passing.copy(popularity = 9.9)))
    }

    @Test fun certificationUsesTheChosenCountryOnly() {
        val filters = LibraryFilters(includeCertifications = setOf("14A"))
        assertEquals(FilterOutcome.MISSING_METADATA, filters.evaluate(TitleFacts(
            certifications = mapOf("US" to "PG-13")), "CA"))
        assertEquals(FilterOutcome.PASS, filters.evaluate(TitleFacts(
            certifications = mapOf("CA" to "14A", "US" to "PG-13")), "CA"))
        assertEquals(FilterOutcome.EXCLUDED, filters.evaluate(TitleFacts(
            certifications = mapOf("CA" to "18A")), "CA"))
    }

    @Test fun filtersRejectInvalidRanges() {
        assertThrows(IllegalArgumentException::class.java) {
            LibraryFilters(releaseFrom = LocalDate.of(2024, 1, 2), releaseThrough = LocalDate.of(2024, 1, 1))
        }
        assertThrows(IllegalArgumentException::class.java) { LibraryFilters(minRating = 11.0) }
        assertThrows(IllegalArgumentException::class.java) {
            LibraryFilters(includeCertifications = setOf("PG")).evaluate(TitleFacts(), "USA")
        }
        assertThrows(IllegalArgumentException::class.java) {
            LibraryState(emptyList(), certificationCountry = "USA")
        }
    }

    @Test fun listsTakeTurnsInsteadOfLettingOneListFillEverything() {
        val a = LibraryListPlan("a", 20, (1..20).map { movie(it) })
        val b = LibraryListPlan("b", 1, listOf(movie(101)))
        val mixed = mixLibrary(listOf(a, b))
        assertEquals(listOf(1, 101, 2, 3, 4), mixed.take(5).map { it.id })
        assertEquals(21, mixed.size)
    }

    @Test fun duplicateTitleUsesNoSpaceInTheLaterListsCap() {
        val a = LibraryListPlan("a", 2, listOf(movie(1), movie(2)))
        val b = LibraryListPlan("b", 1, listOf(movie(1), movie(3)))
        assertEquals(listOf(1, 3, 2), mixLibrary(listOf(a, b)).map { it.id })
    }

    @Test fun firstOccurrenceKeepsItsActionAndDisabledOrCappedListsContributeNothing() {
        val a = LibraryListPlan("a", 1, listOf(TitleId(true, 1, "jellyfin://items/a")))
        val b = LibraryListPlan("b", 1, listOf(TitleId(true, 1, "jellyfin://items/b"), movie(2)))
        val result = mixLibrary(listOf(a, b))
        assertEquals(listOf(1, 2), result.map { it.id })
        assertEquals("jellyfin://items/a", result.first().action)

        assertEquals(emptyList<TitleId>(), mixLibrary(listOf(
            LibraryListPlan("zero", 0, listOf(movie(1))),
            LibraryListPlan("empty", 5, emptyList())
        )))
    }

    @Test fun theSameListCannotBeEnabledTwice() {
        assertThrows(IllegalArgumentException::class.java) {
            mixLibrary(listOf(
                LibraryListPlan("same", 1, listOf(movie(1))),
                LibraryListPlan("same", 1, listOf(movie(2)))
            ))
        }
    }
}
