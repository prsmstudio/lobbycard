package tv.lobbycard

import java.time.LocalDate

/**
 * Metadata needed by the global and per-list filters.
 * A null field means the value is unknown; a non-null empty collection means it is known to be empty.
 */
internal data class TitleFacts(
    val originalLanguage: String? = null,
    val originCountries: Set<String>? = null,
    val genres: Set<String>? = null,
    val releaseDate: LocalDate? = null,
    val tmdbRating: Double? = null,
    val tmdbVotes: Int? = null,
    val popularity: Double? = null,
    val certifications: Map<String, String>? = null
) {
    companion object
}

internal enum class FilterOutcome { PASS, EXCLUDED, MISSING_METADATA }

/** Language and genre values are lower-case; country and certification values are upper-case. */
internal data class LibraryFilters(
    val includeLanguages: Set<String> = emptySet(),
    val excludeLanguages: Set<String> = emptySet(),
    val includeCountries: Set<String> = emptySet(),
    val excludeCountries: Set<String> = emptySet(),
    val includeGenres: Set<String> = emptySet(),
    val excludeGenres: Set<String> = emptySet(),
    val releaseFrom: LocalDate? = null,
    val releaseThrough: LocalDate? = null,
    val minRating: Double? = null,
    val minVotes: Int? = null,
    val minPopularity: Double? = null,
    val includeCertifications: Set<String> = emptySet(),
    val excludeCertifications: Set<String> = emptySet()
) {
    companion object {}

    init {
        require(releaseFrom == null || releaseThrough == null || !releaseFrom.isAfter(releaseThrough)) {
            "The start date must be before the end date."
        }
        require(minRating == null || minRating in 0.0..10.0) { "Rating must be between 0 and 10." }
        require(minVotes == null || minVotes >= 0) { "Vote count cannot be negative." }
        require(minPopularity == null || minPopularity >= 0.0) { "Popularity cannot be negative." }
        setOf(includeLanguages, excludeLanguages, includeCountries, excludeCountries, includeGenres,
            excludeGenres, includeCertifications, excludeCertifications).forEach { values ->
            require(values.all { it.isNotBlank() }) { "Filter values cannot be blank." }
        }
    }

    private val languageActive get() = includeLanguages.isNotEmpty() || excludeLanguages.isNotEmpty()
    private val countryActive get() = includeCountries.isNotEmpty() || excludeCountries.isNotEmpty()
    private val genreActive get() = includeGenres.isNotEmpty() || excludeGenres.isNotEmpty()
    private val dateActive get() = releaseFrom != null || releaseThrough != null
    private val certificationActive get() =
        includeCertifications.isNotEmpty() || excludeCertifications.isNotEmpty()

    /** True when at least one rule is set, so metadata has to be inspected. */
    val isActive get() = languageActive || countryActive || genreActive || dateActive ||
        minRating != null || minVotes != null || minPopularity != null || certificationActive

    /** Number of filter categories currently set, for plain-language summaries. */
    val ruleCount get() = listOf(languageActive, countryActive, genreActive, dateActive,
        minRating != null, minVotes != null, minPopularity != null, certificationActive).count { it }

    /**
     * A known failure wins over missing metadata, so a title is only reported as skipped for missing
     * metadata when no active rule has already excluded it.
     */
    fun evaluate(facts: TitleFacts, certificationCountry: String = "US"): FilterOutcome {
        require(certificationCountry.matches(Regex("[A-Z]{2}"))) { "Choose a certification country." }
        var missing = false

        if (languageActive) {
            val language = facts.originalLanguage
            if (language == null) missing = true
            else if (language in excludeLanguages) return FilterOutcome.EXCLUDED
            else if (includeLanguages.isNotEmpty() && language !in includeLanguages) {
                return FilterOutcome.EXCLUDED
            }
        }

        if (countryActive) {
            val countries = facts.originCountries
            if (countries == null) missing = true
            else if (countries.any { it in excludeCountries }) return FilterOutcome.EXCLUDED
            else if (includeCountries.isNotEmpty() && countries.none { it in includeCountries }) {
                return FilterOutcome.EXCLUDED
            }
        }

        if (genreActive) {
            val genres = facts.genres
            if (genres == null) missing = true
            else if (genres.any { it in excludeGenres }) return FilterOutcome.EXCLUDED
            else if (includeGenres.isNotEmpty() && genres.none { it in includeGenres }) {
                return FilterOutcome.EXCLUDED
            }
        }

        if (dateActive) {
            val date = facts.releaseDate
            if (date == null) missing = true
            else if (releaseFrom != null && date.isBefore(releaseFrom)) return FilterOutcome.EXCLUDED
            else if (releaseThrough != null && date.isAfter(releaseThrough)) return FilterOutcome.EXCLUDED
        }

        if (minRating != null) {
            val rating = facts.tmdbRating
            if (rating == null) missing = true
            else if (rating < minRating) return FilterOutcome.EXCLUDED
        }

        if (minVotes != null) {
            val votes = facts.tmdbVotes
            if (votes == null) missing = true
            else if (votes < minVotes) return FilterOutcome.EXCLUDED
        }

        if (minPopularity != null) {
            val popularity = facts.popularity
            if (popularity == null) missing = true
            else if (popularity < minPopularity) return FilterOutcome.EXCLUDED
        }

        if (certificationActive) {
            val certification = facts.certifications?.get(certificationCountry)
            if (certification == null) missing = true
            else if (certification in excludeCertifications) return FilterOutcome.EXCLUDED
            else if (includeCertifications.isNotEmpty() && certification !in includeCertifications) {
                return FilterOutcome.EXCLUDED
            }
        }

        return if (missing) FilterOutcome.MISSING_METADATA else FilterOutcome.PASS
    }
}

/** One enabled list and the eligible titles it offers, in the provider's preferred order. */
internal data class LibraryListPlan(
    val key: String,
    val titleCap: Int,
    val candidates: List<TitleId>
) {
    init {
        require(titleCap >= 0) { "A list's title cap cannot be negative." }
    }
}

/**
 * Builds one rotation order from enabled lists. Lists take turns contributing distinct titles until
 * every list is exhausted or reaches its cap. A duplicate in a later list does not use that list's cap.
 */
internal fun mixLibrary(plans: List<LibraryListPlan>): List<TitleId> {
    require(plans.distinctBy { it.key }.size == plans.size) { "Each list can be enabled only once." }
    val cursors = IntArray(plans.size)
    val taken = IntArray(plans.size)
    val selected = LinkedHashMap<Pair<Boolean, Int>, TitleId>()
    var progress = true
    while (progress) {
        progress = false
        for (i in plans.indices) {
            val plan = plans[i]
            if (taken[i] >= plan.titleCap) continue
            while (cursors[i] < plan.candidates.size) {
                val candidate = plan.candidates[cursors[i]++]
                val identity = candidate.movie to candidate.id
                if (identity in selected) continue
                selected[identity] = candidate
                taken[i]++
                progress = true
                break
            }
        }
    }
    return selected.values.toList()
}
