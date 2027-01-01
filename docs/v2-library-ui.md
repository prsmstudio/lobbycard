# Lobbycard v2 — Library TV interaction prototype

Library and its nested pages use the center pane of Settings, with named categories on the left and the saved wallpaper preview on the right. Changes save immediately and apply at the next generation.

## Navigation map

```text
Settings
└─ Library                         summary: "2 lists · Global filters" / "No lists enabled"
   ├─ Global filters              reusable filter editor
   ├─ Enabled / Saved list rows   → or OK opens details
   │  └─ List details
   │     ├─ Enabled
   │     ├─ Number of titles
   │     ├─ Media
   │     ├─ Filters              Use global filters / Custom filters
   │     │  └─ Custom filters    same filter editor as Global filters
   │     └─ Remove from Library
   └─ Add a list
      ├─ Provider
      └─ Built-in feed or saved/browsed custom list
```

Back closes one page and returns focus to the row that opened it. Library is a single scrolling column; focus follows top-to-bottom order. Saved lists stay focusable so they can be turned back on in their details.

## Settings entry

- The **Library** category opens the Library pane with Right or OK.
- The category overview shows a summary such as `2 lists` or `No lists enabled`.
- If no list is enabled, the primary **Generate** action is disabled and the status reads `Enable a list in Library to generate.`

## Library screen

Header: **Library**. Footer: a one-line D-pad hint that changes with focus.

From top to bottom:

1. **Global filters** row
   - Value: `Any title` or `N rules · US ratings`.
   - OK opens the filter editor.
2. **Enabled** section (only when at least one entry is on)
   - One row per enabled list: provider icon, title, subtitle `Provider · Up to 40 titles · Global filters` or `… · Custom filters`.
   - The second line shows `On` and the list's title cap and filter source.
   - Right or OK opens list details, where **Enabled** turns the list on or off.
3. **Saved** section (disabled entries)
   - Same row with `Off` on the second line.
4. **Add a list** action
   - Existing provider and list picker flow.
   - Adds the chosen built-in feed or custom list as an entry with the current rotation batch as its title cap (1–100), enabled, using global filters.
   - If that source/list is already in the Library, shows it as already added instead of duplicating it.

### Empty state

When no list is enabled, an empty-state block appears above the saved entries:

- Title: **No lists enabled**
- Body: `Turn on a saved list or add one to generate wallpapers.`
- If disabled saved entries exist, first focus goes to the first saved row; otherwise focus goes to **Add a list**.
- The section title changes to **Saved lists** so it is clear the entries were kept.

### Generation report

After a generation with active filters, each entry detail shows the last result for that list, for example:

- `Last generation: 20 titles`
- `Last generation: 20 titles · 3 skipped for missing metadata`
- `Last generation: no matching titles · 4 skipped for missing metadata`

This is the list's report for missing metadata; it is kept out of the main row so the row stays scannable.

## List details

Header: the list or feed name. A short note under the header reads `Changes apply next time you generate.`

Rows:

1. **Enabled** — choice `On` / `Off` (←/→ changes it).
2. **Number of titles** — `1` to `100`, labeled `Up to N titles`; ←/→ steps by 1 and repeats while held. This is a cap, not a quota.
3. **Media** — `Movies`, `Series`, or `Movies & series`.
4. **Filters** — choice `Use global filters` / `Custom filters`.
   - Value text explains the effect: `Global filters · 3 rules` or `Custom filters · 2 rules`.
   - Choosing custom keeps a separate saved rule set; switching back to global hides it without deleting it.
5. **Custom filters** — visible only for custom mode. OK opens the filter editor for this list. Rule count summary is in the row.
6. **Remove from Library** — destructive action, confirm: `Remove this list? Saved lists and generated wallpapers stay; only the Library entry is removed.`

Deleting a custom list entry does not delete the provider's saved list in the existing per-provider storage, so it can be added again later.

## Filter editor

Header: **Global filters** or **Filters · <list name>**. A note reads `Empty include means any value. Exclude wins.`

Rows, each with a plain summary and a chevron:

| Row | Summary example | Editor |
| --- | --- | --- |
| Original language | `Any`, `Include 2`, `Include 2 · Exclude 1` | three-state list: Off / Include / Exclude |
| Country of origin | same | three-state list |
| Release date | `Any`, `From 2020-01-01`, `Through 2024-12-31`, `2020-01-01 to 2024-12-31` | From and Through date rows |
| Genre | same as language | three-state list of Library genres |
| Certification | `Any`, `TV-14 included`, `US ratings` | one Library-wide country row + three-state rating list for that country |
| Minimum TMDB rating | `Any`, `7.0+` | ←/→ choice: Any, 0.0–10.0 in 0.1 steps |
| Minimum vote count | `Any`, `500+` | ←/→ choice: Any then 0–50,000 in 100 steps, hold to repeat faster |
| Minimum popularity | `Any`, `20+` | ←/→ choice: Any then 0–200 in 1 steps, hold to repeat faster |

At the bottom: **Clear all filters** resets all fields for that editor only (global or that list's custom set).

### Three-state value lists

- Values are listed with the selected values grouped first under **Selected**, then the rest alphabetically.
- ←/→ cycles `–` (not used) → `Include` → `Exclude`. OK is not needed to change a row; it just keeps focus steady.
- Pressing a value that is excluded shows the exclude reason in the footer hint: `Excluded values always win over included values.`
- Languages, countries and genres use display names; stored values are ISO codes or stable genre keys.
- Language and country lists put common choices first, then all others alphabetically, so remote users do not have to scroll through 180 entries for Korean or Japan. No on-screen keyboard is required for filters.
- Certification country is stored once for the whole Library (default United States). Changing it asks for confirmation and clears certification include/exclude values because rating names differ by country.
- Existing `TMDB Discover` lists keep their own provider-specific discover settings as the list itself; v2 filters add on top of the titles that list returns.

### Date editor

- **From** and **Through** rows, each opens three compact numeric choices: year, month, day, with `Any` at the start.
- A single **Clear date** action on each row removes that bound.
- Invalid ranges are prevented: Through cannot be before From; choosing a Through value before From moves From to match or shows a plain hint. The saved rule always satisfies `From ≤ Through`.

## Accessibility and remote behaviour

- Every control is a single D-pad focus target with a spoken content description that includes title, state and current value.
- Focus is never placed on a disabled control or inside a hidden row.
- Toggling or changing a choice keeps focus on that control. Right or OK on a chevron opens another page.
- Labels use plain language (`On`, `Off`, `Up to 20 titles`, `Use global filters`) and never rely on colour alone; state is also written as text.
- No long-press gesture is required for any action.
- Changes never start a server job, download, or render by themselves.
