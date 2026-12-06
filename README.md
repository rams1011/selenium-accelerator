# Selenium UI Automation Accelerator (Java)

A reusable framework layer on Selenium 4 + TestNG + Cucumber + Allure. Tests can be written in two ways:

- **Low-code (Cucumber)**: write `.feature` files using the built-in [generic step library](STEPS.md), and describe pages in small YAML files. No Java is needed for most tests.
- **Code (TestNG)**: page objects plus TestNG tests, for complex flows.

Both share the same engine: waits, retries, self-healing locators, driver setup, failure evidence, reporting and parallel runs.

## Layout

```
src/main/java/com/accelerator/      <- the accelerator (reusable library)
  config/ConfigManager              layered config: default -> {env} -> -Dkey=value
  driver/DriverFactory, DriverManager   local/Grid browsers, ThreadLocal for parallel runs
  core/SmartElement                 locator wrapper: auto-wait, retry, fallback locators (self-healing), Allure steps
  core/Waits, Verify                explicit waits; assertions that retry until timeout
  base/BasePage, BaseTest           page/test parents (navigation, frames, windows, alerts, browser lifecycle)
  components/WebTable, Dropdown     reusable UI widgets
  bdd/steps/                        generic Cucumber steps (navigation, actions, checks, tables, variables)
  bdd/repository/                   YAML object repository + locator parser
  bdd/context/                      per-scenario state, ${placeholder} resolver
  bdd/hooks/BrowserHooks            browser per scenario, evidence on failure
  generator/PageGenerator           scans a page, writes its YAML (run via generate-page.ps1)
  listeners/                        TestNG logging, retry, Allure failure evidence
  data/                             data-driven tests: CSV, Excel, JSON, YAML -> TestNG parameters or Cucumber variables
src/main/resources/config/          accelerator-defaults.properties (framework defaults, in the jar)

src/test/resources/config/          the samples' own default.properties, qa.properties
src/test/java/com/example/          samples (against the-internet.herokuapp.com)
  pages/, tests/                    TestNG style
  steps/, runners/CucumberRunner    project-specific steps, Cucumber runner
src/test/resources/
  features/                         .feature files
  pages/                            object repository, one YAML per page
```

## Using it in a project

Install it once (`mvn install -DskipTests`), or publish it to your Maven repository. Then depend on it from a separate test project. `../traveldesk-ui-tests` is a complete example.

```xml
<dependency>
  <groupId>com.accelerator</groupId>
  <artifactId>selenium-accelerator</artifactId>
  <version>1.0.0-SNAPSHOT</version>
</dependency>
<dependency>  <!-- Cucumber projects; use allure-testng for TestNG projects -->
  <groupId>io.qameta.allure</groupId>
  <artifactId>allure-cucumber7-jvm</artifactId>
  <version>2.29.0</version>
</dependency>
```

The project contains:

- `src/test/resources/config/default.properties`, with at least `base.url`
- `features/` and `pages/`
- a runner whose glue is `com.accelerator.bdd` plus your own steps package
- the surefire configuration (AspectJ agent, threads), copied from `../traveldesk-ui-tests/pom.xml`
- a copy of `generate-page.ps1` (or `generate-page.bat` for cmd), which works unchanged there

Settings are layered: `accelerator-defaults.properties` (in the jar) < your `default.properties` < `config/<env>.properties` < `UI_*` env vars < `-D`.

## Run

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
  4. visible text, then placeholder
  5. scoped CSS, then stable class
  6. text-anchored XPath
  7. position (last resort, marked `# REVIEW`)

  Ids that look auto-generated (`ember123`, `:r1:`, UUIDs, long numbers) are skipped.
  When the same text appears more than once (a "My trips" heading and a "My trips" link), the text locator is qualified by tag (`//a[...]`), then by the page region (`//aside//a[...]`), before falling back to position. Position-based paths start from a landmark such as `main` or `aside`, not from the SPA mount point (`#root`).
- **Records are skipped.** Repeated cards, rows and list items whose text holds a number (`TR-2026-50059 · Hotel`) are data, not page structure. Target them with a placeholder locator such as `${requestNo}` (see [STEPS.md](STEPS.md#object-repository)).
- **Each element gets up to 3 locators**, each with a different strategy, so the self-healing fallbacks don't all break from one UI change.
- **Every locator is checked twice**: in the browser, and again through the same parser the steps use. A locator only goes in the file if it matches exactly one element.
- **Message areas** (flash, toast, error, result, `role=alert`, `aria-live`) are captured even while hidden or empty, because they fill in after an action and are what tests assert on.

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
| `-Denv=qa -Dbrowser=edge` | Any config override. |

Rename elements freely after generating. Steps only use the names.

## Code: page object + TestNG

```java
public class LoginPage extends BasePage {
    private final SmartElement username = SmartElement.of("Username", By.id("username"));
    private final SmartElement login    = SmartElement.of("Login button",
            By.cssSelector("button[type='submit']"),       // primary
            By.xpath("//button[contains(.,'Login')]"));     // fallback, used if primary breaks

    @Override protected String path() { return "/login"; }

    public SecureAreaPage loginAs(String user, String pass) {
        username.type(user);
        password.typeSecret(pass);   // value hidden in logs/report
        login.click();               // waits, retries, falls back to JS click if intercepted
        return new SecureAreaPage();
    }
}
```

Besides `click`, `type`, `selectByText` and the reads, `SmartElement` has:
- `selectContaining("PRJ-ORBIT")`: picks the first option containing the text, and waits for options that load from an API.
- `setValue("2026-12-01")`: for date, time and range inputs, where typed keys depend on the browser's locale. React, Vue and Angular forms see the change.
- `check()` / `uncheck()`: click only if the box isn't already in that state.

`BasePage.refreshUntilVisible(element)` reloads until the element appears. Use it for work the server finishes in the background. The Cucumber steps use these same methods. `../traveldesk-ui-tests` has a complete page-object suite (`mvn test -Ptestng`).

**Locators from the YAML page files.** A page object can read its elements from the same `pages/<name>.yaml` files the Cucumber steps use, instead of declaring `By` locators. Then one file holds each locator, and the generator's output serves both styles:

```java
public class LoginPage extends BasePage {
    @Override protected String pageFile() { return "Login"; }      // pages/login.yaml; its url becomes path()

    private final SmartElement username = element("Username");
    private final SmartElement login    = element("Login button");  // primary + fallbacks from the file

    SmartElement row(String orderId) {                              // ${orderId} in the locator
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
| Self-healing | When every locator fails, the element is found by its recorded fingerprint (text, attributes, label, position); look-alikes are rejected. `target/healing-report.md` lists what healed; `.\generate-page.ps1 --heal` updates the page files. | `healing.*` |
| App-aware waits | Waits for requests in flight, jQuery/Angular and a quiet DOM after navigation and before every action. | `wait.dom.quiet.ms`, `wait.app.idle`, `wait.ignore.urls` |
| Browser errors | JavaScript errors and failed requests are attached to every test; optionally fail it. | `browser.errors.*` |
| Replay | Failed tests get a "Replay" attachment: frames, actions, requests and errors in one page. | `replay` |

## Authoring tools

| Need | How |
|---|---|
| New project | `mvn archetype:generate -DarchetypeGroupId=com.accelerator -DarchetypeArtifactId=selenium-accelerator-archetype -DarchetypeVersion=1.0.0-SNAPSHOT -DgroupId=com.acme -DartifactId=acme-ui-tests -Dpackage=com.acme.ui -DbaseUrl=https://qa.acme.example` (install `archetype/` first) |
| Record a scenario | `.\generate-page.ps1 --record --url /login --name "Sign in"`: use the app, press Enter, get a feature and new page elements |
| Pages you navigate yourself | `.\generate-page.ps1 --url / --watch --scope main`: use the app in the browser; every page you open gets a page file, forms and dialogs that open on the same page are added by themselves, and the Capture button (or Alt+Shift+C) adds anything else. Finish with `q` + Enter or by closing the browser |
| Many pages at once | `.\generate-page.ps1 --url / --crawl --max-pages 10`; add `--explore` to click buttons, menus, tabs and dialogs too (risky actions are never clicked); pages without links to them: `--sitemap`, or `--urls pages.txt` (e.g. from OWASP ZAP or Katana). Each run writes `target/crawl-report.md` and `target/crawl-urls.txt`; `--save-urls src\test\resources\pages\urls.txt` keeps the list for `--urls ... --merge` later |
| Page objects and features from page files | `.\generate-page.ps1 --code src\test\resources\pages --package com.acme.pages --feature` |
| Check page files | `.\generate-page.ps1 --validate`; in a test `PageFileValidator.assertValid(Path.of("src/test/resources/pages"))`; IDE autocomplete from `schemas/page.schema.json` (VS Code with the YAML extension finds it by itself; IntelliJ: map it once under Settings → Languages & Frameworks → Schemas and DTDs → JSON Schema Mappings, directory `src/test/resources/pages`) |
| Widgets | `DatePicker`, `Autocomplete`, `Modal`, `Toast`, `DataGrid` (virtualised grids), `RichTextEditor`, `FileDropZone`, each with Cucumber steps |
| Test data | `${fake:fullName}`, `Fake.email()`, `Fake.fill(Customer.class)`; `Database.of("main").insertAndCleanUp(...)` |
| Email and SMS codes | `Mailbox.get().waitFor(MailQuery.to(address).subject("code")).code()` (Mailpit, Microsoft Graph, IMAP); `SmsInbox.waitFor(number, "code")` (Twilio) |

The framework checks itself with `mvn verify "-Pframework,quality" -Dheadless=true` (unit tests, browser tests against a local site, SpotBugs, coverage). See `RELEASING.md` for versions and publishing, and `CHANGELOG.md` for what changed.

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
8. Accessibility checks (axe-core), visual comparison, WebDriver BiDi, Appium, API module (phase 3)
