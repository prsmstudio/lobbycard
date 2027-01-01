package tv.lobbycard

import org.junit.Assert.assertEquals
import org.junit.Test

class LibraryPlannerTest {
    private fun movie(id: Int) = TitleId(true, id)
    private fun tv(id: Int) = TitleId(false, id)
    private fun entry(id: String, cap: Int = 10, enabled: Boolean = true,
                      filterSource: ListFilterSource = ListFilterSource.GLOBAL,
                      custom: LibraryFilters = LibraryFilters()) =
        LibraryEntry(Source.TMDB_LIST, LibraryList(id, id, MediaFilter.BOTH),
            MediaFilter.BOTH, enabled, cap, filterSource, custom)

    private fun factsFor(id: Int, country: String, genre: String): TitleFacts =
        TitleFacts(originCountries = setOf(country), genres = setOf(genre))

    @Test fun globalAndCustomFiltersUseDifferentRules() {
        val global = LibraryFilters(includeCountries = setOf("KR"), includeGenres = setOf("romance"))
        val custom = LibraryFilters(includeCountries = setOf("JP"), includeGenres = setOf("romance"))
        val plan = planLibrary(
            listOf(
                LibraryCandidateList(entry("global-list", cap = 5),
                    listOf(movie(1), movie(2), movie(3))),
                LibraryCandidateList(entry("custom-list", cap = 5, filterSource = ListFilterSource.CUSTOM,
                    custom = custom), listOf(movie(4), movie(5)))
            ),
            global, maxTitles = 10
        ) { id ->
            when (id.id) {
                1 -> factsFor(1, "KR", "romance")
                2 -> factsFor(2, "JP", "romance")
                3 -> factsFor(3, "KR", "comedy")
                4 -> factsFor(4, "KR", "romance")
                5 -> factsFor(5, "JP", "romance")
                else -> error("Unexpected title")
            }
        }
        assertEquals(listOf(1, 5), plan.titles.map { it.id })
        assertEquals(3, plan.excluded)
        assertEquals(0, plan.missingMetadata)
        assertEquals(mapOf("TMDB_LIST|global-list" to 1, "TMDB_LIST|custom-list" to 1), plan.contributed)
        assertEquals(LibraryListReport(selected = 1, excluded = 2), plan.reports["TMDB_LIST|global-list"])
        assertEquals(LibraryListReport(selected = 1, excluded = 1), plan.reports["TMDB_LIST|custom-list"])
    }

    @Test fun missingMetadataIsCountedSeparatelyAndDoesNotConsumeTheCap() {
        val filters = LibraryFilters(includeCountries = setOf("KR"))
        val plan = planLibrary(
            listOf(LibraryCandidateList(entry("a", cap = 1), listOf(movie(1), movie(2), movie(3)))),
            filters, maxTitles = 10
        ) { id ->
            when (id.id) {
                1 -> TitleFacts(originCountries = null)
                2 -> TitleFacts(originCountries = setOf("PH"))
                else -> TitleFacts(originCountries = setOf("KR"))
            }
        }
        assertEquals(listOf(3), plan.titles.map { it.id })
        assertEquals(1, plan.missingMetadata)
        assertEquals(1, plan.excluded)
        assertEquals(1, plan.contributed["TMDB_LIST|a"])
        assertEquals(LibraryListReport(selected = 1, excluded = 1, missingMetadata = 1),
            plan.reports["TMDB_LIST|a"])
    }

    @Test fun limitsApplyAcrossDuplicatesAndDisabledEntries() {
        val plan = planLibrary(
            listOf(
                LibraryCandidateList(entry("a", cap = 2), listOf(movie(1), movie(2))),
                LibraryCandidateList(entry("b", cap = 1), listOf(movie(1), movie(3), movie(4))),
                LibraryCandidateList(entry("off", enabled = false, cap = 10), listOf(movie(99)))
            ),
            LibraryFilters(), maxTitles = 10
        ) { TitleFacts() }
        assertEquals(listOf(1, 3, 2), plan.titles.map { it.id })
        assertEquals(3, plan.contributed.values.sum())
        assertEquals(null, plan.contributed["TMDB_LIST|off"])
    }

    @Test fun maxTitlesStopsAFairlyFilledPoolWithoutInspectingTheRest() {
        val inspected = mutableListOf<Int>()
        val plan = planLibrary(
            listOf(
                LibraryCandidateList(entry("a", cap = 10), (1..5).map(::movie)),
                LibraryCandidateList(entry("b", cap = 10), (101..105).map(::movie))
            ),
            LibraryFilters(includeCountries = setOf("KR")), maxTitles = 4
        ) { title ->
            inspected += title.id
            TitleFacts(originCountries = setOf("KR"))
        }
        assertEquals(listOf(1, 101, 2, 102), plan.titles.map { it.id })
        assertEquals(listOf(1, 101, 2, 102), inspected)
        assertEquals(0, plan.excluded + plan.missingMetadata)
    }

    @Test fun inactiveFiltersDoNotRequestMetadata() {
        val plan = planLibrary(
            listOf(LibraryCandidateList(entry("a", cap = 3), listOf(movie(1), movie(2)))),
            LibraryFilters(), maxTitles = 10
        ) { error("Metadata should not be fetched without active filters") }
        assertEquals(listOf(1, 2), plan.titles.map { it.id })
    }

    @Test fun certificationCountryIsSharedAcrossListsAndReportsMissingRatings() {
        val filters = LibraryFilters(includeCertifications = setOf("14A"))
        val facts = TitleFacts(certifications = mapOf("CA" to "14A", "US" to "PG-13"))
        val list = listOf(LibraryCandidateList(entry("a", cap = 3), listOf(movie(1), movie(2))))
        val canada = planLibrary(list, filters, maxTitles = 10, certificationCountry = "CA") { facts }
        assertEquals(listOf(1, 2), canada.titles.map { it.id })
        assertEquals(LibraryListReport(selected = 2), canada.reports["TMDB_LIST|a"])

        val us = planLibrary(list, filters, maxTitles = 10, certificationCountry = "US") { facts }
        assertEquals(emptyList<TitleId>(), us.titles)
        assertEquals(LibraryListReport(selected = 0, excluded = 2), us.reports["TMDB_LIST|a"])
    }

    @Test fun emptyEnabledLibraryProducesNothing() {
        val plan = planLibrary(
            listOf(LibraryCandidateList(entry("off", enabled = false), listOf(movie(1)))),
            LibraryFilters(), maxTitles = 100
        ) { error("Should not inspect a disabled list") }
        assertEquals(emptyList<TitleId>(), plan.titles)
        assertEquals(0, plan.contributed.size)
    }
}
