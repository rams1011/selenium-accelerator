# Page objects in a customer's own style

Status: planned for later, not started. Needs an explicit go-ahead before any code is written.

## Context

Teams often add scripts to a customer's existing Selenium suite. The browser extension fits there: it changes nothing in
the customer's project. But its Java has one fixed style (`accJava` in `extension/export-java.js`): `By` constants, no
base class, its own waits. A customer who uses `@FindBy`, a `BasePage` or own click helpers gets a class that somebody
has to rewrite by hand, for every page.

Styles vary without end; what is captured doesn't. Every style is written from the same facts: page name and address,
element name, kind, locator, row values, frame, shadow path, weak or not. So the facts stay in code, and the wording
moves to a text file: a **template**, written once per customer and shared with the team.

## Goals

- The Java tab, Copy, Download and Download all write the chosen style.
- A new customer style needs a template file, not a change to the extension.
- The setup is one file that each team member imports.
- A mistake in a template is reported with its line, never as broken Java without a word.

## Not in this plan

- Learning a style from the customer's code by itself.
- Merging into the customer's existing classes. Copy one element (step 4) covers adding to them.
- Business flows (`loginAs`), checks, test data, and returning the next page object after a click: the extension
  captures one page at a time and doesn't know them.
- C#, Python, Playwright. The format shouldn't prevent them, but nothing is built or tested for them.
- The accelerator's own page objects (`CodeGenerator`), which stay as they are.

## The template file

Plain text, `<customer>.template.txt`: headed sections, `{{gaps}}` in the text, `#` comments between sections.

Not YAML: the extension has no YAML reader, and indentation mistakes in long Java blocks are hard to find. Not a
script: an extension may not run code from a file, and a shared file shouldn't be able to do anything.

```
== rules ==
name = Customer A (PageFactory)
file = {{Page}}Page.java
package = com.customer.pages
locators = id, name, css, xpath
prefix.button = btn
prefix.link = lnk
prefix.tab = tab
prefix.field = txt
prefix.dropdown = ddl
prefix.checkbox = chk
prefix.radio = rdo
prefix.file = fil
prefix.table = tbl
prefix.cell = cel
prefix.heading = lbl
prefix.message = msg

== declare fixed ==
@FindBy({{by}} = {{locator}})
private WebElement {{var}};

== declare row ==
private By {{var}}({{rowParams}}) {
    return By.{{byMethod}}({{locator}});
}

== declare frame ==
private static final By {{frameVar}} = By.{{byMethod}}({{locator}});

== element fixed ==
{{var}}

== element row ==
driver.findElement({{var}}({{rowArgs}}))

== element shadow ==
inShadow({{shadowPath}})

== methods button, link, tab ==
public void click{{Name}}({{rowParams}}) {
    click({{element}});
}

== methods field ==
public void enter{{Name}}({{rowParams}}, String value) {
    type({{element}}, value);
}

public String get{{Name}}({{rowParams}}) {
    return {{element}}.getDomProperty("value");
}

== methods dropdown ==
public void select{{Name}}({{rowParams}}, String value) {
    new Select({{element}}).selectByVisibleText(value);
}

== methods custom dropdown ==
public void open{{Name}}({{rowParams}}) {
    click({{element}});
}

== methods checkbox ==
public void set{{Name}}({{rowParams}}, boolean on) {
    if ({{element}}.isSelected() != on) {
        click({{element}});
    }
}

== methods radio ==
public void choose{{Name}}({{rowParams}}) {
    click({{element}});
}

== methods file ==
public void upload{{Name}}({{rowParams}}, String path) {
    {{element}}.sendKeys(path);
}

== methods table ==
public List<WebElement> get{{Name}}Rows({{rowParams}}) {
    return {{element}}.findElements(By.cssSelector("tr, [role=row]"));
}

== methods heading, message, cell ==
public String get{{Name}}Text({{rowParams}}) {
    return {{element}}.getText();
}

== methods every ==
public boolean is{{Name}}Shown({{rowParams}}) {
    return isShown(() -> {{element}});
}

== in frame ==
driver.switchTo().defaultContent();
driver.switchTo().frame(driver.findElement({{frameVar}}));
try {
    {{body}}
} finally {
    driver.switchTo().defaultContent();
}

== weak ==
// REVIEW: position-based locator

== page ==
package {{package}};

{{imports}}

/** {{Page}}: {{path}} */
public class {{Page}}Page extends BasePage {

    {{declarations}}

    public {{Page}}Page(WebDriver driver) {
        super(driver);
        PageFactory.initElements(driver, this);
    }

    {{methods}}

    {{helpers}}
}

== helper shadow ==
private WebElement inShadow(String... path) {
    SearchContext in = driver;
    for (int i = 0; i < path.length - 1; i++) {
        in = in.findElement(By.cssSelector(path[i])).getShadowRoot();
    }
    return in.findElement(By.cssSelector(path[path.length - 1]));
}

== imports ==
org.openqa.selenium.By
org.openqa.selenium.SearchContext
org.openqa.selenium.WebDriver
org.openqa.selenium.WebElement
org.openqa.selenium.support.FindBy
org.openqa.selenium.support.PageFactory
org.openqa.selenium.support.ui.Select
java.util.List
```

This example expects the customer's `BasePage` to have `driver`, `click(WebElement)`, `type(WebElement, String)` and
`isShown(Supplier<WebElement>)`.

### Rules for filling it in

| Gap | Value |
|---|---|
| `{{Page}}`, `{{Name}}`, `{{var}}` | Valid Java names, unique in the class; `{{var}}` has the kind's prefix |
| `{{locator}}` | A finished Java expression: quoted, escaped, with a row's value joined in |
| `{{by}}`, `{{byMethod}}` | `id`, `name`, `css`, `xpath`; and `id`, `name`, `cssSelector`, `xpath` |
| `{{rowParams}}`, `{{rowArgs}}` | `String name`, `name`; empty for an ordinary element, and the comma beside it goes too |
| `{{element}}` | The matching `element …` section |
| `{{body}}` | The method's own lines, when the element is in a frame |
| `{{imports}}` | Those of the `imports` section whose class name occurs in the finished class |

- A gap alone on its line keeps its indentation for every line put there; when it is empty, its line goes.
- A link and a button are separate kinds; a section may name several (`methods button, link, tab`).
- A kind without a section gets its declaration but no method. A missing section is not an error.
- `locators` prefers a kind of locator among those an element has. A locator chosen by the user (**Use first**) wins,
  and a weak locator is never put before a better one.
- `@FindBy` takes only a constant: elements with a row value use `declare row`, those in shadow DOM no declaration.

## Steps

### 1. Templates replace the fixed writer

- `extension/template.js`: reads the file into sections, reports mistakes with line numbers (unknown section or gap,
  missing `page` section), and fills in the gaps. No browser functions, so that tests can run it alone, as they do with
  `export-java.js`.
- `export-java.js` keeps the facts (names, quoting, row values, frames) and passes them on. Its texts move to
  `extension/templates/selenium.template.txt`, the default.
- `ExtensionWriter.PLAIN` and `PickPanel`'s file list get the new files: `watch` and `pick` use the same panel.

Done when: the default template gives today's Java for the pages in `ExtensionBrowserTest`, character for character.

### 2. The PageFactory style, and a choice

- `templates/page-factory.template.txt`: the example above without the customer's helpers (Selenium's own calls).
- A **Style** list on the Java tab. The choice is kept in the browser's storage, one for all apps.
- `accExportPages` takes file names from the template's `file` rule.

Done when: both styles compile and run against the local test pages: fields, dropdowns, rows, frames, shadow DOM.

### 3. A customer's template

- **Import** and **Delete** beside the Style list; **Download** gives any template as a starting point.
- After the import, the Java tab shows the current page in the new style at once: that is the preview.
- A template with mistakes is not taken over; the panel lists the mistakes with their lines.
- File names from a template lose any folder part or character that could leave the zip's folder.
- The guide gets a chapter: writing a template from two or three of the customer's classes.

Done when: a made-up customer style (own `BasePage`, prefixes, helpers) is imported in a test, compiles against a small
`BasePage` and works; and each kind of mistake is reported with its line.

### 4. Copy one element

- A button on an element's card copies its declaration and methods in the chosen style, for a class that exists already.

### Later, only when a customer needs it

- A second output file, for locators kept in a properties or JSON file.
- A style per app instead of one for all.

## Before starting

1. **Check the format with real classes.** Take two or three page classes from different customers, with their
   permission and with names and addresses changed. Write a template for each by hand. If something can't be said in
   this format, change the format first. Never commit the customers' classes: this repository is public.
2. **Confirm the decisions** below.

| Decision | Proposed |
|---|---|
| File format | Headed plain text, not YAML |
| Where templates live | Imported into the extension by each person; not on a server |
| `watch` and `pick` | The same Style list, as they share the panel |
| Example template in the repository | Made-up customer only |

## Risks

- **Too little for a style.** Repeats and conditions are left out on purpose. If the trial needs them, add the one that
  is missing, not a full template language.
- **Java that doesn't compile.** A template's text can't be checked in the browser. The guide says to compile one
  generated class in the customer's project before sharing a template.
- **Different versions of a template in one team.** Its `name` is shown in the panel; keep the file in the customer's
  repository.

## Measure

On five pages that the team has to automate anyway: time per page with the customer's template and by hand, review and
clean-up included, and the number of lines changed after generating.
