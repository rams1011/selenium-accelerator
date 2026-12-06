# Restructuring the page generator

Status: done (steps 0-8), December 2026. Differences from the plan below: the mode classes kept their names
(`Crawler`, `Explorer`, `Watcher`, `Recorder`, plus `SinglePage` and `StartPage`), scanned elements are
`ScannedElement`, and `Capture.Result` is the `CaptureResult` of the plan. Step 9 (verification) is recorded at the
end. Scope: `com.accelerator.generator` (crawl, explore, watch, record, single-page capture,
code generation). The test runtime (`core`, `bdd`, `driver` ...) is not part of this plan.

## Goals and non-goals

Goals
- Each mode (`--url`, `--crawl`, `--explore`, `--watch`, `--record`) is a small class built on shared pieces, so a
  new mode or a change to one mode doesn't touch the others.
- No shared settings object is changed while the generator runs: what a scan should do is passed to it.
- One place reads and writes page files.
- The rules that need no browser (naming, merging, YAML text, urls) are unit-tested in milliseconds.

Non-goals
- No change for users: the same command line, options, console messages, page files, fingerprints and reports.
  Anything that would change is a bug fix and gets its own changelog entry.
- No separate artifact yet. Shipping the generator outside the test runtime jar is a later step, made easy by this one.
- No new features (scanning inside iframes, for example). Those come after, on the new structure.

## Where it stands

| Class | Lines | Jobs |
|---|---|---|
| `CodeGenerator` | 846 | Code from page files. Already independent: reads YAML, borrows only `Crawler.key` |
| `PageGenerator` | 818 | Command line, help text, mode choice, the scan (`scan.js`), locator checks, names, YAML render and merge, writing, fingerprints, summary table, `waitUntilStable` |
| `Watcher` | 735 | Watch steps, sign-in form, record comparison, captures, the page's status pill and input blocking, dialogs |
| `Crawler` | 501 | Crawl, `Explorer`, `mergeState`, `markDialog`, and the url helpers (`clean`, `key`, `pageName`, `origin`, `SKIP`) |
| `Recorder` | 364 | Recording, plus its own page-file reader and writer (`Recorder.PageFile`) |
| `CrawlReport`, `RecordCompare`, `HealApplier`, `UrlSources`, `DataValues` | 75–223 | Report, record comparison (edits YAML text), heal (edits YAML text), url lists, data values |

The problems this plan removes
1. **One mutable `Options` steers every mode.** `writePage(driver, o, name, file)` reads `o.scope`, `o.merge`,
   `o.quiet`, `o.print`; callers change those fields and restore them afterwards, in 19 places
   (`Watcher.scan`, `Watcher.signInPage`, `Crawler.mergeState` ...). A missed restore scans the next page wrongly.
2. **Four writers of page files:** `PageGenerator.render/merge`, `Recorder.PageFile.save`,
   `RecordCompare.replaceBlock`, `HealApplier`. Each has its own idea of the file's layout.
3. **`PageGenerator` has five jobs**, so every fix lands in the same class.
4. **Url helpers live in `Crawler`**, so the watcher, recorder and code generator depend on the crawler.
5. **Rules are only testable with a browser:** naming and merging sit inside methods that also drive WebDriver.
   Generator tests: 25 browser tests (about 10 minutes) and 17 unit tests.

## Target structure

Classes first, in the same package: no visibility changes, small diffs. Subpackages come with the separate artifact.

| Class | Responsibility | Comes from |
|---|---|---|
| `Cli` | Parse arguments into `Options`, help text, apply `-D` properties, choose the mode, exit codes, one-line errors | `PageGenerator.main/run/parse/HELP` |
| `Options` | What the user asked for. Not changed after parsing | `PageGenerator.Options` without `quiet` and the temporary values |
| `Urls` | `clean`, `key`, `pageName`, `origin`, `absolute`, `relative`, which addresses are skipped | `Crawler`, `PageGenerator` |
| `ScanRequest` | One scan: scope, include, max, data values, "only the open dialog". A record | the fields callers change today |
| `Scanner` | Wait until stable, run `scan.js`, check locators in Java, make names unique. Returns a `ScannedPage` (title, url, elements). No files | `PageGenerator.scan/verify/uniqueName/waitUntilStable`, `Crawler.markDialog` |
| `PageFile` / `PageFiles` | The only reader and writer of page files: create, add new elements (keeping your edits and comments), rename or replace an element, placeholder check, schema line | `PageGenerator.render/merge/appendElements/known/scalar/placeholder`, `Recorder.PageFile`, `RecordCompare.replaceBlock`, `HealApplier`'s edit |
| `WritePolicy` | `REPLACE`, `MERGE`, `PRINT` | `o.merge`, `o.force`, `o.print` as read by `writePage` |
| `Capture` | Scan + write + fingerprints in one call: `capture(driver, page, file, request, policy)` returns a `CaptureResult` (written / merged n / nothing new / printed / skipped) with its console and status text | `writePage`, the outcome strings repeated in `Watcher` and `Crawler` |
| `SinglePage`, `Crawl`, `Explorer`, `Watch`, `Record` | One class per mode, using `Scanner`, `Capture`, `PageFiles`, `Urls`, `CrawlReport` | `PageGenerator.run`, `Crawler`, `Watcher`, `Recorder` |
| `WatchPage` | The watch's bridge to the page: status pill, input blocking, capture requests, dialogs | `Watcher.status/idle/takeCaptureRequests/openDialog` |
| `CodeGenerator`, `CrawlReport`, `RecordCompare`, `HealApplier`, `UrlSources`, `DataValues` | Unchanged, except that they use `Urls` and `PageFiles` | |

Kept as they are (public, used by projects and tests): `Watcher.start(driver, String...)`, `step()`, `capture()`,
`finish()`, `lastStatus()`, `Watcher.leaveDialogsToThePerson()`, `Recorder.start/poll/finish`, `Recorder.Event`,
`Recorder.Result`. `Watcher` stays as the public name and delegates to `Watch`.

One rule for `PageFiles`: page files are edited as text, never parsed and written back. That is how your renames,
comments and order survive a merge today, and it must stay that way.

## Steps

Each step builds, passes the generator tests and can be committed on its own. Nothing changes for users at any step.

| # | Step | Effort | Protected by |
|---|---|---|---|
| 0 | **Safety net.** Golden-file unit tests for what page files look like after create, merge (with your edits and comments), placeholder replace, rename (record comparison) and heal; unit tests for the url helpers. And a reference capture: crawl, explore and watch the local test site into a folder, kept for step 9 | 0.5 day | new tests |
| 1 | **`Urls`**: move the url helpers out of `Crawler` and `PageGenerator`; callers updated | 0.25 day | step 0 url tests, all generator tests |
| 2 | **`ScanRequest` + `Scanner`**: move the scan, the locator checks, names and `waitUntilStable`/`markDialog`. `writePage` keeps its signature and builds a `ScanRequest` from `Options` | 0.5 day | generator browser tests |
| 3 | **No more changing `Options`.** `Capture` + `WritePolicy` + `CaptureResult`; every save-and-restore block becomes a `ScanRequest` and a policy. `quiet` leaves `Options`. Check: no assignment to an `Options` field outside `Cli` | 0.75 day | watch, sign-in, explore, crawl tests: the riskiest step |
| 4 | **`PageFiles`**: one text editor for page files; `Recorder.PageFile`, `RecordCompare.replaceBlock` and `HealApplier` use it | 1–1.5 days | step 0 golden files, `RecorderTest`, `HealApplierTest`, `MergeTest` |
| 5 | **Modes**: `SinglePage`, `Crawl`, `Explorer`, `Watch`, `Record` as classes; `PageGenerator.run` shrinks to a dispatch | 0.75 day | all generator tests |
| 6 | **`Cli` + `Options`**: parsing, help, `-D` properties and errors leave `PageGenerator`; `PageGenerator.main` stays as the entry point the scripts call | 0.5 day | CLI tests (`--help`, unknown option, exit codes) added in this step |
| 7 | **`WatchPage`**: the watch's page bridge out of `Watcher` | 0.5 day | watch tests (input blocking, dialogs, status) |
| 8 | **Docs**: class comments, `CHANGELOG` ("internal: generator restructured, no change for projects") | 0.25 day | |
| 9 | **Verification**: full suite; the step 0 reference capture again and a diff (must be empty apart from dates); one watch on a real application by someone who uses the generator | 0.5 day | |

Total: about 5–6 days, one developer. Steps 1–3 already remove the riskiest pattern (about 1.5 days) and can ship on
their own if the rest has to wait.

## Done when

- The full suite passes, and the reference capture of the local site is unchanged.
- No `Options` field is assigned outside `Cli` (a test can check this by reflection or a grep in CI).
- Only `PageFiles` writes page files.
- `PageGenerator` is the entry point only (under 100 lines), and no class is over about 400 lines except
  `CodeGenerator`.
- The rules for names, merging, page-file text and urls have unit tests that run without a browser.

## Risks

| Risk | What reduces it |
|---|---|
| A behaviour changes without anyone noticing | Golden files (step 0), the reference capture diff (step 9), the 25 browser tests after every step |
| Merging loses a user's edits after `PageFiles` takes over | Golden files with renamed elements, comments and reordered entries, written before step 4 |
| Projects calling `Watcher` or `Recorder` directly break | Those public methods keep their signatures; `RecorderTest` and the watch tests call them as projects do |
| The restructure runs into feature work | Do it before scanning inside iframes and other new capture features; steps 1–3 first if time is short |

## Verification (step 9), December 2026

- Full suite (`mvn install -Pframework,quality`): 157 tests passed, SpotBugs 0 (steps 0-7). After the later split of
  `Watcher` (`WatchSignIn`, `WatchComparison`, `WatchRetries`, `WatchConsole`): unit tests (59) and the generator browser
  tests passed.
- Reference capture of the local site (crawl, explore, ten single pages, code generation: 49 files) before and after:
  identical apart from dates and ports.
- Still open: one watch on a real application by someone who uses the generator.
- The --watch console loop moved to `WatchConsole`; a browser test now runs --watch as the command line does and
  ends it with q (`GeneratorCrawlTest.watchFromTheCommandLineEndsWithQ`).
- Sizes: `PageGenerator` 32 lines, `Watcher` 353; every class is under 400 lines except `CodeGenerator` (846).
