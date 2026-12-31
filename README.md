# Selenium UI Automation Accelerator (Java)

A reusable framework layer on Selenium 4 + TestNG + Cucumber + Allure. Tests can be written in two ways:

- **Low-code (Cucumber)**: write `.feature` files using the built-in [generic step library](STEPS.md), and describe pages in small YAML files. No Java is needed for most tests.
- **Code (TestNG)**: page objects plus TestNG tests, for complex flows.

Both share the same engine: waits, retries, self-healing locators, driver setup, failure evidence, reporting and parallel runs.

## Layout

A Maven multi-module build; every module is its own jar with the same version.

```
accelerator-model/        page file format (version 2), JSON Schema, locator grammar; reader, validator, migrator
                          (no browser code)
accelerator-core/         the Selenium runtime
  config/ConfigManager              layered config: default -> {env} -> -Dkey=value
  driver/DriverFactory, DriverManager   local/Grid browsers, ThreadLocal for parallel runs
  element/PageElement               the element API; SmartElement (checks first) and StandardElement (acts first)
  element/Waits, Verify             explicit waits; assertions that retry until timeout
  base/BasePage, BaseTest           page/test parents (navigation, frames, windows, alerts, browser lifecycle)
  repository/ObjectRepository       page files on the classpath -> elements (extends, common.yaml)
  locator/LocatorParser             locator strings -> Selenium By
  components/WebTable, Dropdown     reusable UI widgets
  listeners/                        TestNG logging, retry, Allure failure evidence
  data/                             data-driven tests: CSV, Excel, JSON, YAML -> TestNG parameters or Cucumber variables
  resources/config/                 accelerator-defaults.properties (framework defaults, in the jar)
accelerator-bdd/          the Cucumber layer
  bdd/steps/                        generic Cucumber steps (navigation, actions, checks, tables, variables)
  bdd/context/                      per-scenario state
  bdd/hooks/BrowserHooks            browser per scenario, evidence on failure
accelerator-discovery/    the page tools; internal, used through the command line
  discovery/command, options        what runs for each command, and its options
  discovery/scan, pagefile          reading the elements of a page; writing, merging and tidying page files
  discovery/crawl, watch, record    many pages in one run; page files or a feature while a person uses the application
  discovery/extension               the browser extension
  discovery/codegen, heal, report   page objects and tests; healed locators into page files; coverage and stability
accelerator-cli/          one command line for all tools; also a fat jar (accelerator-cli-<version>-all.jar)
accelerator-tests/        the framework's own checks and the samples (not published)
  src/test/resources/config/        the samples' own default.properties, qa.properties
  src/test/java/com/example/        samples (against the-internet.herokuapp.com) and local-site checks
  src/test/resources/features/      .feature files
  src/test/resources/pages/         object repository, one YAML per page
  generate-page.ps1 / .bat / .sh    runs the command line on this project's classpath
archetype/                project template (built on its own: mvn -f archetype/pom.xml install)
```

## Using it in a project

Install it once (`mvn install -DskipTests` in this folder), or publish it to your Maven repository. Then depend on it from a separate test project. `../traveldesk-ui-tests` is a complete example; `mvn archetype:generate` (see Authoring tools) creates a new one.

```xml
<dependency>  <!-- Cucumber + page objects; for TestNG-only projects use accelerator-core -->
  <groupId>com.accelerator</groupId>
  <artifactId>accelerator-bdd</artifactId>
  <version>1.0.0-SNAPSHOT</version>
</dependency>
<dependency>  <!-- the command line that generate-page.ps1 runs -->
  <groupId>com.accelerator</groupId>
  <artifactId>accelerator-cli</artifactId>
  <version>1.0.0-SNAPSHOT</version>
  <scope>test</scope>
</dependency>
<dependency>  <!-- Cucumber projects; use allure-testng for TestNG projects -->
  <groupId>io.qameta.allure</groupId>
  <artifactId>allure-cucumber7-jvm</artifactId>
  <version>2.29.0</version>
</dependency>
```

| Artifact | Use it for |
|---|---|
| `accelerator-model` | Reading or checking page files from other tools; no Selenium |
| `accelerator-core` | TestNG page-object projects |
| `accelerator-bdd` | Cucumber projects (includes the core) |
| `accelerator-discovery` | Calling the page tools from code |
| `accelerator-cli` | The command line; the `all` classifier is a self-contained jar |

The project contains:

- `src/test/resources/config/default.properties`, with at least `base.url`
- `features/` and `pages/`
- a runner whose glue is `com.accelerator.bdd` plus your own steps package
- the surefire configuration (AspectJ agent, threads), copied from `../traveldesk-ui-tests/pom.xml`
- a copy of `generate-page.ps1` (or `generate-page.bat` for cmd), which works unchanged there

Projects made for an earlier version: replace the `selenium-accelerator` dependency with the two above, copy the
new `generate-page.ps1`, change imports of `com.accelerator.bdd.repository.*` to `com.accelerator.repository.ObjectRepository`
and `com.accelerator.model.PageFileValidator`, and run `.\generate-page.ps1 migrate` once.

Settings are layered: `accelerator-defaults.properties` (in the jar) < your `default.properties` < `config/<env>.properties` < `UI_*` env vars < `-D`.

## Run

These run in a test project. In this repository, run them in `accelerator-tests` (`cd accelerator-tests`), or from the root with `-pl accelerator-tests -am`.

```powershell
mvn test -Pbdd                                    # Cucumber features (testng-bdd.xml)
mvn test -Pbdd "-Dcucumber.filter.tags=@smoke"    # only scenarios tagged @smoke
mvn test                                          # TestNG suite (testng.xml)
mvn test -Dgroups=smoke                           # one TestNG group
mvn test -Dheadless=true -Dbrowser=edge           # override any config property
mvn test -Denv=qa                                 # load config/qa.properties
mvn test -Dgrid.url=http://localhost:4444         # run on Selenium Grid (see below)
mvn test -Dthreads=8                              # number of parallel browsers
mvn allure:serve                                  # open the Allure report
```

The Cucumber run also writes `target/cucumber-report.html`. Scenarios run in parallel; set the number of browsers with `data-provider-thread-count` in `testng-bdd.xml`.

## Low-code: feature + page YAML

`src/test/resources/pages/login.yaml`
```yaml
schemaVersion: 2
url: /login
elements:
  Username: id=username
  Password: id=password
  Login button:              # primary + fallback (self-healing)
    - css=button[type='submit']
    - text=Login
  Message: id=flash
```

`src/test/resources/features/login.feature`
```gherkin
Scenario: Valid user logs in
  Given I am on the "Login" page
  When I fill in the following:
    | Username | ${config:app.user}     |
    | Password | ${config:app.password} |
  And I click "Login button"
  Then I should be on the "Secure Area" page
  And "Message" should contain the text "You logged into a secure area!"
```

The full step list, locator formats and placeholders are in **[STEPS.md](STEPS.md)**.

### Page file format (version 2)

Every page file starts with `schemaVersion: 2`. Besides `url` and `elements`, a page can say:

```yaml
schemaVersion: 2
url: /checkout                    # a path, a full url, or a pattern such as /orders/{id} (see below)
extends: [Layout]                 # pages whose elements this page also has; looked up after its own, before common.yaml
frames:                           # named iframes, for an element's frame:
  payment: css=iframe#stripe
ready:                            # when the page is ready, beyond the general waits
  visible: [Pay button]
  gone: [css=.spinner]
elements:
  Pay button: [text=Pay, css=button.pay]      # short form: a locator or a list
  Email field:                                # long form
    kind: field                               # field, button, link, dropdown, checkbox, radio, tab, menu, table, ...
    locators: [id=email, role=textbox[name='Email']]
    rules: {required: true, maxLength: 50, pattern: "^.+@.+$"}
    data: email                               # the test data column that fills it
  Card number: {kind: field, frame: payment, locators: name=cardnumber}
  Save button: {kind: button, locators: text=Save, waitFor: api POST /api/orders}
```

- Files without `schemaVersion` are read as version 1 (url and elements only), which is a subset of version 2. `.\generate-page.ps1 migrate` adds the line to every file.
- `extends` works. `rules` and `data` make test data and rule checks (see *Test data from page rules*).
- **Frames.** An element with `frame:` is found inside that iframe: steps, page objects and `fillFrom` switch into the frame for each action and back to the page afterwards, so nothing in a test mentions frames.
- **Ready.** `I am on the "..." page`, `I should be on the "..." page`, `page.open()` and `whenLoaded()` wait, after the general page waits, until every `ready.visible` entry is visible and every `ready.gone` entry is gone.
- **waitFor.** After each action on the element (click, typing, selecting, ...) the run waits for what `waitFor:` says, and fails naming the element and the wait if it doesn't happen within `timeout.explicit`:

  | `waitFor:` | waits until |
  |---|---|
  | `api /api/orders` / `api POST /api/orders` | a request whose url contains the text (and with that method) started by the action has finished |
  | `visible Saved message` (or just `Saved message`) | the element (a name on the page, or a locator) is visible |
  | `gone css=.spinner` | the element is gone |
  | `url /orders/{id}` | the browser is on the url (a pattern takes any value at `{id}`) |

  In a flow mapping (`{kind: ..., waitFor: ...}`) quote a value with braces: `waitFor: "url /orders/{id}"`.
- **Kind.** `I set "..." to "..."` (and `I fill in the following:`, `fillFrom`) set a value the way the element's `kind` says: a field is typed into, a `dropdown` picks the option (a `<select>`, or a custom list that opens on a click), a `checkbox` is ticked for `true` and unticked for `false`, a `radio` is clicked for `true`, a `file` input uploads the path. A kind that takes no value (button, link, ...) is an error that suggests `I click`. Elements without a kind are set by what the page shows them to be.
- Every locator form compiles to plain CSS or XPath (`role=` too), so a locator finds the same elements in every browser engine. In logs and reports a locator prints as written in the page file (`id=username`).
- Mistakes are errors, not silent: an unknown key, kind or rule, a frame that isn't declared, a `ready` entry that is neither an element nor a locator, a locator that doesn't compile.
- A url pattern stands for every record's page. `Given I am on the "Order" page` fills `{id}` from a variable stored earlier (`I store the text of "Order number" as "id"`), and `page.open()` does the same in page objects, which codegen also gives an `open(String id)`. `Then I should be on the "Order" page` accepts any value where `{id}` is.

## Generating page YAML files

There's no need to write page files by hand. The generator opens the page, finds the fields, buttons, links, tables, headings and message areas, names them, and writes `src/test/resources/pages/<name>.yaml`:

```powershell
.\generate-page.ps1 --url /login --name Login
```

```
Element             Kind        Quality  Primary locator (+fallbacks)
Login Page heading  heading     good     text=Login Page  (+1)
Username            field       strong   id=username  (+2)
Password            field       strong   id=password  (+2)
Login button        button      good     text=Login  (+2)
```

- **Names** come from labels, aria-labels, placeholders, button and link text, or ids, with the kind added on the end: `Login button`, `Help link`, `Country dropdown`, `Result message`.
- **Locators are ranked** from most to least stable:
  1. test ids (`data-testid`, `data-test`, `data-qa`, `data-cy`)
  2. stable ids, then `name`
  3. label-linked, then aria-label
  4. visible text, then placeholder, then title (tooltip)
  5. scoped CSS, then stable class
  6. text-anchored XPath
  7. position (last resort, marked `# REVIEW`)

  Ids that look auto-generated (`ember123`, `:r1:`, UUIDs, long numbers) are skipped.
  When the same text appears more than once (a "My trips" heading and a "My trips" link), the text locator is qualified by tag (`//a[...]`), then by the page region (`//aside//a[...]`), before falling back to position. Position-based paths start from a landmark such as `main` or `aside`, not from the SPA mount point (`#root`).
- **Records are skipped.** Repeated cards, rows and list items whose text holds a number (`TR-2026-50059 · Hotel`) are data, not page structure. Target them with a placeholder locator such as `${requestNo}` (see [STEPS.md](STEPS.md#object-repository)).
- **Each element gets up to 3 locators**, each with a different strategy, so the self-healing fallbacks don't all break from one UI change.
- **Every locator is checked twice**: in the browser, and again through the same parser the steps use. A locator only goes in the file if it matches exactly one element.
- **Message areas** (flash, toast, error, result, `role=alert`, `aria-live`) are captured even while hidden or empty, because they fill in after an action and are what tests assert on.
- **Field rules** the page declares are written with the field: `required`, `minlength`/`maxlength`, `pattern`, `min`/`max`, a dropdown's options (not its "Choose ..." prompt) and `readonly`. Such a field is written in the long form (`kind:`, `locators:`, `rules:`); fields without rules keep the short form. `accelerator data` makes test data from them, and `should enforce its rules` checks them (see *Test data from page rules*).
- **Iframes** are scanned too (one level deep, visible frames big enough to hold a form). The page file gets a `frames:` section and each element in a frame a `frame:` entry. `--merge` adds frames the file doesn't have yet. Steps and page objects switch into the frame by themselves (see the page file format above).
- **Web components**: elements inside open shadow roots get `shadow=<host> >> <host> >> <element>` locators, every part a CSS selector unique inside its own root.
- **Record pages** are written as url patterns: `/orders/17` becomes `url: /orders/{id}`.

| Option | Use |
|---|---|
| `--interactive` | Opens a visible browser and waits for Enter, so you can log in or open a dialog before the scan. |
| `--scope "#main"` | Scan one container only (skip header, footer, nav). |
| `--include fields,buttons` | Only some kinds: fields, buttons, links, tables, headings, messages. |
| `--wait-for ".grid-loaded"` | Wait for an element before scanning. The generator also waits until the page stops changing, for single-page apps. |
| `--click "text=Next"` | Click before scanning; repeat it to reach later wizard steps, tabs or dialogs. Combine with `--merge` to collect every step into one file. |
| `--select id=user "Priya"` | Pick a dropdown option (by partial text) before scanning, e.g. a user or tenant switcher. |
| `--merge` | The file exists: keep your renames and edits, and append only elements that aren't in it yet. |
| `--force` | Overwrite the existing file. |
| `--print` | Show the YAML without writing it. |
| `--no-frames`, `--no-shadow` | Leave the content of iframes, or of web components, out of the scan. |
| `-Denv=qa -Dbrowser=edge` | Any config override. |

Rename elements freely after generating. Steps only use the names.

### The command line

`generate-page.ps1` (`.bat`, `.sh`) runs the accelerator's command line on the project's classpath. Each tool is a command; `<command> --help` lists its options, and the flag style below (`--url ... --crawl`) still works:

| Command | Does |
|---|---|
| `scan --url /login --name Login` | One page into its page file |
| `crawl --url / --max-pages 10` | Follows links; a page file per page |
| `explore --url /` | Crawls and clicks menus, tabs and dialogs too |
| `watch --url /` | You use the app; every page you open gets a page file |
| `pick [/page]` | You click elements in the browser; only those are added to the page's file |
| `record --url /login --name "Sign in"` | Records a feature |
| `diff --url / --crawl` | What changed since the page files were written; writes nothing (see *What a crawl tells you*); exit code 1 if an element is missing |
| `flows` | A navigation feature from the last crawl's or watch's graph; `--test` writes it as a TestNG class |
| `coverage` | Which page files and elements no feature or page object uses |
| `validate [dir]` | Checks the page files; exit code 1 on errors |
| `migrate [dir]` | Brings page files to format version 2 |
| `data [dir] [--page Checkout]` | Test data from the page files' `rules:`: `testdata/<page>.csv` with a valid row and one row per rule (see *Test data from page rules*); an existing file is kept without `--force` |
| `heal` | Applies `target/healing-report.json` to the page files; `--pr` does it on a new branch, commits, pushes and opens a pull request (`gh`) |
| `stability` | How likely each element's primary locator is to break, 0-100, weakest first (`target/locator-stability.md`); `--min 60` fails a pipeline below it |
| `codegen <dir> --package com.acme.pages` | Page objects (and `--feature` files) from page files |

Without Maven, `java -jar accelerator-cli-<version>-all.jar <command> ...` does the same from a test project's folder: it reads `config/`, `pages/` and test data from `src/test/resources` and the compiled classes from `target/`. Add jars or folders (a custom sign-in strategy, say) with `-Daccelerator.classpath=...` before `-jar`.

### Crawl settings: crawl.yaml

A crawl you run again (nightly, or before a release) belongs in a file you can review. `crawl`, `explore`, `--urls` and `--sitemap` runs read `crawl.yaml` from the project folder when it is there, or the file `--config <file>` names. Options on the command line win over the file, and an unknown key is an error.

```yaml
start: [/home, /orders]           # pages to start from, in order
maxPages: 50
maxDepth: 3                       # links away from a start page (1 = the pages it links to)
maxMinutes: 20                    # stop after this long; the report is still written
delayMs: 500                      # pause before each page, to be gentle with a shared environment
workers: 3                        # browsers visiting pages at once
allow: ["^/app/"]                 # only urls (after base.url) matching one of these regular expressions
block: ["/admin/", "[?]print="]   # never these, on top of sign-out, delete and download urls
risky: [publish, book]            # never clicked by explore, on top of delete, pay, submit, sign out ...
follow: nav                       # where links are collected
scope: main                       # what is scanned on each page
explore: true
exploreClicks: 25
```

The same limits exist as options: `--max-depth`, `--max-minutes`, `--delay`, `--allow`, `--workers`.

`--workers 3` visits pages with three browsers at once (`crawl`, `--urls`, `--sitemap`, `diff`; not `explore`, which clicks through one browser). The first browser opens the start page and runs the sign-in actions; the others start with its cookies, localStorage and sessionStorage, so they are signed in too. Each page line in the console says which browser visited it, and two pages with the same name are written one after the other. Pages left out by `block`, `allow` or the depth limit are listed in `target/crawl-report.md` (and `crawl-report.html`) with the reason.

When `explore` clicks something that replaces the page's heading and most of its fields at the same address (a wizard step, another view of a single-page app), that state gets a page file of its own, named after the page and the new heading ("Checkout" -> "Checkout Payment"), instead of being merged into the page's file.

### What a crawl tells you

Every `crawl`, `explore`, `watch`, `--urls` and `--sitemap` run writes these to `target/`, next to `crawl-report.md`:

| File | What it is |
|---|---|
| `crawl-report.html` | A card per page: its screenshot (`crawl-shots/`, off with `--no-shots`), how it was found, what was written, and the pages it leads to |
| `crawl-graph.json` | How the pages connect: links `crawl` followed, clicks `explore` made (to other pages and to page states such as a wizard step), and the pages you went between in `watch` |

Three commands build on them:

- **`diff`** (or `--diff` on a scan or crawl) compares each page with its page file, found by url (a pattern such as `/orders/{id}` matches every record) or else by name, and writes nothing. It reports elements **missing** (no locator finds them; they may also only show in a dialog or after an action), **found by a fallback** (the first locator broke; tests still pass but slower, so run `heal` after a test run or fix the file), and **new** on the page. Results go to the console, `target/ui-diff.md` and the crawl reports. The exit code is 1 when an element is missing, so a nightly `.\generate-page.ps1 diff --url / --crawl --max-pages 50` can fail a pipeline when the UI changes under the tests. Elements in frames and elements with `${...}` locators aren't checked.
- **`common [dir]`** moves the elements most page files share (the menu, the header) into `common.yaml` and removes them from the pages, from the files and fingerprints alone: the same first locator on 80% of the files and, where fingerprints exist, the same text at the same place. `--dry-run` shows what would move and why the rest stays; page object calls are listed with `common()`. Scans then leave out what `common.yaml` has (`generator.common.skip=false` keeps it). `watch` and `pick` offer the same when they end; only `y` moves anything.
- **`extension`** writes Pick and Capture as a Chrome and Edge extension (Load unpacked): use them in your own signed-in browser, then copy or download a page file or a plain Selenium page object. Needs no Java where it is used.
- **`tidy-rows <file|dir>`** replaces entries that older scans wrote once per row (`Button 2`, `Button 3` ...) with one element per control, found by the row's text: `Edit row button` for `${name}`. Scans write rows, cards and list items that way from the start (`generator.rows=false` turns it off). Entries a test uses are listed and kept; `--dry-run` only says what would change.
- **`flows`** writes `src/test/resources/features/navigation.feature`: for each page the crawl reached from its start page, a scenario that takes the shortest way there by links and clicks, and checks each page on the way. Clicks use the page file's element when its name or a `link=`/`text=` locator matches the link's text, and an inline locator (`link=Trips`) otherwise. During `watch`, a click that opens another page is recorded with the element's locators, and matched to the page file (or `common.yaml`) by them. Pages without a page file and visits (a typed address, the back button) aren't used. An existing feature is kept unless `--force`.
- **`flows --test`** writes the same ways as a TestNG class, `NavigationTest`, with the page objects `codegen` wrote: a `reach<Page>()` test per page that clicks the way there with `click...()` methods and checks each page with `whenLoaded()`. It extends `SignedInTest` when the project has a sign-in page. Written once; `--force` writes it again, `--class` names another class.
- **`coverage`** writes `target/coverage.md`: for each page file, the features that name it (`I am on`/`should be on`/`working on the "..." page`) and the page objects that use it (`pageFile()`, `ObjectRepository.element/page`); the elements no feature or Java source names as a quoted string; and the pages the last crawl found that have no page file.

## Code: page object + TestNG

```java
public class LoginPage extends BasePage {
    private final SmartElement username = SmartElement.of("Username", By.id("username"));
    private final SmartElement login    = SmartElement.of("Login button",
            By.cssSelector("button[type='submit']"),       // primary
            By.xpath("//button[contains(.,'Login')]"));     // fallback, used if primary breaks

    @Override protected String path() { return "/login"; }

    public SecureAreaPage loginAs(String user, String pass) {
        username.fill(user);
        password.fillSecret(pass);   // value hidden in logs/report
        login.click();               // waits until visible, still, uncovered and enabled; a real click
        return new SecureAreaPage();
    }
}
```

`SmartElement` acts the way Playwright does: it finds the element again on every call, waits until it can take the action (visible, not moving, not covered, enabled; editable for typing), never clicks with JavaScript unless you say `force()`, fails when a locator matches two elements (`nth:` says which one is meant), and names the reason when it gives up (`covered by <div.modal-backdrop>`). It waits for its element, not for the page's requests. Besides `click`, `fill`, `select` (native and custom dropdowns) and the reads (`text()`, `value()` ...), it has:
- `selectContaining("PRJ-ORBIT")`: picks the first option containing the text, and waits for options that load from an API.
- `fill("2026-12-01")` on date, time and range inputs sets the value directly, since typed keys depend on the browser's locale.
- `check()` / `uncheck()`: click only if the box isn't already in that state.
- `isVisible()` (now), `waitUntilVisible(s)` / `waitUntilHidden(s)`, and assertions that retry: `shouldHaveText`, `shouldBeHidden`, `shouldHaveCount` ...

See `docs/design/smart-element.md`.

`SmartElement` is the default of two engines behind the `PageElement` interface. `StandardElement` acts first, the way plain Selenium does, and retries what WebDriver refuses (covered, hidden, replaced, read-only): cheaper, without the movement, `aria-disabled` and editable checks. Switch with `element.engine=standard`, `engine: standard` in a page file or on one element, or `element.standard()`; measure first with `element.timing=true`, and try `actionability.stable=false` before switching. See `docs/design/standard-element.md`.

`BasePage.refreshUntilVisible(element)` reloads until the element appears. Use it for work the server finishes in the background. The Cucumber steps use these same methods. `../traveldesk-ui-tests` has a complete page-object suite (`mvn test -Ptestng`).

**Locators from the YAML page files.** A page object can read its elements from the same `pages/<name>.yaml` files the Cucumber steps use, instead of declaring `By` locators. Then one file holds each locator, and the generator's output serves both styles:

```java
public class LoginPage extends BasePage {
    @Override protected String pageFile() { return "Login"; }      // pages/login.yaml; its url becomes path()

    private final PageElement username = element("Username");
    private final PageElement login    = element("Login button");  // primary + fallbacks from the file

    PageElement row(String orderId) {                               // ${orderId} in the locator
        return element("Order row", "orderId", orderId);
    }
}
```

Lookup is the same as in steps: the page's file, then `common.yaml`, and `"Other Page > Element"` for another page. An unknown name fails when the page object is created, and the error lists the known names. Outside a page class, use `ObjectRepository.element("Login", "Username", Map.of())`.

When a fallback locator is used, the run logs a `SELF-HEAL` warning and marks the step in Allure, so the locator can be fixed before the fallback breaks too.

## Data-driven tests

Keep test data in files under `src/test/resources/testdata/`. CSV, Excel (`.xlsx`/`.xls`), JSON and YAML all work, and every format gives the same rows: column name to value.

**TestNG**: each row is one run of the test, and rows run in parallel.

```java
@Test(dataProvider = "testData", dataProviderClass = DataProviders.class)
@TestData(value = "testdata/logins.csv", where = "run=yes")
public void invalidLogin(String caseName, String username, String password, String expectedError) { ... }

@Test(dataProvider = "testData", dataProviderClass = DataProviders.class)
@TestData("testdata/logins.xlsx#Invalid")            // one Excel sheet
public void invalidLogin(LoginCase login) { ... }    // a record, filled from the columns by name
```

- **Parameters**: columns go to the parameters in order. Columns are matched by name instead if you compile with `-parameters`. Extra columns, such as notes, are ignored.
- **Whole rows**: a single `Map` parameter gets the whole row. A single record or POJO parameter is filled by column name.
- **Types**: values become the parameter's type: numbers, booleans, enums in any case (`send_back`), and dates. An empty cell gives `null` for these types and `""` for text.
- **Filtering**: `where = "run=yes, env=qa"` keeps only the matching rows. Use `"testDataInOrder"` instead of `"testData"` to run the rows one after another.
- **Placeholders**: cells can hold the same placeholders as feature files: `PNR${random.number:5}`, `${today+14}`, `${config:base.url}`, `${env:APP_PASSWORD}`. They are resolved when the row is read.
- **Outside a data provider**: `DataSource.row("testdata/bookings.csv", "flight", Booking.class)` reads one row, found by its first column. `DataSource.rows(file)` reads them all.

**Cucumber**: a step loads a row (found by its first column) into scenario variables:

```gherkin
Scenario Outline: Invalid login: <case>
  Given I use the test data "<case>" from "testdata/logins.csv"
  When I enter "${username}" into "Username"
  ...
  Examples:
    | case           |
    | wrong-user     |
    | wrong-password |
```

With `... from "testdata/bookings.csv" as "flight"`, the columns are stored as `${flight.vendor}`, `${flight.totalCost}` and so on. Use this when a scenario loads several rows.

### Test data from page rules

A page file's `rules:` (written by the scanner from what each field declares, or by hand) are enough to make test data. `.\generate-page.ps1 data` writes `src/test/resources/testdata/<page>.csv` for each page with fields:

```
key,expect,rule,email,Username,Zip,Terms
valid,valid,,ann.lee.2612061958-ofuv.1@example.com,ann.lee,655198,true
email empty,invalid,email: required,,ann.lee,655198,true
Username too short,invalid,Username: minLength 3,ann.lee.2612061958-ofuv.1@example.com,an,655198,true
Zip wrong format,invalid,Zip: pattern [0-9]{6},ann.lee.2612061958-ofuv.1@example.com,ann.lee,x,true
Terms not ticked,invalid,Terms: required,ann.lee.2612061958-ofuv.1@example.com,ann.lee,655198,false
```

- **Fields** are the page's own elements whose `kind` takes a value (field, dropdown, checkbox, radio), and elements with `rules:` but no kind. Read-only fields and file inputs are left out.
- **Columns** are named by an element's `data:`, or its name. Filling a form from a row matches a column to an element by either.
- **The valid row** guesses each value from the name (an e-mail address for "Email") and makes it fit `required`, `minLength`, `maxLength`, `pattern`, `min`/`max` (numbers and dates) and `options`. A pattern it can't fill is left empty with a note.
- **Each other row** breaks one rule of one field and keeps the rest valid: empty (required), too short, too long, wrong format, below min, above max, not ticked.
- **Edit the file freely**: `data` doesn't write it again unless `--force`. `record` also writes the values it saw to `testdata/<scenario>.csv`, row `recorded`.

Use the rows like any test data (`I fill in the form with the test data "Zip wrong format" from "testdata/sign-up.csv"`, or `fillFrom(row)` in a data provider). Two more uses need no file:

| Cucumber | Page object | Does |
|---|---|---|
| `When I fill in the form with valid data` | `page.fillWithValidData()` | Fills every field with the valid row's values (stored as variables named like the elements) |
| `Then the form should enforce its rules` / `Then "Zip" should enforce its rules` | `page.assertRulesEnforced()` | Puts each breaking value into its field and expects the field to be invalid (the browser's validation, or `aria-invalid="true"`); a `maxLength` field may also cut the text. The valid values must be accepted. The form is not sent; it ends with valid values. Fails listing every rule not enforced, e.g. `'Nickname' accepts '-' (Nickname: pattern [a-z]+)` |

**File details**
- **CSV**: the first line is the header. Quoted fields may hold commas, and blank lines and lines starting with `#` are skipped.
- **Excel**: the first row is the header. Cells are read as displayed (`9000`, not `9000.0`) and formulas are evaluated.
- **JSON and YAML**: a list of objects, or an object of named objects. In the second case each name becomes the first column, `key`.
- **Where files are found**: on the classpath first, then as a path relative to the project folder.

## Selenium Grid in Docker

`docker/docker-compose.grid.yml` starts a Selenium Grid 4 hub with Chrome, Firefox and Edge nodes:

```powershell
docker compose -f docker/docker-compose.grid.yml up -d --wait            # whole Grid
docker compose -f docker/docker-compose.grid.yml up -d --wait selenium-hub chrome   # one browser
mvn test -Dgrid.url=http://localhost:4444 -Dthreads=4
docker compose -f docker/docker-compose.grid.yml down
```

- **Capacity**: `MAX_SESSIONS=4` sets sessions per node (default 2), and `--scale chrome=3` adds nodes. Keep `-Dthreads` at or below the total.
- **Watch a test live**: open http://localhost:4444, click a session's camera icon, and enter the password `secret`. Sessions are named after the test or scenario.
- **Run everything in containers**, Grid and tests together. Reports land in `./target`, and the exit code is the test result:
  ```powershell
  docker compose -f docker/docker-compose.grid.yml --profile tests up --build --exit-code-from tests
  ```
  Choose what runs with `TEST_ARGS="-Pbdd -Dcucumber.filter.tags=@smoke"`, `BROWSER=firefox` and `THREADS=6`.
- **Grid readiness**: tests wait for the Grid to report ready (`grid.wait.seconds`, default 90) before the first session, so CI can start the Grid and the tests at the same time. If it never becomes ready, the run stops with one clear message.
- **File uploads** work on the Grid: files are sent from the test machine to the remote browser.
- **Versions**: keep `SELENIUM_TAG` in the compose file on the same Selenium version as `selenium.version` in `pom.xml`.

## CI pipelines

| File | System | Runs |
|---|---|---|
| `.github/workflows/ui-tests.yml` | GitHub Actions | Push, PR and manual runs: Chrome. Nightly: Chrome, Firefox and Edge. Each suite and browser is a separate parallel job; the results are merged into one Allure report artifact. |
| `Jenkinsfile` | Jenkins | Parameterized (suite, browser or "all", environment, tags, threads) plus a nightly cron. Publishes JUnit results and the Allure report (Allure plugin). |
| `azure-pipelines.yml` | Azure DevOps | Push, PR and nightly runs; one job per browser. Publishes test results and pipeline artifacts. |

All three use the same flow: start the Grid with `docker compose up --wait`, run Maven, publish the results, then stop the Grid. On failure, the Grid logs are saved as `target/grid.log`.

**Settings through environment variables:** any config key can be set as `UI_<KEY>`, with dots turned into underscores. For example, `UI_GRID_URL`, `UI_BROWSER`, `UI_ENV=qa`, or `UI_APP_PASSWORD` from a CI secret. Lookup order: `-D` > `UI_*` env var > `{env}.properties` > `default.properties`.

**Results from several browsers in one report:** each Allure result is tagged with its browser (a parameter, plus the Suites grouping), so the same test from Chrome and Firefox shows up as two results instead of one overwriting the other.

## Production features

| Need | How | Settings |
|---|---|---|
| Secrets | `Secrets.get("app.password")`, `${secret:app.password}` in features. Read from `-D`/`UI_*` env vars, a secrets folder, HashiCorp Vault or your own `SecretProvider`. | `secrets.providers`, `secrets.dir`, `vault.*` |
| Masking | Secrets, `typeSecret` text, secret-named config keys and data columns (`password`, `token`, ...) show as `******` in Allure, page sources and logs. | `report.mask.keys` |
| Test users and sign-in | `Auth.signInAs("admin")`, `Given I sign in as user "admin"`. Signs in through the UI once per user, then copies the session into later browsers. TOTP one-time codes for MFA accounts. | `users.<alias>.username`, secrets `users.<alias>.password` / `.totp`, `auth.*` |
| Test data through the API | `ApiClient.create().post(...)`, `Cleanup.register("Delete x", () -> ...)` runs after the test, newest first. Steps: `I call the API "POST" "/api/x" with:`, `I delete "/api/x/${id}" through the API after the scenario`. | `api.base.url`, `api.token` (secret), `api.header.*` |
| Unique names | `${run.id}`, `RunContext.uniqueName("order")` | `run.id` (CI build number) |
| Flaky tests | A pass after a retry is marked flaky in Allure and listed in `target/run-summary.md`. `@Quarantined(reason = "JIRA-1", until = "2027-01-31")`, `quarantine.tests`, or `@quarantine` turn failures into skips until the date. | `retry.count`, `quarantine.tests` |
| Logs | Each Allure result has its own "Test log"; console lines show the test name. | |
| Run summary | `target/run-summary.md` and `.json`; posted to Slack or Teams. | `notify.webhook.url` (secret), `notify.on`, `report.url` |
| Cloud browsers | `grid.url` = the provider's hub, options as `cap.*`: `cap.bstack:options.os=Windows`, `cap.sauce:options.accessKey=${secret:sauce.key}`. Safari supported. | `cap.*`, `grid.skip.status.check` |
| Mobile emulation | Chrome/Edge: `mobile.emulation=Pixel 7` or `390x844@3`. | `mobile.emulation` |
| Downloads | `Downloads.waitFor("orders-*.csv")`: each browser has its own folder; works on Grid. | `timeout.download` |
| Network stubs | `Network.stubJson("/api/orders", 200, "[]")`, `Network.block("analytics")` (Chrome/Edge). | |
| Two users at once | `DriverManager.switchTo("approver")`, `inBrowser("approver", () -> ...)`; step `I switch to the browser "approver"`. | |
| Tabs | `DriverManager.openTab("/reports")`, `switchToTab("Reports")`. | |
| Shadow DOM | `shadow=app-shell >> user-menu >> button.sign-out` in page files and steps. | |
| Self-healing | When every locator fails, the element is found by its recorded fingerprint (text, attributes, label, position); look-alikes are rejected. `target/healing-report.md` lists what healed; `.\generate-page.ps1 heal` updates the page files (`heal --pr`: on a branch, as a pull request). Heals you apply teach it which parts of a fingerprint hold in your app (`healing-history.json` next to the fingerprints: ids that change every release count for less), and `stability` scores the locators that are likely to break next. | `healing.*` |
| App-aware waits | After navigation: waits for requests in flight, jQuery/Angular and a quiet DOM. Actions wait for their element to be actionable, not for requests (`waitFor:` in the page file waits for one). | `wait.dom.quiet.ms`, `wait.ignore.urls`, `timeout.action` |
| Browser errors | JavaScript errors and failed requests are attached to every test; optionally fail it. | `browser.errors.*` |
| WebDriver BiDi | On by default for Chrome, Edge and Firefox (local and Grid): the accelerator's scripts are in every page before the page's own (Firefox included), the browser reports exceptions, console errors and failed requests itself (page loads and form posts too, and they survive leaving the site), `waitFor: api` watches the browser's network, and the recorder and watch get events as they happen instead of polling. Safari, or `browser.bidi=false`: the DevTools Protocol and polling. | `browser.bidi`, `cap.webSocketUrl` |
| Replay | Failed tests get a "Replay" attachment: frames, actions, requests and errors in one page. | `replay` |

## Authoring tools

| Need | How |
|---|---|
| New project | `mvn archetype:generate -DarchetypeGroupId=com.accelerator -DarchetypeArtifactId=selenium-accelerator-archetype -DarchetypeVersion=1.0.0-SNAPSHOT -DgroupId=com.acme -DartifactId=acme-ui-tests -Dpackage=com.acme.ui -DbaseUrl=https://qa.acme.example` (install `archetype/` first) |
| Record a scenario | `.\generate-page.ps1 --record --url /login --name "Sign in"`: use the app, press Enter, get a feature and new page elements |
| Pages you navigate yourself | `.\generate-page.ps1 --url / --watch --scope main`: use the app in the browser; every page you open gets a page file, forms and dialogs that open on the same page are added by themselves, and Pick or Capture in the panel at the side of the window adds anything else. Finish with `q` + Enter or by closing the browser |
| Many pages at once | `.\generate-page.ps1 --url / --crawl --max-pages 10`; add `--explore` to click buttons, menus, tabs and dialogs too (risky actions are never clicked); pages without links to them: `--sitemap`, or `--urls pages.txt` (e.g. from OWASP ZAP or Katana). Each run writes `target/crawl-report.md` and `target/crawl-urls.txt`; `--save-urls src\test\resources\pages\urls.txt` keeps the list for `--urls ... --merge` later |
| Page objects and features from page files | `.\generate-page.ps1 codegen src\test\resources\pages --package com.acme.pages --feature` |
| Check page files | `.\generate-page.ps1 validate` (`migrate` brings old files to version 2); in a test `com.accelerator.model.PageFileValidator.assertValid(Path.of("src/test/resources/pages"))`; IDE autocomplete from `schemas/page.schema.json` (VS Code with the YAML extension finds it by itself; IntelliJ: map it once under Settings → Languages & Frameworks → Schemas and DTDs → JSON Schema Mappings, directory `src/test/resources/pages`) |
| Widgets | `DatePicker`, `Autocomplete`, `Modal`, `Toast`, `DataGrid` (virtualised grids), `RichTextEditor`, `FileDropZone`, each with Cucumber steps |
| Test data | `${fake:fullName}`, `Fake.email()`, `Fake.fill(Customer.class)`; `Database.of("main").insertAndCleanUp(...)` |
| Email and SMS codes | `Mailbox.get().waitFor(MailQuery.to(address).subject("code")).code()` (Mailpit, Microsoft Graph, IMAP); `SmsInbox.waitFor(number, "code")` (Twilio) |

The framework checks itself with `.\run-checks.ps1` (Windows; three processes at once) or `mvn verify "-Pframework,quality" -Dheadless=true` from the root; while you work, `.\run-checks.ps1 -Quick` runs the unit tests and a few browser tests. `-o` and other arguments go to Maven. The full run has: unit tests in every module, browser tests against a local site in `accelerator-tests`, SpotBugs, and one coverage report over all modules (`accelerator-tests/target/site/jacoco-aggregate`). See `RELEASING.md` for versions and publishing, and `CHANGELOG.md` for what changed.

## Notes

- Only one Allure adapter is active per run (TestNG by default, Cucumber with `-Pbdd`). Otherwise each scenario would be reported twice.
- Chrome and Edge password-manager and breach-warning popups are disabled. They swallow clicks after a login.
- Keep real secrets out of files: use `${secret:app.password}` in features, `UI_APP_PASSWORD` in CI, or a secret store.

## Roadmap

1. ~~Generic Cucumber step library~~ (done)
2. ~~Page YAML generator~~ (done)
3. ~~Fingerprint-based self-healing (score attributes, text and position instead of fixed fallbacks)~~ (done, with app-aware waits, browser errors and replay)
4. ~~CI templates and Docker Grid~~ (done)
5. ~~API hooks for test data setup and teardown~~ (done)
6. AI-assisted test generation from manual test cases
7. ~~Project template, recorder, generator v2, components, test data, email/SMS~~ (done: phase 2)
8. Accessibility checks (axe-core), visual comparison, Appium, API module (WebDriver BiDi: done, AutoCrawl merge phase 3)
