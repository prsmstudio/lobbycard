package tv.lobbycard

internal data class LibraryCandidateList(val entry: LibraryEntry, val candidates: List<TitleId>)

/** Fetch enough candidates for filters to skip some without exhausting a list too early. */
internal fun candidateFetchCount(titleCap: Int): Int = (titleCap * 4).coerceIn(40, 100)

internal data class LibraryListReport(
    val selected: Int = 0,
    val excluded: Int = 0,
    val missingMetadata: Int = 0
)

internal data class LibraryPlan(
    val titles: List<TitleId>,
    val excluded: Int,
    val missingMetadata: Int,
    val contributed: Map<String, Int>,
    val reports: Map<String, LibraryListReport> = emptyMap()
)

/**
 * Filters and mixes enabled lists in one pass. Facts are requested only for candidates actually
 * inspected, and scanning stops when every list reaches its cap, is exhausted, or [maxTitles] is met.
 */
internal fun planLibrary(
    lists: List<LibraryCandidateList>,
    globalFilters: LibraryFilters,
    maxTitles: Int,
    certificationCountry: String = "US",
    facts: (TitleId) -> TitleFacts
): LibraryPlan {
    require(maxTitles >= 0) { "The title limit cannot be negative." }
    require(lists.distinctBy { it.entry.id }.size == lists.size) { "A list can be planned only once." }
    val plans = lists.filter { it.entry.enabled }
    val cursors = IntArray(plans.size)
    val taken = IntArray(plans.size)
    val exhausted = BooleanArray(plans.size)
    val excludedByList = IntArray(plans.size)
    val missingByList = IntArray(plans.size)
    val selected = LinkedHashMap<Pair<Boolean, Int>, TitleId>()
    val contributed = linkedMapOf<String, Int>()
    var excluded = 0
    var missing = 0

    fun nextEligible(index: Int): TitleId? {
        val current = plans[index]
        val filters = current.entry.filters(globalFilters)
        while (cursors[index] < current.candidates.size) {
            val candidate = current.candidates[cursors[index]++]
            if (selected.containsKey(candidate.movie to candidate.id)) continue
            val outcome = if (filters.isActive)
                filters.evaluate(facts(candidate), certificationCountry) else FilterOutcome.PASS
            when (outcome) {
                FilterOutcome.PASS -> return candidate
                FilterOutcome.EXCLUDED -> {
                    excluded++
                    excludedByList[index]++
                }
                FilterOutcome.MISSING_METADATA -> {
                    missing++
                    missingByList[index]++
                }
            }
        }
        exhausted[index] = true
        return null
    }

    var progress = true
    while (progress && selected.size < maxTitles) {
        progress = false
        for (i in plans.indices) {
            if (selected.size >= maxTitles) break
            if (exhausted[i] || taken[i] >= plans[i].entry.titleCap) continue
            val candidate = nextEligible(i) ?: continue
            selected[candidate.movie to candidate.id] = candidate
            taken[i]++
            val id = plans[i].entry.id
            contributed[id] = (contributed[id] ?: 0) + 1
            progress = true
        }
    }

    val reports = plans.indices.associate { i ->
        plans[i].entry.id to LibraryListReport(taken[i], excludedByList[i], missingByList[i])
    }
    return LibraryPlan(selected.values.toList(), excluded, missing, contributed, reports)
}

/** Last generation results per Library entry, shown in list details. */
internal object LibraryReportStore {
    const val KEY = "library_report_v2"

    fun read(prefs: android.content.SharedPreferences): Map<String, LibraryListReport> = runCatching {
        val root = org.json.JSONObject(prefs.getString(KEY, null) ?: return emptyMap())
        root.keys().asSequence().associateWith { key ->
            val row = root.optJSONObject(key) ?: org.json.JSONObject()
            LibraryListReport(
                selected = row.optInt("selected", 0),
                excluded = row.optInt("excluded", 0),
                missingMetadata = row.optInt("missingMetadata", 0)
            )
        }
    }.getOrDefault(emptyMap())

    fun save(prefs: android.content.SharedPreferences, reports: Map<String, LibraryListReport>) {
        val root = org.json.JSONObject()
        reports.forEach { (key, report) ->
            root.put(key, org.json.JSONObject()
                .put("selected", report.selected)
                .put("excluded", report.excluded)
                .put("missingMetadata", report.missingMetadata))
        }
        prefs.edit().putString(KEY, root.toString()).apply()
    }
}
