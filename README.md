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
  utils/TestDataReader              JSON test data -> TestNG DataProvider
src/main/resources/config/          default.properties, qa.properties, ...

src/test/java/com/example/          samples (against the-internet.herokuapp.com)
  pages/, tests/                    TestNG style
  steps/, runners/CucumberRunner    project-specific steps, Cucumber runner
src/test/resources/
  features/                         .feature files
  pages/                            object repository, one YAML per page
```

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
- **Each element gets up to 3 locators**, each with a different strategy, so the self-healing fallbacks don't all break from one UI change.
- **Every locator is checked twice**: in the browser, and again through the same parser the steps use. A locator only goes in the file if it matches exactly one element.
- **Message areas** (flash, toast, error, result, `role=alert`, `aria-live`) are captured even while hidden or empty, because they fill in after an action and are what tests assert on.

| Option | Use |
|---|---|
| `--interactive` | Opens a visible browser and waits for Enter, so you can log in or open a dialog before the scan. |
| `--scope "#main"` | Scan one container only (skip header, footer, nav). |
| `--include fields,buttons` | Only some kinds: fields, buttons, links, tables, headings, messages. |
| `--wait-for ".grid-loaded"` | Wait for an element before scanning (single-page apps). |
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

When a fallback locator is used, the run logs a `SELF-HEAL` warning and marks the step in Allure, so the locator can be fixed before the fallback breaks too.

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

## Notes

- Only one Allure adapter is active per run (TestNG by default, Cucumber with `-Pbdd`). Otherwise each scenario would be reported twice.
- Chrome and Edge password-manager and breach-warning popups are disabled. They swallow clicks after a login.
- Keep real secrets out of files: use `${env:APP_PASSWORD}` in features or pass `-Dapp.password=...`.

## Roadmap

1. ~~Generic Cucumber step library~~ (done)
2. ~~Page YAML generator~~ (done)
3. Fingerprint-based self-healing (score attributes, text and position instead of fixed fallbacks)
4. ~~CI templates and Docker Grid~~ (done)
5. API hooks for test data setup and teardown
6. AI-assisted test generation from manual test cases
