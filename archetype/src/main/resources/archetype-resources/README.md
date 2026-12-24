# UI tests

Built on the Selenium accelerator: Cucumber features and TestNG page objects share one set of page files
(`src/test/resources/pages/*.yaml`), so a UI change is fixed in one place.

## Run

```
mvn test                                   # Cucumber features
mvn test -Ptestng                          # TestNG page-object tests
mvn test "-Dcucumber.filter.tags=@smoke"   # only @smoke scenarios
mvn test -Denv=qa -Dheadless=true          # config/qa.properties, no visible browser
mvn allure:serve                           # open the report
```

## Add a page

```
.\generate-page.ps1 --url /login --name Login                    # scan a page into pages/login.yaml
.\generate-page.ps1 --url / --crawl --max-pages 10               # several pages at once
.\generate-page.ps1 --watch --url /                              # use the app; every page you open is written
.\generate-page.ps1 pick                                         # click elements; only those are written
.\generate-page.ps1 --record --url /login --name "Sign in"       # record a scenario by using the app
.\generate-page.ps1 --code src\test\resources\pages --package <your package>.pages --test --feature
.\generate-page.ps1 --validate                                   # check every page file
.\generate-page.ps1 --heal                                       # apply locators that healed in the last run
```
(`generate-page.bat` with the same arguments from cmd; `./generate-page.sh` on macOS and Linux.)

`--code` writes two classes per page, as for the sample `HomePage`: `HomePageBase` has a field and methods per
element (`enterX`, `selectX`, `clickX`, `xText()`, `isLoaded()`, `open()`) and is rewritten on every run, so it
follows the page file; `HomePage extends HomePageBase` is written once, for your own methods. `--test` adds a
TestNG test per page (written once), `--feature` a Cucumber feature.

Names of people, customers or products from your test data, listed in
`src/test/resources/generator/data-values.txt`, are never used as element names: an element in a list that shows
one gets a `${name}` locator instead. Record numbers, e-mail addresses, amounts and dates are recognised by
themselves.

## Layout

| Path | What |
|---|---|
| `src/test/resources/pages/` | Page files: element names and locators. Commit `src/test/resources/fingerprints/` with them (self-healing). |
| `src/test/resources/features/` | Cucumber features |
| `src/test/java/.../pages/` | Page objects: generated `<Page>Base` classes and your own `<Page>` classes |
| `src/test/java/.../tests/` | TestNG tests (`BaseTest`) |
| `src/test/java/.../steps/` | Steps for this application |
| `src/test/resources/generator/data-values.txt` | Test data the page generator keeps out of names and locators |
| `src/test/resources/config/` | `default.properties` and one file per environment |
| `schemas/page.schema.json` | Autocomplete and checks for page files. VS Code (YAML extension) finds it by itself; in IntelliJ map it once: Settings → Languages & Frameworks → Schemas and DTDs → JSON Schema Mappings → +, this file, version 7, directory `src/test/resources/pages` |

Secrets never go in files: use `UI_*` environment variables (`UI_APP_PASSWORD`), a secrets folder or Vault.
The accelerator's developer guide describes every step, setting and helper.
