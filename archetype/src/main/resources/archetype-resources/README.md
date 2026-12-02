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
.\generate-page.ps1 --record --url /login --name "Sign in"       # record a scenario by using the app
.\generate-page.ps1 --code src\test\resources\pages\login.yaml --package <your package>.pages --feature
.\generate-page.ps1 --validate                                   # check every page file
```
(`./generate-page.sh` on macOS and Linux.)

## Layout

| Path | What |
|---|---|
| `src/test/resources/pages/` | Page files: element names and locators. Commit `src/test/resources/fingerprints/` with them (self-healing). |
| `src/test/resources/features/` | Cucumber features |
| `src/test/java/.../pages/` | Page objects (`BasePage`, `element("Name")`) |
| `src/test/java/.../tests/` | TestNG tests (`BaseTest`) |
| `src/test/java/.../steps/` | Steps for this application |
| `src/test/resources/config/` | `default.properties` and one file per environment |
| `schemas/page.schema.json` | Autocomplete and checks for page files in VS Code (YAML extension) and IntelliJ |

Secrets never go in files: use `UI_*` environment variables (`UI_APP_PASSWORD`), a secrets folder or Vault.
The accelerator's developer guide describes every step, setting and helper.
