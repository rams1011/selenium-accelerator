# Generic step library

These steps are ready to use in any `.feature` file. Each `"element"` is a **name** from the current page's YAML file (see [Object repository](#object-repository)). Every argument can contain [placeholders](#placeholders).

All `Then` checks retry until they pass or `timeout.explicit` (default 15 s) runs out, so you never need a wait step before an assertion.

## Navigation

| Step | Notes |
|---|---|
| `Given I am on the "Login" page` | Opens the page's `url` and makes it the current page. `When I go to the "Login" page` works too. A url pattern (`/orders/{id}`) takes its values from variables stored earlier (`I store ... as "id"`). |
| `Given I open the url "/some/path"` | Relative to `base.url`, or a full URL. |
| `Then I should be on the "Secure Area" page` | Makes it the current page and checks that the URL contains its `url` (any value where a pattern has `{id}`). Use it after any click that navigates. |
| `When I am working on the "Checkout Modal" page` | Switches element lookup only, with no URL check (modals, page sections). |
| `When I refresh the page` / `When I go back` | |
| `Then the page title should be "..."` / `should contain "..."` | |
| `Then the url should contain "..."` | |

## Windows, frames, alerts

| Step |
|---|
| `When I switch to the new window` |
| `When I close the window and switch back` |
| `When I switch to the frame "Editor frame"` |
| `When I switch to the main content` |
| `When I accept the alert` / `When I dismiss the alert` |
| `When I type "text" into the prompt and accept it` |
| `Then the alert should say "..."` |

## Actions

| Step | Notes |
|---|---|
| `When I click "Login button"` | Waits until clickable. Falls back to a JavaScript click if another element covers it. |
| `When I double click "..."` / `When I right click "..."` / `When I hover over "..."` | |
| `When I drag "Card" to "Done column"` | |
| `When I scroll to "..."` | |
| `When I enter "tomsmith" into "Username"` | Clears the field first. |
| `When I enter the secret "${env:APP_PASSWORD}" into "Password"` | Value is masked in logs and the report. |
| `When I append "..." to "..."` / `When I clear "..."` | |
| `When I set "Country" to "India"` | Sets a value by the element's `kind`: a field is typed into, a dropdown picks the option (native or custom), a checkbox takes `true`/`false`, a radio is clicked for `true`, a file input uploads the path. A button or link is an error that suggests `I click`. |
| `When I fill in the following:` + two-column table | Types into text fields, selects in `<select>`, ticks checkboxes and radios with `true`/`false`. |
| `When I press "Enter"` / `When I press "Tab" in "Search"` | Key names: Enter, Tab, Escape, Arrow_Down, Page_Up, ... |
| `When I select "Option 2" from "Dropdown"` | Native `<select>`, or a custom dropdown (clicks it open, then clicks the option text). |
| `When I select the option containing "PRJ-ORBIT" from "Project"` | First option whose text contains the value; waits for options that load from an API. |
| `When I set the value "${today+14:yyyy-MM-dd}" into "Departure date"` | Sets the value directly and fires input/change events (React, Vue and Angular forms see it). Use it for date, time and range inputs, where typed keys depend on the browser's locale. |
| `When I check "..."` / `When I uncheck "..."` | Only clicks if the box is not already in the wanted state. |
| `When I upload the file "src/test/resources/files/a.pdf" to "File input"` | |

## Waits (rarely needed)

| Step |
|---|
| `When I wait for "Spinner" to disappear` |
| `When I wait for "Result" to be visible` |
| `When I refresh the page until "New task" is visible` (for work the server finishes in the background on pages that don't update themselves) |
| `When I wait 2 seconds` (fixed pause, a last resort) |

## Checks

| Step |
|---|
| `Then "Message" should be visible` / `should not be visible` |
| `Then "Save" should be enabled` / `should be disabled` |
| `Then "Remember me" should be checked` / `should not be checked` |
| `Then "Heading" should have the text "Secure Area"` (exact, trimmed) |
| `Then "Message" should contain the text "logged in"` |
| `Then "Result" should match the pattern "Order #\d+"` (regex) |
| `Then "Email" should have the value "a@b.com"` / `Then "Email" should be empty` / `should not be empty` |
| `Then "Link" should have the attribute "href" with value "/help"` |
| `Then there should be 4 "Table rows"` (number of matching elements) |
| `Then the page should contain "..."` / `should not contain "..."` |
| `Then "Dropdown" should have "Option 2" selected` |
| `Then "Dropdown" should have the options:` + one-column list |

## Tables

| Step |
|---|
| `Then the table "Users table" should have 4 rows` |
| `Then in the table "Users table" the row with "Last Name" "Smith" should have "Email" "jsmith@gmail.com"` |
| `Then the table "Users table" should contain the rows:` + table with header row. Only the listed columns are compared. |

## Variables

| Step |
|---|
| `When I store the text of "Order number" as "orderId"` |
| `When I store the value of "Email" as "email"` |
| `When I store the attribute "href" of "Invoice link" as "invoiceUrl"` |
| `When I store the current url as "orderUrl"` (come back later with `When I open the url "${orderUrl}"`) |
| `When I set the variable "user" to "${random.email}"` |

Use a stored value later with `${orderId}`.

## Test data files

| Step | Notes |
|---|---|
| `Given I use the test data "wrong-user" from "testdata/logins.csv"` | Finds the row whose first column is `wrong-user`, and stores every column as a variable: `${username}`, `${password}`, ... |
| `Given I use the test data "flight" from "testdata/bookings.xlsx#Desk" as "flight"` | Same, stored as `${flight.vendor}`, ...; `#Desk` picks an Excel sheet. |

| `When I fill in the form with the test data "domestic" from "testdata/requests.yaml"` | Fills every field of the current page whose element matches a column, by name or by the element's `data:`; empty cells are skipped. The columns are also stored as variables. |
| `When I fill in the form with valid data` | Values made from the page file's `rules:` (see the README's *Test data from page rules*); stored as variables named like the elements. |
| `Then the form should enforce its rules` / `Then "Zip" should enforce its rules` | Each value that breaks a rule must leave its field invalid; the valid values must be accepted. The form is not sent. |

CSV, Excel, JSON and YAML files work (see the README's *Data-driven tests* section). `.\generate-page.ps1 data` writes `testdata/<page>.csv` from the page files' rules. In a Scenario Outline, list only the row keys in `Examples` and keep the values in the file.

## Placeholders

| Placeholder | Value |
|---|---|
| `${name}` | variable stored earlier in the scenario |
| `${config:base.url}` | value from config (`default.properties`, `{env}.properties`, `-D...`) |
| `${env:APP_PASSWORD}` | environment variable (use this for secrets) |
| `${random.email}` / `${random.uuid}` | unique e-mail / UUID |
| `${random.alpha:8}` / `${random.number:5}` | random letters / digits |
| `${today}` / `${today:dd/MM/yyyy}` / `${today+7:dd/MM/yyyy}` | dates (offset in days) |

## Object repository

There is one YAML file per page in `src/test/resources/pages/`. The file name is the page name in lower case, with spaces turned into dashes: `"Secure Area"` → `secure-area.yaml`.

```yaml
schemaVersion: 2                 # the page file format (README: Page file format)
url: /login                      # optional; needed for "I am on the ... page"
elements:
  Username: id=username
  Login button:                  # list = primary + fallbacks (self-healing)
    - css=button[type='submit']
    - text=Login
```

Locator formats:

- `id=`, `name=`, `css=`, `xpath=`, `link=`, `partialLink=`, `class=`, `tag=`
- `text=Exact text` and `contains=Partial text`, which find the deepest element with that visible text
- `role=button[name='Pay']`: an ARIA role, set with `role="..."` or implied by the HTML element (`<button>`, `<a href>`, `<input type=checkbox>` ...), and optionally its accessible name (aria-label, a `<label>`, the text, value, alt, title or placeholder)
- `shadow=host >> inner-host >> button.save`: CSS through the shadow roots of web components
- a bare value starting with `/` is treated as XPath; any other bare value as CSS

Every form compiles to plain CSS or XPath, so a locator finds the same elements in any browser engine.

Element lookup order in a step:

1. the current page
2. the pages it lists under `extends:`, in order
3. `pages/common.yaml` (shared header, menu, footer)
4. an inline locator written straight into the step, e.g. `When I click "css=.btn-primary"`

To use an element from another page without switching, write `"Page > Element"`.

Locators can contain placeholders, which are resolved when the step runs. Use them for the row, card or link that belongs to the record the scenario created:

```yaml
Order row:
  - "xpath=//tr[td[normalize-space()='${orderId}']]"
```

If a name isn't found, the error lists every element defined on the current page.

## Project-specific steps

Put business-level steps in your own package, extend `StepSupport` and add the package to the runner's `glue`. See `src/test/java/com/example/steps/LoginSteps.java`:

```java
public class LoginSteps extends StepSupport {
    @Given("I am logged in as the default user")
    public void loggedIn() {
        ctx().setPage("Login");
        driver().get(ConfigManager.baseUrl() + ctx().page().url());
        el("Username").type(ConfigManager.get("app.user"));
        el("Password").typeSecret(ConfigManager.get("app.password"));
        el("Login button").click();
        ctx().setPage("Secure Area");
    }
}
```
