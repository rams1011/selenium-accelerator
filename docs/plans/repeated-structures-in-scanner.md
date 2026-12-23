# Rows, cards and list items as one `${row}` element

Status: implemented (`rows.js`, `icons.txt`, `RowSettings`, `RowEntries`, `TidyRows`, `RowsTest`).

Decided: the placeholder is the column header, else `row`; old entries are left to `tidy-rows`; hover is off by default;
one collection per kanban column, named after it. Different from the plan: `generator.rows.slot.share` was left out
(the rule "two or more rows have it" already decides every case), and actions a page adds to the DOM only while the
mouse is over a row aren't found even with `generator.rows.hover`. The checks on real projects below weren't run.

## Context

The page scanner writes one element per control. When the same controls repeat once per row, card or list item, the
page file gets one numbered, position-based entry for every copy. On OrangeHRM's Employment Status page, four rows
give twelve entries:

```yaml
Checkbox 2: css=#app > div:nth-of-type(1) > … > div:nth-of-type(2) > div:nth-of-type(1) > … > label > input   # REVIEW: position-based
Button 2: css=#app > div:nth-of-type(1) > … > div:nth-of-type(2) > div:nth-of-type(1) > … > button:nth-of-type(1)   # REVIEW: position-based
Button 3: css=#app > div:nth-of-type(1) > … > div:nth-of-type(2) > div:nth-of-type(1) > … > button:nth-of-type(2)   # REVIEW: position-based
…                                                                     (the same three, rows 2 to 4)
```

What a person writes by hand is three entries keyed by the row's text:

```yaml
Select row checkbox:
  - "xpath=//div[contains(@class,'oxd-table-card')][.//div[normalize-space()='${row}']]//input[@type='checkbox']"
Delete row button:
  - "xpath=//div[contains(@class,'oxd-table-card')][.//div[normalize-space()='${row}']]//button[.//i[contains(@class,'bi-trash')]]"
  - "xpath=//div[contains(@class,'oxd-table-card')][.//div[normalize-space()='${row}']]//div[contains(@class,'oxd-table-cell-actions')]/button[1]"
Edit row button:
  - …bi-pencil-fill…, then …/button[2]
```

`scan.js` already has pieces of this, but only for narrow cases:

| Rule today | Where | Why OrangeHRM's rows miss it |
|---|---|---|
| Elements inside a data table are left to the table steps | `kindOf` (`table` or `role=grid` only), loop at "rows inside data tables repeat" | the table is built from `div`s with `role=table`/`row`/`cell` and `oxd-table-*` classes |
| 3+ alike siblings are data rows | `isRepeatedItem` | needs a digit in at least half the rows' text ("Freelance" has none); buttons, links, headings and messages only, never checkboxes |
| A row element becomes `${record}` / `${name}` / `${email}` | `paramOf`, `paramIn`, `recordText` | looks only at the element's own text, `aria-label`, `title`, `value`; the row's text is in another cell |
| A control is named by its text or label | `baseName` | icon-only buttons have none, so they become `Button N` with a position locator |

Other UIs repeat other structures: MUI and Ant Design tables, AG Grid and MUI DataGrid (virtualised), Bootstrap
`list-group`, card grids, kanban columns, search results, tree views, `<ul>` lists. Adding one rule per library doesn't
scale. This plan finds repetition by structure, whatever the library.

## Goals

1. The rows of any repeated structure (table, grid, list, cards) give one element per **slot**: the control at the
   same place in every row.
2. Each slot's locator finds the row by a **key**, the text that tells rows apart (`${row}`, or a header-named
   `${name}`/`${employeeId}`), and the control inside the row by something stable.
3. Icon-only controls get a meaningful name (Delete, Edit, View …) where the icon says it.
4. Header controls (select-all, sort buttons) and the collection itself stay single elements.
5. Re-scans and `--merge` recognise these entries and never add `Button N` copies of them back.
6. Pages that only *look* repetitive (landing-page feature cards, form groups) aren't parameterised.

## Not in this plan

- Moving shared header/menu elements to `common.yaml` (workstream A of `generator-hand-edits-automation.md`).
- Paging or scrolling a grid to find a row: the locator finds a rendered row; reaching it is the test's job.
- Canvas-drawn grids, closed shadow roots and cross-origin frames (the DOM isn't readable).
- Changing `WebTable`'s API. Its `<table>`-only steps keep working; see "Tables".

## 1. Finding collections (`scan.js`)

A new pass before the element loop, `collections()`, returns the repeated structures on the page.

**Candidates.** A container whose children include at least `generator.rows.min` (default 2) **items** with the same
signature:
- tag and role;
- stable classes (the existing `stableClass`, without state classes such as `active`, `selected`);
- the *shape*: the sequence of control kinds inside (`checkbox, text, text, button, button`), so a header row and body
  rows don't mix.

Containers come from, in order of trust:
1. `<table>` (body rows), ARIA `table`/`grid`/`treegrid` (`row` children, through `rowgroup`);
2. lists: `<ul>`/`<ol>`, `role=list`/`listbox`/`feed`;
3. any element with 2+ alike children that pass the data test below (div tables, cards, kanban).

**Excluded,** as today: inside `aside, nav, header, footer, [role=navigation|tablist|menu|menubar]`.

**The data test** (the guard against layout). The items are data only if a key exists (section 3): some text cell
differs across items. Feature cards with the same buttons are still data if their titles differ. That's acceptable:
they become one `${row}` element ("Learn more link"), which is correct for repeated cards. What's *not* parameterised:
- items whose controls have **different labels** (a form's label+input groups): those are distinct fields;
- items that differ only in an icon or image, with no text at all;
- one-item "collections".

**Limits:** the first `generator.rows.max` (default 25) items per collection are compared; 3 nesting levels at most
(a row with a sub-list is handled as its own collection).

## 2. Slots: lining up controls across items

For every control (the kinds the scanner already finds: button, link, checkbox, radio, field, dropdown, tab) inside
an item, compute its **item-relative path**: the path of tags/roles/stable classes from the item down to it, plus its
index among alike siblings in its parent (`cell 3 › button 1`).

A slot is a path found in at least half the items (`generator.rows.slot.share`, default 0.5). Controls on a path seen
in fewer items (an Approve button only on pending rows) are still a slot when 2+ items have it; a path in one item only
is left as today's single element.

## 3. The row key

The value the test passes to pick a row. Chosen per collection:
1. a cell or text node at the same item-relative path whose text is **non-empty and different in every item**;
2. preferring, in order:
   - a column headed Name, ID, Title, Number, Code, Email, Username (also from `aria-labelledby`/`<th>`/a header row
     with the same shape);
   - a cell matching the existing record patterns (`paramIn`: record numbers, e-mails, known values from
     `generator.data.values`);
   - the first text column;
3. none unique: two columns together (`${row}` and `${row2}` → both must match); still none: the item's **position**
   (`${index}`, 1-based), marked `REVIEW: position-based`.

**Placeholder name:** the column header as an identifier (`Name` → `${name}`, `Employee Id` → `${employeeId}`), else
`row`. If the key is a record pattern, the existing names win (`${record}`, `${email}`), so today's `${record}` rows
keep their names.

## 4. Naming slots

A slot is named from the first of these that exists:
1. its own text, `aria-label`, `title`, label (as `baseName` does today; data in it is cut as today);
2. its column header ("Status dropdown");
3. its **icon**, from a dictionary (`generator/icons.txt`, editable like `data-values.txt`):
   - read from `class` names (`bi-trash`, `fa-trash`, `mdi-delete`, `oxd-icon bi-pencil-fill`, `anticon-edit`),
     Material ligature text (`<span class="material-icons">delete</span>`), SVG `<title>`, `<use href="#icon-edit">`,
     `data-icon`, `data-testid` (`DeleteIcon` in MUI);
   - words mapped to a name: trash/delete/bin/remove → Delete; pencil/edit → Edit; eye/view/visibility → View;
     download → Download; copy/duplicate → Copy; more/dots/kebab/ellipsis → More; plus/add → Add; check → Approve;
     x/close/times → Close …;
4. else `Action 1`, `Action 2` (`REVIEW: no name`).

Then the word "row" is added: `Delete row button`, `Select row checkbox`, `Name row link` (a link whose text is the
key itself: `Row link`). The generated method names follow as today: `clickDeleteRow(String row)`,
`setSelectRow(String row, boolean value)`.

## 5. Locators

Each slot gets up to `pick`'s usual number of candidates, built as **collection anchor › row filter › slot**:
- **collection anchor:** the most stable selector for the container (id, `data-testid`, role + accessible name, stable
  class), checked unique with the existing `uniqueCss`/`uniqueXpath`;
- **row filter:** the item tag/role/class plus `[.//*[normalize-space()=${key}]]` (exact match on the key's own cell
  when the key column is known: `[*[3][normalize-space()=…]]`);
- **slot:** best first: role + accessible name → icon class → stable class → position within the row (`button[1]`).

Every candidate keeps the `${…}` placeholder; candidates with real row data in them are dropped, as today. The
position-in-page candidate (`cssPath`) is never used for a slot.

For `${index}` keys: `(…rows…)[${index}]` and the item's `:nth-of-type(${index})` CSS.

## 6. What the page file gets

```yaml
  Employment status table:                      # the collection itself, as tables are today
    - css=div.orangehrm-container div.oxd-table[role='table']
  Select all checkbox:                          # header row: one element
    - …
  Select row checkbox:                          # ${row}: Name column, e.g. Freelance
    - "xpath=//div[@role='table']//div[@role='row'][.//div[@role='cell'][normalize-space()='${row}']]//input[@type='checkbox']"
  Delete row button:                            # ${row}: Name column, e.g. Freelance
    - …
```

- The example value comes from the first item, as today's `# ${record}: e.g. EC-2026-50040` comments do.
- The collection is written with kind `table` when it's a table or grid, so codegen's existing `…Table()` accessor
  and `WebTable` still apply to real `<table>`s.

## 7. Merging and re-scans (`PageFiles`, `Capture`)

- `PageFiles.known` treats a scanned slot as known when an existing entry has the **same name**, or a locator equal
  to the slot's once `${…}` values are filled in from the first row. A rescan then adds nothing.
- Today's numbered position entries are **not** removed on their own. Instead:
  - the run prints and reports (crawl report, `--diff`) "12 entries in web-admin-employmentstatus.yaml look like rows
    of 'Employment status table'; run `generate-page --tidy-rows <file>`";
  - `--tidy-rows <file|dir> [--dry-run]` rescans nothing; it loads the page in a browser, matches each numbered entry
    to a slot (its element is that slot in some row), writes the slot entries and deletes the numbered ones. Entries
    used in hand-written Java or features are listed, not deleted (search `src/test` for the names).

## 8. Code generation and flows

- Placeholder elements already get methods that take the values (`clickRemoveItem(String item)`); nothing new except
  `setSelectRow(String row, boolean)` for checkboxes, if it isn't generated yet (check `CodeGenerator` for CHECK with
  placeholders).
- `--code --test`: placeholder elements aren't checked in `opens()` (they aren't today).
- `Flows`/`--watch` click recording: a click on a row slot records the slot's name and the key's value
  (`row=Freelance`), so a navigation step can call `clickDeleteRow("Freelance")`.

## 9. Settings

`accelerator-defaults.properties`:
- `generator.rows=true`: the whole feature (`false` gives today's behaviour);
- `generator.rows.min=2`, `generator.rows.max=25`, `generator.rows.slot.share=0.5`;
- `generator.rows.hover=false`: hover each of the first 3 items before reading them, to see actions shown on hover
  (Material, Ant). Off by default: slower, and hover can open menus.
- `generator.icons` (file, default `src/test/resources/generator/icons.txt`, merged with the built-in dictionary).

## 10. Tests

**A set of test pages in `accelerator-tests/src/test/resources/site/rows/`**, one per pattern, each with the expected
entries checked by `GeneratorDiscoveryTest` (names, placeholders, that each locator finds exactly one element for two
different key values, and finds none for a missing value):

| Page | Pattern | Expected |
|---|---|---|
| `table.html` | `<table>` with checkbox, Name, Status, Edit/Delete icon buttons | slots by `${name}` |
| `div-table.html` | OrangeHRM-like `role=table/row/cell` divs, Bootstrap icons | `Delete row button` etc. by `${row}` |
| `mui-like.html` | MUI-like grid, `data-testid="DeleteIcon"` SVGs | names from `data-testid` |
| `virtual.html` | absolutely positioned rows, 10 of 1000 rendered | slots found; locators find rendered rows |
| `cards.html` | card grid, title + "Open" link + kebab menu | `Open row link`, `More row button` by `${row}` |
| `list.html` | `<ul>` search results, link per item | one `${row}` link |
| `kanban.html` | 3 columns of cards | one collection per column, or one shared slot (decide in implementation) |
| `hover.html` | actions shown on hover | not found with `rows.hover=false`; found with `true` |
| `same-names.html` | two rows named the same | key from two columns |
| `no-text.html` | rows told apart by nothing | `${index}`, marked REVIEW |
| `one-row.html`, `empty.html` | 1 and 0 rows | today's behaviour, no slots |
| `landing.html` | feature cards and a form of label+input groups | form fields stay single; no `Field N` |
| `permissions.html` | Approve button on some rows only | an `Approve row button` slot |

**Also:**
- `PageFilesTest`: a rescan of each page adds nothing; `--tidy-rows` turns numbered entries into slots and keeps ones
  used in code.
- The existing TravelDesk-style `${record}` rows (inbox, items) keep their names and locators.
- Reference capture on the existing site pages: no page file changes except where rows are now collapsed (reviewed
  one by one).
- The full `-Pframework` suite and SpotBugs.

## 11. Limitations (for the user guide)

- **Rows must be on screen when the page is scanned.** An empty list, or a list with one row, teaches nothing; scan
  or Capture when it has data.
- **Virtualised and paged grids:** only rendered rows exist. Locators find a rendered row by its key; scrolling or
  paging to it is up to the test.
- **Hover-only actions** are missed unless `generator.rows.hover=true`.
- **Rows without unique text** fall back to two columns, then the row number, which breaks when the order changes.
- **Rows that differ** (expandable rows, groups, merged cells, tree grids) may line up partly: what can't be matched
  stays as single elements.
- **Icon names are a guess:** unknown or custom icons get `Action N`. Add words to `icons.txt`.
- **Meaning is not known:** the key column and action names are best guesses; review them like any generated name.
- **Not readable at all:** canvas grids, closed shadow roots, cross-origin frames.
- **Cost:** comparing rows adds scan time on very large pages; capped by `generator.rows.max`.

## Rollout

1. Collections, slots, keys and locators (sections 1–3, 5) for tables and ARIA grids, with naming from text and
   headers. Test pages `table`, `div-table`, `same-names`, `no-text`, `one-row`, `empty`.
2. Icon dictionary (4), cards, lists, kanban, permissions pages; the landing-page guard.
3. Merge/re-scan rules and `--tidy-rows` (7); reports.
4. Hover, virtualised grids; `--watch` click recording of row slots (8).

Each step is usable on its own and keeps `generator.rows=false` as a way back.

## Verification on real projects

- **orange-hr-automation-demo:** rescan an admin list page and run `--tidy-rows --dry-run` on the 11 admin files.
  Expected: `Select row checkbox`, `Delete row button`, `Edit row button` by `${row}`; the header select-all stays.
- **tx-traveldesk-automation-demo:** the claims and approvals tables and the inbox keep or improve their `${record}`
  entries; `GeneratedNavigationTest`'s claim-row step can use `clickClaimRow("EC-…")`-style methods.
- **tx-uknowva-automation:** the "Link 2" … entries that differ per page are checked for rows.
- Generated page objects compile, and a short test clicks Edit on a named row in each.

## Critical files

- `accelerator-discovery/src/main/resources/generator/scan.js`: `collections()`, slot alignment, key choice, icon
  names, row locators; `isRepeatedItem` and `paramOf` folded into it.
- `accelerator-discovery/src/main/resources/generator/icons.txt` (new, built-in dictionary).
- `accelerator-discovery/.../generator/PageFiles.java` (`known`), `Capture.java`, `Cli.java` (`--tidy-rows`),
  `CrawlReport.java` (report section), `CodeGenerator.java` (checkbox with placeholder, if missing),
  `Recorder.java` / `watch.js` (row clicks, step 4).
- `accelerator-core/src/main/resources/config/accelerator-defaults.properties`.
- `accelerator-tests/src/test/resources/site/rows/*.html`, `GeneratorDiscoveryTest`, `PageFilesTest`.
- `docs/user-guide.html`, `README.md`, `CHANGELOG.md`.

## Decisions to make before implementing

1. **Placeholder name:** always `${row}` (simple, one name everywhere), or the key column's header (`${name}`,
   `${employeeId}`; clearer, but differs per page)? Recommended: the header, falling back to `row`.
2. **Old numbered entries:** report and leave them for `--tidy-rows` (recommended, nothing changes behind your back),
   or replace them on the next rescan.
3. **Hover:** off by default (recommended) or on.
4. **Kanban:** one collection per column, or one slot across columns.
