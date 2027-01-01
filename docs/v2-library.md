# Lobbycard v2 — Library, mixed rotation and filters

This is the behaviour contract for the v2 work. It describes what the feature must do, not the final screen layout or storage format.

## Scope

- A Library screen that manages saved lists from every provider in one place.
- Lists can be added, refreshed, enabled, disabled, edited and deleted.
- Every enabled list feeds one shuffled wallpaper rotation.
- Global filters apply across the whole Library.
- A single list can use the global filters or replace them with its own filters.
- Selection and filters run in the Android app before titles are rendered. This uses the same path in Standalone and Server mode: the TV fetches lists, chooses titles, then either renders locally or sends the final paths to the server. No server API change or server upgrade is required.

Not part of v2: per-list rotation schedules, smart rules, a different generation limit, provider-specific filter screens, or changes to the server dashboard's own configured sources.

## Confirmed decisions

### Upgrade from 1.7.2

Only the list currently selected for generation starts enabled. Every other saved list stays saved and disabled. The first v2 generation therefore matches what 1.7.2 would have produced.

### Library entries

Built-in feeds such as TMDB Trending and custom lists from every provider are the same kind of Library entry. Any entry can be enabled, disabled and mixed. Only the active source and previously saved custom lists are created during migration; other built-in feeds are added from Library when wanted.

A new entry's title cap defaults to the current rotation batch size, clamped to 1–100.

### Mixing enabled lists

- Enabled lists contribute to one pool. Disabled lists contribute nothing and remain saved.
- A title appears once even when several lists contain it. A duplicate does not consume another list's title cap.
- Each list's "Number of titles" is a cap on how many distinct titles it may contribute, not a quota.
- Lists take turns contributing eligible titles so a large list cannot crowd out the others. A list that is exhausted or reaches its cap is skipped.
- The combined rotation is shuffled after selection.
- The existing 100-wallpaper generation limit is unchanged. Filling stops at that limit, not at the sum of every list's cap.
- If no list is enabled, generation does not run and the Library shows an empty state with the action to enable one.

### Applying changes

Changes are saved immediately and apply at the next generation. They do not start generation automatically and do not replace wallpapers that already exist.

### Filters

Genre matching may use TMDB genres plus topic keywords where TMDB does not label a category for both movies and TV (for example, TV has no Romance genre), so one selected category works across mixed media.

Global filters apply to every list that uses them. A list uses global filters by default; switching it to custom filters replaces the global rule set for that list only.

Each filter can be left empty. For categorical fields, empty include means any value. Exclude always wins over include.

| Field | Rule |
| --- | --- |
| Original language | Include and exclude sets of ISO language codes |
| Country of origin | Include and exclude sets of ISO country codes |
| Release date | From and through dates; movie release date or TV first-air date |
| TMDB rating | Minimum rating from 0 to 10 |
| TMDB vote count | Minimum number of votes |
| Genre | Include and exclude sets |
| Certification | One chosen certification country, default US; include and exclude movie certifications or TV content ratings from that country |
| Popularity | Minimum TMDB popularity |

Rating and vote count always come from TMDB, regardless of the provider that supplied the list. Certifications use one saved country rather than the device region.

A title that lacks metadata required by an active filter does not pass. The list reports how many titles were skipped because metadata was missing.

## Required examples

These become tests before the UI is built.

### Migration

- A 1.7.2 install has one active list and three other saved lists. After upgrading, the active list is enabled and the other three are saved but disabled.

### Mixing

- Three lists are enabled. The same movie appears in two of them. The movie is generated once, and the second list still gets its full cap.
- List A has a cap of 20 and List B a cap of 1. List A cannot fill every slot before List B contributes its one title.
- Five enabled lists each have a cap of 30. The pool is filled fairly up to the 100-wallpaper limit.
- Disabling List A removes it from the next generation without deleting its saved settings.

### Filters

- Global filters allow South Korea and Japan and Romance. A Japanese romance title passes; a Japanese comedy fails.
- Global filters exclude the Philippines. A Filipino title fails.
- A list uses global filters and rejects a title through a global rule. The same title passes on another list whose custom filters replace the global set.
- A title has no certification for the selected country while a certification filter is active. It is excluded and counted as skipped metadata.
- With no active filter for a field, missing metadata for that field does not exclude a title.

## Settled implementation choices

- Library navigation and screen layout follow the approved prototype in `docs/v2-library-ui.md`.
- Android stores the Library in the versioned `library_v2` preference (schema version 2). Per-list last-generation reports live in `library_report_v2`.
- Genre categories map to TMDB movie/TV genre ids plus topic keywords where TMDB lacks a shared category (for example TV Romance via keyword 9840).
- No server storage or API changes are needed: the TV selects final artwork paths and sends the existing batch request.

## Implementation notes

- TMDB metadata is fetched only for candidates inspected by an active filter. Unfiltered lists make no extra metadata requests.
- Facts are cached on the TV in `library_facts.json` for 7 days, keyed by `movie/<id>` or `tv/<id>`. Titles missing from the cache are fetched when an active filter needs them.
- Genre filters use TMDB genre ids plus topic keywords so one category works across movies and TV (for example, TV Romance through TMDB keyword 9840).
- The Library fingerprint stored as the generation's `sourceDetail` includes the certification country, enabled entries, their order, caps, filter modes, global filters and custom filters. Disabled entries are excluded.
- Certification country is stored once in `LibraryState` (default `US`). Changing it asks for confirmation and clears certification include/exclude values in every filter set.
- The Library screen in `SettingsActivity` replaces the 1.7.2 source picker for generation. `Add a list` reuses the existing provider/list picker and skips duplicates by entry id.
- The filter editor is shared by Global filters and a list's Custom filters. Values are three-state Off/Include/Exclude with selected values grouped first; the date editor shows year/month/day choices for From and Through with separate clear actions.
- After each planned generation, per-list selected, excluded and missing-metadata counts are saved and shown in list details. The generation empty state disables the primary action and points to Library.
