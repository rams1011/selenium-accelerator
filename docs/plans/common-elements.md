# Shared elements into `common.yaml`

Status: implemented (`CommonElements`, `CommonElementsTest`, `CommonScanTest`).

Decided: the plan's defaults (80%, at least 3; move and report page object calls; leaving out on by default; layouts
later). Added while checking OrangeHRM: copies written with different first locators are one element when their
name and text agree (and the span text= finds sits in the link the xpath finds); `common.yaml` gets the stricter
locator; a link may sit lower on longer pages. The browser test uses `site/rows/list.html` instead of a new page under `site/common/`.

## Context

Every scanned page gets its own copy of the parts every page shares: OrangeHRM's side menu (`Admin link`, `PIM link`
… twelve links), the top bar (`Upgrade link`, `Help button`, the user menu), the footer link. In a project of 23 page
files that is about 20 entries repeated 23 times. When the menu changes, every file has to change.

The accelerator already has the place for them:

| What | Where |
|---|---|
| `pages/common.yaml`: a page file with no `url`, looked up after the page and the pages it `extends` | `ObjectRepository.element`, `names`, `common()` |
| `CommonPage` class and a `common()` accessor on every page object | `CodeGenerator` (`isCommon`, `withLinks`) |
| A warning for a page name that `common.yaml` also has ("this page's one is used here") | `PageFileValidator` |

What's missing:

1. **Moving existing entries into `common.yaml`.** Today it's by hand: scan the menu once with `--scope aside`, then
   delete the same entries from every page file.
2. **Keeping them out.** Every later scan, crawl, watch or `--merge` writes them into the page files again, because a
   scan doesn't know `common.yaml` exists.

## Goals

- `generate-page common [pages dir] [--dry-run]` finds the elements most page files share, moves them into
  `common.yaml` and removes them from the pages. It reads the files and their fingerprints only: no browser and no
  sign-in.
- From then on, scans, crawls and watch leave out what `common.yaml` already has.
- Steps keep working unchanged, because a name not on the page is looked up in `common.yaml`. Java code that calls a
  moved element through a page object is reported, the same way `tidy-rows` reports used entries.
- Never wrong: an element moves only when the files agree that it's the same element. Anything doubtful is printed
  and left where it is.

## Not in this plan

- **Layouts shared by some pages**, such as the PIM tabs on every PIM page, written to a page file that the other
  pages `extends`. This is the same idea for a subset of pages, as a second step (see "Later").
- **Elements with a `${…}` placeholder**, since rows are page content. **Frames.**
- **Merging two different names for the same element into one.** The tool reports them, and you choose the name.

## 1. Which entries are "the same element" (`CommonElements.find`)

Every page file in the folder except `common.yaml` and the sign-in page (`auth.page`) counts. An entry is a
candidate when all of these hold:

1. **Same locators.** Its first locator, with whitespace normalised, is the same on at least `--min` of the page
   files. The default is 80% of them, and at least 3 files. Fallback locators may differ: the moved entry keeps the
   most common list.
2. **Same fingerprint.** Where both pages have a fingerprint (`fingerprints/<page>.json`), they agree on tag, text and
   `href`, and on position within 8 px (`x`, `y`). Shared layout sits in the same place on every page. A page's own
   `Save button` with `text=Save` moves around and fails this check. A page without a fingerprint for the entry
   doesn't count against it.
3. **No `${`**, no `frame`, and not a sign-in element named by `auth.*`.
4. **Not position-based, unless the fingerprints confirm it.** A `# REVIEW: position-based` locator such as
   `#app > div > … > button` can be identical on many pages yet point at different content. Such an entry moves only
   when rule 2 confirmed it on every page that has it. Otherwise it's reported.

**Name.** The name used by most files. When files use different names for the same element (someone renamed it in
one file), the most common name goes to `common.yaml`. The file with the other name keeps its entry, reported as:
`kept 'Main menu PIM' in web-pim-x.yaml: the same element as 'PIM link' in common.yaml; rename it there to drop it`.
A step written with that name keeps working.

**Same name, different element.** When a name is shared but the locators differ, say `Search` is the menu filter on
most pages but a form field on one page, only the files that agree move. The odd page keeps its own entry, and it
wins on that page. This is already the lookup order, and `validate` already warns about it.

## 2. What is written

- **`common.yaml`:** created if missing, with no `url`. The moved elements are appended under a comment, the same way
  `tidy-rows` writes through `PageFiles.append`. Names that `common.yaml` already has are left as they are and not
  added again (matched by name or first locator).
- **Fingerprints:** each moved element's fingerprint is copied to `fingerprints/common.json` from the first page that
  has one, so healing works for `common` entries. `Healer` already looks up `common` by file name.
- **Page files:** the moved entries are removed. Comments on other lines are kept, as `tidy-rows` keeps them.
- **Used in Java:** each removed entry is checked with `TidyRows.usedIn`, which looks for a method call or a quoted
  name in `src/test`, excluding `*Base.java`.
  - Feature files and quoted names in Java keep working, because the lookup falls back to `common.yaml`. Nothing is
    printed for those.
  - A page-object call such as `employees.clickPimLink()` stops compiling after codegen. The entry is still moved, and
    this is printed: `WebPimViewemployeelistTest.java calls clickPimLink() on the page: use common().clickPimLink()`.

  Unlike `tidy-rows`, the entry isn't kept, because then it would never leave. Since the accelerator has no users
  yet, the clear message is enough.
- **Output**, like `tidy-rows`:

  ```
  common.yaml: 17 elements from 23 page files
    'PIM link'        text=PIM                   in 23 of 23 files
    'Help button'     css=header … > button      in 23 of 23 files (position-based, same place on every page)
    …
  left in the pages:
    'Save button'     text=Save                  in 9 of 23 files: at a different place on each page
    'Button 2'        css=#app > … > button      in 19 of 23 files: different text on 4 pages
  kept 'Main menu PIM' in web-pim-x.yaml: the same element as 'PIM link'
  391 entries removed from 23 files, 17 added to common.yaml
  Run codegen again for these files.
  ```
- **`--dry-run`** prints the same report and writes nothing.

## 3. Keeping them out (`Capture`)

When a scan, crawl, watch or pick writes a page file other than `common.yaml`, it now leaves out any scanned element
whose first locator matches an entry in `common.yaml`. If the locator is position-based, the element's text must
match too.

- It prints one line: `17 elements are in common.yaml: left out`.
- `--merge` and `diff` use the same rule, so a rescan neither adds them back nor reports them as "new".
- Scanning `common.yaml` itself (`--name Common`) is unchanged.
- Turned off with `generator.common.skip=false`, for example to rebuild `common.yaml` from a full page.

## 4. Crawl hint

After a crawl writes 3 or more page files, it counts elements with the same first locator in 80% of them. If there
are any, it prints `17 elements are on every page: run generate-page common to move them to common.yaml`, the same
way crawls already hint at `tidy-rows`. It doesn't move them automatically: moving changes your page objects, so you
run it yourself.

## 5. Settings and CLI

| Setting / option | Default | Meaning |
|---|---|---|
| `generate-page common [dir]` / `--common [dir]` | `src/test/resources/pages` | Find and move shared elements |
| `--dry-run` | off | Report only |
| `--min <n>` or `--min <n>%` | `80%`, at least 3 | On how many page files an element must be |
| `generator.common.skip` | `true` | Scans leave out what `common.yaml` has |

## 6. Tests (`CommonElementsTest`, no browser except one)

These use temporary page files and fingerprints:

- An element in all files moves. Its most common name and locator list win.
- An element in 2 of 5 files stays.
- `text=Save` at different positions stays.
- A position-based locator with the same text and position moves; with different text it stays and is reported.
- A renamed copy is kept and reported. Same name with different locators: only the agreeing files move.
- `${…}` and frame entries never move. The sign-in page is ignored.
- `--dry-run` writes nothing. A second run reports "nothing to move".
- An existing `common.yaml` keeps its entries and isn't given duplicates. Fingerprints are copied to `common.json`.
- A page-object call in a test file is reported with the `common()` form.
- Codegen on the result compiles: `CommonPage` gets the methods, and the page classes lose them.

One test uses the browser: a scan of a local page whose menu is in `common.yaml` leaves the menu out and prints the
line, and with `generator.common.skip=false` it keeps it.

## 7. Docs

- **User guide:** in "Header, menu and footer: `common.yaml`", the command comes first and the `--scope` way second.
- **Also:** the CLI and options tables, `README.md`, a `CHANGELOG.md` entry, and this plan's status.

## Later

**Shared layouts for groups of pages.** The same finder could run over the files whose URLs share a prefix (all
`/web/index.php/pim/…`). It would write `web-pim-layout.yaml` with no `url`, and add `extends: [Web Pim Layout]` to
those pages. `ObjectRepository` already resolves `extends`. Codegen doesn't model it yet: it would need a
`layout()` accessor.

## Critical files

- **New:** `accelerator-discovery/.../generator/CommonElements.java` (finding, the report, writing).
- **Changed:**
  - `Capture.java` (leave out what `common.yaml` has).
  - `Crawler.java` / `CrawlReport.java` (the hint).
  - `PageFiles.java` (removing entries while keeping comments).
  - `Options.java`, `Cli.java`, `accelerator-cli/.../Main.java` (`common` command).
  - `accelerator-defaults.properties` (`generator.common.skip`).
- **Reused:**
  - `TidyRows.usedIn`.
  - `PageFiles.append`.
  - `Fingerprints.get`/`put`.
  - `ObjectRepository.fileName`.
- **Tests:**
  - `accelerator-tests/.../CommonElementsTest.java`.
  - A test page with a menu under `site/common/`.

## Decisions to make before implementing

1. **Threshold:** an element counts as shared on 80% of the page files, with at least 3 files. The alternative is
   "on every page file", which is stricter but misses a menu item hidden on a few pages for some users.
2. **Page-object calls:** move the entry and report the call (planned), or keep the entry while Java code uses it
   (the `tidy-rows` way, safer, but those entries never leave).
3. **Keeping them out:** on by default (planned) or opt-in.
4. **Layouts per module:** now, or later as planned.
