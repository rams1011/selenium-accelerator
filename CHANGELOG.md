# Changelog

All notable changes to the accelerator. Versions follow [Semantic Versioning](https://semver.org):
a **major** version may need changes in test projects, a **minor** version adds features, a **patch** fixes bugs.
Each release lists what test projects must change under "Upgrade notes".

## [Unreleased]

### Added (roadmap phase 2: faster authoring)
- **Project template**: `selenium-accelerator-archetype` (folder `archetype/`) creates a ready project with pom,
  suites, a sample page file, feature, page object and tests, a page-file check, generator scripts for Windows and
  macOS/Linux, the page file schema and a GitHub workflow: `mvn archetype:generate -DarchetypeArtifactId=selenium-accelerator-archetype ...`.
- **Page file schema and checks**: `schemas/page.schema.json` gives autocomplete and checks in VS Code and IntelliJ
  (generated files carry the `yaml-language-server` line). `generate-page --validate` and
  `PageFileValidator.assertValid(...)` find duplicate names, misspelled prefixes (`ccs=`), invalid XPath, unclosed
  `${...}`, two names for one locator and clashes with common.yaml.
- **Recorder**: `generate-page --record --url /login --name "Sign in"` turns clicks, typing and selections into a
  feature and adds new elements to the page files, reusing existing element names; passwords become
  `${secret:recorded.password}`.
- **Generator v2**: `--crawl` (`--max-pages`, `--follow <css>` to only follow links in e.g. the menu) writes page
  files for every page reachable from the first one; `--scope` limits the scan, not the links, and a page without
  the scope element is skipped instead of ending the crawl; `--urls <file>` scans a list of pages (e.g. exported
  from OWASP ZAP's AJAX Spider, Katana or Crawlee) and `--sitemap [url]` the pages in the sitemap (indexes and
  .xml.gz too), for pages no link leads to; `--explore` clicks buttons, menu items, tabs and router links on each
  page (never ones that look like delete, submit, save, pay, approve, sign out, download ...; more with
  `--explore-skip`, at most `--explore-clicks` per page): new addresses become pages, dialogs and tabs are merged
  into the page file; hash routes (`#/orders`) count as pages; every multi-page run writes
  `target/crawl-report.md` (each page with how it was found and what happened, leftovers, urls left out, what
  --explore didn't click) and `target/crawl-urls.txt`, and `--save-urls <file>` keeps the list with the project for
  `--urls <file> --merge` later;
  `--code <file|dir> --package ... [--feature]` writes Java page objects and feature skeletons from page files.
- **Components**: `DatePicker` (native, typed, calendar pop-ups), `Autocomplete`, `Modal`, `Toast`, `DataGrid`
  (ARIA grids incl. AG Grid, with scrolling through virtualised rows), `RichTextEditor` (contenteditable and iframe
  editors), `FileDropZone`, with Cucumber steps for each.
- **Test data**: `Fake` (Datafaker: `${fake:fullName}`, unique `Fake.email()`, `Fake.fill(Customer.class)` for
  records and POJOs), `Database` (JDBC: query, insert with automatic cleanup) and database steps.
- **Email and SMS**: `Mailbox` (Mailpit, Microsoft Graph, IMAP) and `SmsInbox` (Twilio) with `code()` and
  `link(...)`, `Mailbox.uniqueAddress()`, and steps for codes and links.

### Changed
- New dependencies: Datafaker 3.0.0 and Angus Mail 2.0.3 (Jakarta Mail). Tests only: H2 and GreenMail.
  Projects that call Datafaker directly (`Fake.faker()`): in 3.0, `internet().username()` and
  `internet().password(...)` moved to `credentials()`.

### Added (roadmap phase 1: fewer broken tests)
- **Fingerprint self-healing**: while locators work, each element's fingerprint (attributes, text, label,
  surroundings, position) is recorded in `src/test/resources/fingerprints/<page>.json`. When every locator fails,
  the best-matching element is used if it scores at least `healing.threshold` (0.6) and leads the runner-up by
  `healing.margin` (0.1), so a look-alike is never clicked. The page generator records fingerprints too.
- **Healing report and YAML fix**: `target/healing-report.md/.json` lists every element that healed (fallback or
  fingerprint) with the locator to use; `generate-page --heal` writes it into the page files (`--print` to
  preview). Healed elements are also listed in the run summary.
- **Application-aware waits**: `Waits.pageReady()` waits for requests in flight (fetch and XHR), jQuery and
  Angular, and a quiet DOM; every element action first waits while the application is busy (`wait.app.idle`).
- **Browser errors**: JavaScript exceptions, unhandled rejections, failed requests, `console.error` and failed
  resources are collected per test and attached as "Browser errors"; `browser.errors.fail=true` fails the test.
- **Replay**: failed tests get a "Replay" attachment: screencast frames (Chrome/Edge; a screenshot per action
  elsewhere), every action with timing and url, the page's requests and errors (`replay=on-failure|always|off`).

### Upgrade notes
- Commit `src/test/resources/fingerprints/` with the page files. In CI set `healing.store.update=false`.
- Pages with long polling or analytics requests that never finish: list them in `wait.ignore.urls`.

## [1.0.0] - not yet released

First release for production use.

### Added
- **Release and distribution**: real versions, publishing to a Maven repository (`mvn deploy -Prelease`, or push a
  `v*.*.*` tag), sources and Javadoc jars, Maven/Java version enforcement, this changelog and `RELEASING.md`.
- **Framework checks**: unit tests and browser tests against a local site (`mvn verify -Pframework`), no outside
  network. SpotBugs and JaCoCo coverage (`-Pquality`) and a PR workflow (`framework-checks.yml`).
- **Security**: weekly OWASP dependency check (`-Psecurity`), Dependabot for Maven, Actions and Docker images.
- **Secrets**: `Secrets.get(name)` and `${secret:name}` read from config/environment, a secrets folder or
  HashiCorp Vault, or your own `SecretProvider`. Every secret, `typeSecret` value, secret-named config key and
  secret-named data column is masked in Allure (parameters, steps, failure messages), page sources and logs.
- **Test data lifecycle**: `ApiClient` for creating data through the application's API, `Cleanup.register(...)`
  undo actions run after each test or scenario, `${run.id}` / `RunContext.uniqueName(...)`, and API steps
  (`I call the API ...`, `I delete ... through the API after the scenario`).
- **Sign-in**: `Auth.signInAs("alias")` and `I sign in as user "alias"`. Users from `users.<alias>.*`, passwords
  and TOTP keys as secrets, `FormSignIn` (including identity-provider screens and one-time codes) or your own
  `SignInStrategy`. The session is captured once and reused by later browsers.
- **Flaky tests**: a pass after a retry is marked flaky in Allure and listed in the run summary.
  `@Quarantined(reason, until)`, `quarantine.tests` and `@quarantine` report failures as skipped until a date.
- **Per-test logs**: each Allure result has its own "Test log"; console lines show the test name.
- **Run summary and notifications**: `target/run-summary.md/.json`, posted to Slack or Teams
  (`notify.webhook.url`). Allure history kept between CI runs for trend charts.
- **Browsers**: `cap.*` capabilities for cloud providers (BrowserStack, Sauce Labs, LambdaTest), Safari, Chrome/Edge
  mobile emulation (`mobile.emulation`), downloads (`Downloads.waitFor`, locally and on Grid), network stubs
  (`Network.stubJson`, Chrome/Edge), several browsers per test (`DriverManager.switchTo("approver")`), tabs
  (`openTab`, `switchToTab`) and shadow DOM locators (`shadow=host >> inner`).

### Changed
- Selenium 4.27 to 4.54 (current browsers no longer log "Unable to find CDP implementation"), Grid images to
  4.54.0, TestNG 7.12, Jackson 2.23, AspectJ 1.9.27.
- The run label `%X{test}` and secret masking in `logback.xml`. Projects with their own `logback.xml` should add the
  `conversionRule` for `MaskingMessageConverter` (see the upgrade notes).
- `DriverManager` holds several named browsers per thread; `getDriver()` returns the current one.

### Upgrade notes
- Projects with their own `logback.xml`: add
  `<conversionRule conversionWord="msg" converterClass="com.accelerator.secrets.MaskingMessageConverter"/>`
  and `%X{test}` to the pattern.
- Grid nodes: set `SE_NODE_ENABLE_MANAGED_DOWNLOADS=true` to use `Downloads` on a Grid.
- The project-specific step `I am signed in as "<name>"` (if your project has one) does not clash with the new
  `I sign in as user "<alias>"`.
