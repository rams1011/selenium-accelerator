# Changelog

All notable changes to the accelerator. Versions follow [Semantic Versioning](https://semver.org):
a **major** version may need changes in test projects, a **minor** version adds features, a **patch** fixes bugs.
Each release lists what test projects must change under "Upgrade notes".

## [Unreleased]

### Fixed
- **The browser extension has its own icon**, a pointer in the shape of an A. It had none, so the browser showed a plain
  letter A.
- **All pages in the browser extension** mixed the pages of every app, and **Download all** and **Delete all** took them
  all. It now has the pages of the app in the tab (its site address), and the others under **Other apps**, each with its
  own download and delete. In `watch` and `pick` every page is the project's, as before.
- **The extension's icon** opened the panel but didn't close it, and did nothing while another extension's panel was open
  for the tab. A click now closes an open panel, and replaces the other extension's. On a page the panel can't read yet,
  the first click still gives it access and leaves it open.
- **Picking a table's cell in the panel** (`pick` and the extension) looked as if nothing was picked, and a second
  cell took the table out of the list again. The panel now says that the list has the whole table, and shows a plain
  XPath for the cell, to copy into any tool: its row by a text in it (the person or number, not the role), its column by
  the header. **Add this cell** puts it in the list for every row (`Employee ID cell`, `${name}`), so the page file and
  the Java class have it (`employeeIdCellText("Asha Verma")`). The same cell again takes the table back. Without a
  column header, or where nothing in the row finds it, there is only the message.
- **Cards that are one button or link** (a board's tickets, product tiles, search results) couldn't be picked when the
  same record number is on several of them, and scans left them out or found only some. They are now one element, named
  after the card's class and found by its title (`Ticket button`, `${ticket}`: `OR-1071 · Hotel`), for all columns of a
  board. A text that a page builds from several pieces, as React does, is read as a whole.
- `watch` could stop reading the signed-in user, or saving from the panel fail, with "request is null" when the page file
  had elements found by their place only.
- `watch` named the user's menu, and `auth.signed.in` with it, after the person signed in when the header showed the name
  in small letters or only a first name. It is now `User menu`, and a name in small letters is kept out of names too.
- A link with only a logo is named after the site it goes to (`LinkedIn link`) instead of `Link`.
- `codegen` with a missing folder or option value says what is missing instead of failing with an index error.
- **Picking a control of a row** (`--watch` and the extension) wrote an entry per row (`View Request link 2`, `link 3` ...).
  It is now one element for every row, as in a scan, and picking it in another row finds the entry that is there.
- Tables whose rows have no text of their own were left out when a detail row follows each row. The record number in the
  row's link now finds the row (`tr[.//a[@href='/requests/view?id=${id}']]`), else its number, detail rows not counted.
- A picked icon is named after what it shows (`Filter icon`) instead of `Message`.
- **Fields in tables used for layout** (JSP, servlet and other older pages): a form placed with `<table>` was taken for
  a data table and its fields (user name, password) were left out. Layout tables are now recognised (one password
  field, fields that differ from row to row, a table inside it, a one-row menu, `role=presentation`), and a field with
  no label is named and found by the text in the cell before it. Data tables are still left to the table steps.
- **Pick and Capture on a sign-in form**: `--watch` ignored both while a sign-in form was shown. They now add to
  `login.yaml`, and `--watch-first-scan none` no longer scans the form by itself.
- `--interactive` makes the window `window.width` x `window.height` again after Enter, so a window narrowed while
  signing in doesn't hide elements (a responsive table's checkboxes) from the scan or `tidy-rows`.
- Rows past the first 25 (`generator.rows.max`) were written one element per row; every row (up to 500) is now
  lined up, and `generator.rows.max` only limits how many rows a row locator is tried on.
- A table's row checkboxes could vanish from the page file when one row wrapped its checkbox differently (OrangeHRM's
  own-user row): unnamed controls in a table are lined up by column, and controls that no row locator finds are
  written as elements of their own instead of being left out.
- Cards and list items line up a control with no name even when one item wraps it in an extra `div` or `span`.

### Changed
- **Packages say what is in them.** `com.accelerator.core` is now `com.accelerator.element` (`PageElement`,
  `SmartElement`, `Waits`, `Verify` ...). The page tools moved from the one package `com.accelerator.generator` to
  `com.accelerator.discovery.*` (`scan`, `pagefile`, `crawl`, `watch`, `codegen` ...). Commands, `generate-page` scripts
  and `generator.*` settings are the same.
  **Upgrade notes:** in your tests, replace `com.accelerator.core.` with `com.accelerator.element.` in the imports.
  Removed: `com.accelerator.utils.TestDataReader` (use `com.accelerator.data.DataSource`) and the deprecated
  `com.accelerator.bdd.context.ValueResolver` (use `com.accelerator.data.ValueResolver`).
- Code that was copied between classes is in one place. New: `DriverManager.switchToNewWindow()` and
  `ConfigManager.required(key, neededBy)`. An option of `coverage`, `stability` and `flows` followed by another option
  instead of its value is now reported.
- **Scans leave less to edit by hand.** A class or role that only says what an element is (`button.button`, `a.link`,
  `div[role='button']`) is no locator any more, nor an id that only counts (`item0`, `item1`, `item2`), unless it is a
  field with a label of its own. `generator.generic.classes` adds a project's own class names. An element with nothing
  better now gets a position locator marked `# REVIEW`.
- **Names are words**: `LOGIN` is `Login button`, `FORGOT PASSWORD` is `Forgot password link` (abbreviations such as ID
  and API stay); `+`, `-`, `×`, `…`, `›` are Add, Remove, Close, More and Next, unless a label or title says it, and an
  icon alone is named by the icon. Locators keep the page's text. Names already in page files don't change.
- **Fields are named after the label above them** when the page doesn't tie the two (a `<label>` without `for=` in a block
  of its own, a switch with its text beside it): `Employee Id`, found by `(//label[.='Employee Id']/following::input)[1]`,
  instead of `Input` and its position. Only when the block has no other field. A sentence
  beside a checkbox or switch counts too (up to 120 characters; the name is shortened). Scanning a file again with `--merge`
  doesn't add a field it has under its old name.
- **Dropdowns that aren't a `<select>`** are found by the scan, once each and named after their label (`User Role
  dropdown`): elements that open a list of options (`aria-haspopup="listbox"`), boxes with a select, combobox or
  multiselect class that take keyboard focus, and ones with only a dropdown class when they have a label. Menus, open
  lists and dropdowns in table rows are left out, and a read-only one gets the locator it has once it can be used.
  `watch` notices a new one. `select(text)` works with them as before.
- **The page of one record** (`/viewPersonalDetails/empNumber/7`) gives a page file for every record: links lose the id the
  page's own address has (`a[href^='/contactDetails/empNumber/']`), and the page is `View Personal Details`, without
  `Emp Number` and a second `Details`.
- **Buttons with the same text** (a Save in each part of a page) are found by the heading of their section,
  `(//h6[.='Custom Fields']/following::button[.='Save'])[1]`, instead of their position.
- **A table with one row** has row elements (`Delete row button` with `${fileName}`) when a column header names the row
  (a name, id, number, title, code or e-mail). It needed two rows before.
- A tab around a link with the same text is one element, the link.
- A shortened name doesn't end in a word like `when` or `of`, and a checkbox's name can have 60 characters.
- A checkbox in its label is found by the label first, not by being the only checkbox of the page.
- **Page numbers** under a list are one element, `Page button` with `${page}`, with `Next page button` and
  `Previous page button`, instead of `Button`, `Button 2` ...
- A table isn't named after a button above it (`Add table`) any more, but after the heading.
- **Page names are words**: `/web/index.php/pim/addEmployee` is `Pim Add Employee` (`pim-add-employee.yaml`), not
  `Web Pim Addemployee`. `watch`, `crawl` and the panel go on using the page file that has the address already.
- **`isLoaded()` of a generated page object** checks an element no other page file has, instead of a logo, a menu or a
  heading locator that other pages share; on the sign-in page, the user name field. Run `codegen` again to get it.

### Added
- **`watch` writes the sign-in settings**: sign in while it runs, and the `auth.*` settings and the test user's name are
  added to `config/default.properties` (`generator.auth.file`; empty turns it off), unless it has `auth.*` settings
  already. `auth.signed.in` is the Sign out button, else the user's menu, else a menu link, added to the page file when
  the scan left it out; a locator that would also find something on the sign-in form is not used. The password is
  never read: set `UI_USERS_USER_PASSWORD`. The signed-in user's name goes to `generator/data-values.txt`, so it is in
  no element name or locator. What a sign-in needs beyond that (a one-time code, another field) is said in the console.
- `Page > Element` also finds an element that has moved from that page to `common.yaml`.
- **`watch` and `pick` offer to move shared elements** to `common.yaml` when they end: they list them and ask first.
- **A panel in `watch` and `pick`**: the browser extension's panel, at the side of the browser's window, in place of the
  Pick and Capture buttons on the page. In `watch` it lists what was written to the page file. **Pick** and **Capture** add
  to the list and **Save to project** to the page file; what isn't saved is saved at the end. Renaming an element there, or
  choosing another locator, changes the page file too. Closing the panel keeps the list and shows an **Open panel**
  button on the page. Where the browser takes no extension, or with `generator.panel=window`, the panel gets a window of
  its own; on a Grid `watch` works without it.
- **`generate-page pick [/page]`** opens the application and adds only the elements you pick or capture.
- **`codegen` without a folder** reads `src/test/resources/pages`.
- **A tooltip (`title`) is a locator**, after the placeholder: icon buttons no longer need a position locator.
- **Browser extension**: `generate-page extension [--out dir]` writes Pick and Capture as an extension for Chrome and
  Edge (Load unpacked). It runs in the browser you are signed in to, with the scanner `--watch` uses; the list can be
  renamed, reordered and exported as a page file or a plain Selenium page object. Picks go into the list as they are
  clicked. It reads a tab only after a click on its icon and sends nothing anywhere.
  Each element is a card with its strength (strong, fair, weak) and, when open, every locator with how many elements it
  finds now. A test box tries any CSS or XPath on the page, and *Pick in 3 s* gives time to open a menu, which stays open.
  *All pages* lists every page captured so far, kept on disk until it is deleted there, and downloads all of them as one
  zip with their page files and Java classes.
- **`generate-page common [dir]`** moves the elements most page files share (menu, header, footer) into
  `common.yaml` and removes them from the pages, with no browser: the same first locator on 80% of the files (at
  least 3, `--min`) and, where fingerprints exist, the same tag, text and link at the same place on each page.
  Position-based ones move only when fingerprints confirm them everywhere; renamed copies, `${...}` elements, frames
  and the sign-in page stay. Fingerprints go to `common.json`. Page object calls and `"Page > Element"` names that
  stop working are listed with the fix. Copies written with different locators on some pages (`text=Admin`, and
  `//a[normalize-space()='Admin']` where a heading also says Admin) count as one element and `common.yaml` gets the
  stricter locator. `--dry-run` reports only. A crawl that wrote 3 or more files says when they
  share elements.
- Scans, crawls, watch and `diff` leave out the elements `common.yaml` has, so they don't come back
  (`generator.common.skip=false` keeps them).
- The scan prints a `rows:` line for each control of a row that no locator finds in every row, saying which rows
  have it and that they are written one per row (or left to the table steps in a `<table>`).

### Added (rows, cards and list items in the page scanner)
- **One element per control of a row**, instead of one per row: `Select row checkbox`, `Delete row button`,
  `Open row link`, found by the text that tells rows apart (`${name}` after the column's header, else `${row}`; two
  columns when one isn't enough; `${index}` when nothing is). For tables, ARIA grids, cards, lists and board columns,
  by structure, whatever the library. Form fields and form sections, menus, a control only one row has, and tiles
  that each show a different icon (a dashboard's quick-launch buttons) stay single elements.
- **Icon buttons get a name** from their icon (`generator/icons.txt`; a project's own words in `generator.icons`).
- **`tidy-rows <file|dir> [--dry-run]`** replaces the entries older scans wrote once per row. Merges, `diff` and the
  crawl report say which files have them. Entries a test uses are kept and listed.
- **`watch` and `flows`**: a click in a row keeps the row's value (`clickEditRow("Freelance")`, or the steps
  `I set the variable "name" to "Freelance"` and `I click "Edit row button"`).
- **Settings**: `generator.rows`, `generator.rows.min`, `generator.rows.max`, `generator.rows.hover`, `generator.icons`.
- Elements with `role=table` or `role=treegrid` are tables, as `<table>` and `role=grid` were.

### Changed (Java 17)
- The accelerator, the archetype's project template and the CI pipeline and Docker image target **Java 17**
  (`maven.compiler.release=17`; the release check accepts Java 17 or later). No code changes were needed, and every
  dependency runs on 17. Projects generated earlier ask for release 21: set `maven.compiler.release` to 17 in their
  `pom.xml` to build on Java 17.

### Added (StandardElement: a second engine)
- **`PageElement`** is the element API; steps, components, `ObjectRepository`, `BasePage.element(...)` and generated
  page objects use it (fields are typed `PageElement`; `ObjectRepository.smartElement`/`toSmartElement` are now
  `pageElement`/`toElement`). `SmartElement` implements it unchanged.
- **`StandardElement`** acts first and retries what WebDriver refuses (covered, not interactable, replaced,
  read-only); before a click or typing it asks only `isEnabled()`. Same finding, deadlines, assertions, messages and
  reporting; no movement, `aria-disabled` or editable checks; `isVisible()` is `isDisplayed()`; no fingerprints
  unless `healing.fingerprint.standard=true`.
- **Choosing the engine**: `element.engine=smart|standard`, `engine:` at the top of a page file or on one element
  (model, reader and schema), `StandardElement.of(...)`, `element.standard()` / `.smart()`. Steps on the non-default
  engine are marked `[standard]` / `[smart]`.
- **Settings**: `element.strict` (default true; false uses the first match), `actionability.stable` (default true;
  `stable: true` on an element keeps the check when it is off), `element.timing` (per-call find/check/act times and a
  run summary, `ElementTiming`).
- A click refused as covered now names what covers it from WebDriver's message, in both engines; a refused typing
  reads `read-only or disabled (...)`, a refused hidden element `not interactable (hidden or no size)`.

### Changed (SmartElement acts like Playwright; no backward compatibility)
- **Actions wait for their element, not the page.** Before an action, `SmartElement` waits until its element can take
  it: attached, visible, not moving (its box the same in two animation frames), in view, not covered at its centre
  (`elementFromPoint`), enabled, and editable for typing (`accelerator/actionability.js`). The global wait for
  requests before every action is gone (`wait.app.idle`, `wait.app.idle.timeout`, `Waits.appIdle` removed): wait for
  a request with `waitFor: api ...` or `Waits.response("/api/x", save::click)`, and for data with an assertion.
  `pageReady` after navigation is unchanged.
- **Found again on every try, one deadline per call.** Nothing found is kept, so no stale elements. The locators are
  tried in one look and the first that finds anything decides, even a hidden element: a fallback never stands in for
  it. Actions use `timeout.action` (new, default 15), waits and assertions `timeout.explicit`, for all locators
  together (before: the primary waited the full timeout and each fallback 2 s more).
- **Strict.** A locator that matches two elements fails at once with `AmbiguousElementException`; say which match is
  meant with `nth:` in the page file or `nth(i)` / `first()`.
- **No silent JavaScript.** A click is a real click; the JavaScript fallback is gone (and `components/Clicks` with
  it: components click through `Actionability.click`). `force()` skips the checks, acts with JavaScript, and is
  marked `[forced]` in the report. `stable: false` in the page file (or `unstable()`) is for elements that never stop
  moving.
- **Errors say why**: `'Save button' can't be clicked: covered by <div#backdrop.overlay> (after 15 s)`,
  `... read-only`, `... disabled`, `... moving`, `'Edit button': 2 elements match ...`.
- **Healing**: fingerprint healing starts once no locator has found anything for `healing.after.ms` (2000) and is
  used for that call only (no sticky healed locator). **`healing.fail`** (default: on when the `CI` environment variable
  is set) fails a test or scenario that needed a fallback or a fingerprint, naming what to fix.
- **API renamed**: `type`/`clearAndType`/`setValue` → `fill` (date-like inputs are set directly), `typeSecret` →
  `fillSecret`, `selectByText` → `select` (native and custom dropdowns), `selectByValue` → `selectValue`, `pressKey`
  → `press`, `uploadFile(String)` → `upload(Path)`, `getText`/`getValue`/`getAttribute` → `text`/`value`/`attribute`,
  `isSelected` → `isChecked`, `isDisplayed()`/`isDisplayedNow()` → `isVisible()` (now),
  `isDisplayed(s)` → `becomesVisible(s)`, `waitUntilInvisible` → `waitUntilHidden(s)` (every locator counts),
  `visibleNowBy` → `shownBy`, `clickAndWait(c)` → `click().thenWait(c)`; `by()` is gone. New: assertions that retry
  (`shouldBeVisible`, `shouldBeHidden`, `shouldHaveText`, `shouldContainText`, `shouldHaveValue`,
  `shouldHaveSelected`, `shouldHaveCount`, `shouldBeEnabled`, `shouldBeChecked` ...), `count()`, `clear()`.
  Builder methods (`kind`, `inFrame`, `waitAfter`, `definedIn`, `nth`, `force`) return a new element.
- **Generated page objects**: `fillX(...)` instead of `enterX(...)`, `isXVisible()` instead of `isXDisplayed()`,
  `isLoaded()` uses `isVisible()`. The "should (not) be visible", text, value, count and selected steps use the
  retrying assertions.
- Design: `docs/design/smart-element.md`.

### Added (pick elements in a watch)
- **Pick mode in `--watch`**: **Pick** in the panel (or Alt+Shift+P, or `p` + Enter in the console). Hover
  shows the name each element will get (and "weak locator" when only its place finds it); click the elements you want
  (Shift+click: everything inside a container; arrow Up/Down: its parent or back), rename them in the list if you like,
  and save: only those are added, merged like a capture with fingerprints. A picked element is kept even where
  a scan leaves it out: inside a table, a repeated card, or plain text (added as a `message`, found by the part of its
  text that stays, e.g. `Total message`). The page gets no clicks while you pick; Esc cancels.
  Custom dropdowns (no `<select>`: role `combobox`/`listbox`, `aria-haspopup=listbox`, or a class word `select`,
  `dropdown`, `combobox`, `multiselect`, as OrangeHRM's `oxd-select-text`) are picked as dropdowns: a click on the text
  or arrow inside picks the dropdown's box, named after its group's label (`User Role dropdown`) and found from it
  when nothing else finds only it. A name you type that ends with a kind (`Account status dropdown`) is kept as typed
  and gives the element that kind.
- **`--watch-first-scan none`**: a page isn't scanned when it first opens; only what you pick or capture goes into its
  file (created then). The default, `all`, is unchanged.

### Added (pages that poll)
- **`wait.angular`** (default `true`): `false` skips Angular's stability check in the wait before each action and in
  `pageReady`, for apps that poll with a timer in Angular's zone and so are never stable. Requests are still waited for.
- **A page that doesn't settle says why**: the first time per page and run, a WARN line names what kept it busy (the
  open requests' urls, jQuery, Angular, AngularJS, DOM changes) and the setting that helps, instead of a DEBUG line.

### Changed (pages that poll)
- **`wait.ignore.urls` also covers jQuery and AngularJS.** jQuery's `jQuery.active` (which has no urls) is used only
  where the page script came in after the page's own scripts; elsewhere jQuery's requests are counted by the page
  script, which leaves ignored urls out. AngularJS `$http` requests to ignored urls are left out too.
- **`wait.ignore.urls` is read when each browser starts**, not once per run, so a changed value takes effect.

### Added (navigation tests from a watch)
- **`--watch` records the click that opened each page**: the element's name and locators, as the page files name it
  (only clicks; nothing typed is read). `crawl-graph.json` links gain `how: click` and `locators`; a typed address, the
  back button or a click more than `generator.watch.click.window` seconds (default 10) before stays a `visit`. Older
  graph files read unchanged.
- **`flows` matches a click by its recorded locators**, in the page's file and then `common.yaml`, before the label
  rules; it starts from the first page that isn't the sign-in page. So `flows` now works after a watch too.
- **`flows --test`**: the same ways as a TestNG class (`NavigationTest`, written once), using the page objects
  `codegen` wrote: `reach<Page>()` tests that click with `click...()` methods and check each page with `whenLoaded()`.
  Extends `SignedInTest` when the project has a sign-in page. Options `--java-out`, `--package`, `--test-package`,
  `--class`, `--force`.
- **`browser.start.retries`** (default 1): a local browser that doesn't start ("DevToolsActivePort file doesn't
  exist" on a busy machine) is started once more, instead of one failure skipping the rest of the class. Each try is
  logged at DEBUG.
- **Why a test was skipped**, and a setup method that failed, are logged at DEBUG by `TestListener`
  (`<logger name="com.accelerator.listeners" level="DEBUG"/>`).

### Added (signed-in tests)
- **`com.accelerator.base.SignedInTest`**: extend it for tests of pages behind the sign-in; each test signs in as
  `auth.default.user` (default `user`), or the alias a class returns from `user()`, through `Auth`. Without that
  user it skips the test, naming the environment variables to set, or fails it with `auth.missing.user=fail` (for CI).
- **Generated tests sign in.** `--code --test` makes every page's test extend `SignedInTest` except the sign-in
  page's (the `auth.page` file, or else the page with a password field), which extends `BaseTest` and gets
  `validCredentialsSignIn()`. With no sign-in page every test extends `BaseTest`, as before.
- `SmartElement.isDisplayedNow()` and `visibleNowBy()`: visibility by any locator right now, without waiting or healing.

### Fixed
- **A sign-in element missing from the page files didn't say which setting to change** ("Element 'Sign in button'
  is not defined…"). The error now starts with the setting and its value, says when that is the default, and ends
  with a fix from the known elements: `auth.submit='Sign in button' (the default: not set): … e.g. auth.submit=LOGIN
  button`. Covers `auth.username`, `auth.password`, `auth.submit`, `auth.next`, `auth.otp`, `auth.otp.submit` and
  `auth.signed.in`.
- **Generated `opens()` tests failed on elements shown only after a click**: headings captured from a dialog, a
  selected row or a form step (Capture, `--explore`) were checked on a page that had just opened, and a step form's
  position fallback then matched another step's heading. `codegen --test` now checks only the first scan's elements
  (those above the first `# Added by PageGenerator` comment) and lists the others in a comment; the loaded check
  prefers them too. A record's page (`url: claims/{id}`) skips with the value to set (`Variables.put("id", ...)`)
  instead of failing in `open()`. Tests already written are kept: regenerate with `--force`, or edit them.
- **Without `auth.signed.in`, signed-in tests run in parallel failed** with the user-name field not found: a later
  browser got a copy of the first one's session, couldn't check it, and opened the sign-in form while signed in, which
  the app skipped. `Auth` now copies a session only when it can be checked (`SignInStrategy.canCheckSignedIn`; for the
  form, `auth.signed.in` is set) and says once that every browser signs in through the form otherwise. A copied
  session that isn't accepted is removed (cookies and storage) before signing in again. `Auth.forgetSessions()` also
  reads `auth.strategy` again.
- **A failed sign-in could pass as a success** when one of the `auth.signed.in` element's locators also matched the
  sign-in page (e.g. a fallback `css=button.btn` matching the Sign in button); every later test then failed on a page
  showing the sign-in form. `FormSignIn` now stops when a marker locator matches the sign-in form (checked once per run,
  naming the locator), and counts a sign-in, or a restored session, only when the password field has gone
  (`auth.signed.in.form.gone=false` to turn that off). A rejected password now fails with "the sign-in form is still shown".
- **A sign-in may take `auth.timeout` seconds (default 60)**, not `timeout.explicit` (15): the first request of a run
  can wake a scaled-down server (Cloud Run, App Service), which made the first sign-in of a run fail.
- **Test runs rewrote every fingerprint file they touched**, with nothing changed but positions a few pixels off. A
  fingerprint read from the file holds Integers and a fresh one from the browser holds Longs, which Java never counts as
  equal, so every recorded element marked its page as changed. Numbers are now compared by value: a page's file is
  written only for a new element, a changed text or attribute, or a move of 40 px or more.

### Upgrade notes (signed-in tests)
- Projects with their own signed-in base class can extend `com.accelerator.base.SignedInTest` instead and set
  `auth.default.user`. Test classes the generator wrote earlier are kept as they are: change `extends BaseTest` by hand.
- If a sign-in now stops with "is visible on the sign-in page", choose an `auth.signed.in` element that is never on the
  sign-in page (a menu link of a signed-in page works well).

### Added (roadmap phase 7 of the AutoCrawl merge: scale and learning)
- **Parallel crawling.** `--workers n` (crawl.yaml `workers:`) visits pages with n browsers at once for crawl,
  --urls, --sitemap and diff. The others start with the first browser's cookies, localStorage and sessionStorage
  (signed in too); a page file is written by one browser at a time; each page's console output comes in one piece,
  marked with its browser. Not with --explore, --watch or --interactive.
- **Healing history.** `heal` records what it applied in `healing-history.json` next to the fingerprints: which
  fingerprint parts still matched, which kinds of locator broke, how often each element broke. New
  `com.accelerator.healing.HealingHistory`; `HealingReport.Event` gains `matched` and `compared`.
- **Learned healing weights.** Fingerprint healing weighs each part (id, text, label, classes ...) by that history:
  0.25x for a part that never held in this project up to 2x for one that always did. `healing.learn=false` uses
  the built-in weights.
- **`stability`**: each element's primary locator scored 0-100 (kind, generated-looking values, position, long
  paths, fallbacks, breaks in the history), weakest first in `target/locator-stability.md`; `--min` sets exit 1.
- **`heal --pr`**: the heals on a new branch (`--branch`, default `heal/<date>-<time>`) as one commit of the page
  files and healing history, pushed to origin with a pull request by `gh` against `--base`; refuses when the page
  files have uncommitted changes, and returns to the branch you were on.

### Added (roadmap phase 3 of the AutoCrawl merge: WebDriver BiDi)
- **BiDi on by default** for Chrome, Edge and Firefox, locally and on a Grid (`webSocketUrl`). `browser.bidi=false`
  (or `cap.webSocketUrl=false`) goes back to the DevTools Protocol and polling; Safari always uses those. New
  `com.accelerator.driver.Bidi`.
- **Preload scripts.** The page tracker, the recorder and the watch's Capture button are BiDi preload scripts: in
  every page and frame before the page's own scripts, on Firefox too (before: Chrome/Edge only, through DevTools).
- **Errors from the browser.** Uncaught exceptions, console.error and failed requests come from BiDi log and network
  events: they survive navigating to another site, and include page loads and form posts (before: fetch/XHR only).
  console.error is no longer wrapped. Unhandled promise rejections (which the browser reports like any exception)
  and failed images, scripts and stylesheets still come from the tracker, so each error is listed once.
- **`waitFor: api`** watches the browser's network events: any request after the action, not only fetch/XHR.
- **Recorder and watch without polling.** Recorded actions and Capture clicks reach Java over a BiDi channel as they
  happen; the watch's next step starts at once on a capture. `Recorder.live()` says whether the channel is in use.
  `Recorder.Event` gains `time`.

### Added (roadmap phase 6 of the AutoCrawl merge: insight)
- **Navigation graph.** Every multi-page run (crawl, explore, watch, --urls, --sitemap) writes
  `target/crawl-graph.json`: the pages and the links followed, clicks made (to pages and to page states such as a
  wizard step) and visits between them. New `com.accelerator.generator.NavGraph`.
- **HTML crawl report.** `target/crawl-report.html`: a card per page with its screenshot (`target/crawl-shots/`;
  `--no-shots` turns them off), how it was found, the outcome and the pages it leads to; left-out urls and what
  explore didn't click.
- **`diff`** (and `--diff`): compares pages with their page files (found by url, patterns included, else by name)
  and writes nothing: elements missing, found only by a fallback locator, and new; console, `target/ui-diff.md`
  and the crawl reports. Exit code 1 when an element is missing. Not with --explore, --watch, --merge or --force.
- **`flows`**: `navigation.feature` from the graph, a scenario per page reached with the shortest way there by
  links and clicks; clicks use the page file's elements where the text matches, else inline locators.
- **`coverage`**: `target/coverage.md`, the page files and elements no feature or page object uses, and pages the
  last crawl found without a page file.

### Added (roadmap phase 5 of the AutoCrawl merge: data)
- **`accelerator data`** writes `testdata/<page>.csv` from a page file's `rules:`: a `valid` row, then one row per
  rule that breaks only that rule (empty, too short, too long, wrong format, below min, above max, not ticked), with
  `key`, `expect` and `rule` columns. Values are guessed from the element's name or `data:` and made to fit the
  rules (patterns via Datafaker, with `+` and `*` kept short). An existing file is kept unless `--force`.
  `--page`, `--out`. New `com.accelerator.data.FormData`.
- **Rules check.** `Then the form should enforce its rules`, `Then "X" should enforce its rules` and
  `BasePage.assertRulesEnforced()` put each breaking value into its field and expect it to be invalid (constraint
  validation or `aria-invalid`), and the valid values to be accepted. New `com.accelerator.core.FormRules`.
- **Valid data on the fly.** `When I fill in the form with valid data`, `BasePage.fillWithValidData()`.
- **`data:` matches columns.** Filling a form from a row (`I fill in the form with the test data`, `fillFrom`) also
  matches a column to the element whose `data:` names it. `ObjectRepository.dataColumns`,
  `FormFiller.fill(data, names, columns, lookup)`.
- **The recorder keeps its values.** `record` also writes what was typed, selected and ticked to
  `testdata/<scenario>.csv` (row `recorded`; never the password). `Recorder.Result.data()`.

### Added (roadmap phase 4 of the AutoCrawl merge: runtime)
- **Frames applied.** Elements with `frame:` are used inside their iframe: each action switches into the frame (waiting
  for it), and the next action outside it switches back. Steps, page objects (`ObjectRepository.element`, `element()`)
  and `fillFrom` all do it; nothing in a test mentions frames. `SmartElement.inFrame`, `alongside`.
- **`ready:` applied.** `I am on the "..." page`, `I should be on the "..." page`, `BasePage.open()`/`openPath()` and
  `whenLoaded()` wait for `ready.visible` entries to show and `ready.gone` entries to go. `ObjectRepository.awaitReady`.
- **`waitFor:` applied.** After each action on an element: `api [METHOD] /path` (a request started by the action has
  finished, from the page tracker), `visible X` (or a bare name or locator), `gone X`, `url /path` (patterns allowed).
  A wait that doesn't happen fails with the element, the `waitFor` and the timeout. `com.accelerator.model.WaitFor`
  reads the value; `validate` reports a wrong one, and a `visible`/`gone` target that is neither an element nor a
  locator.
- **`I set "X" to "v"`.** One step for any element that takes a value, by its `kind`: field, dropdown (a `<select>`
  or a custom list), checkbox, radio, file. A button or link is an error suggesting `I click`. `FormFiller.set` (and so
  `I fill in the following:` and `fillFrom`) uses the kind too, and falls back to the element's tag and type without one.
- The "not applied yet" warnings for `frame`, `ready` and `waitFor` are gone.

### Added (roadmap phase 2 of the AutoCrawl merge: discovery)
- **Field rules.** The scanner reads what a field declares (`required`, `minlength`/`maxlength`, `pattern`, `min`/`max`,
  a dropdown's options without its "Choose ..." prompt, `readonly`) and writes it as the element's `rules:` in the
  long form (`kind:`, `locators:`, `rules:`). Fields without rules keep the short form. A pattern Java can't
  read is left out, so a generated file always reads back.
- **Iframes.** Visible iframes are scanned one level deep: the page file gets `frames:` and each element in a frame
  `frame: <name>`. `--merge` adds frames the file doesn't have yet. `--no-frames` turns it off. Steps switch into the frames by
  themselves (phase 4).
- **Web components.** Elements inside open shadow roots get `shadow=<host> >> ... >> <element>` locators, every part
  unique inside its own root. `--no-shadow` turns it off.
- **Url patterns.** Record pages are written as `url: /orders/{id}`. `I am on the "..." page` and `page.open()`
  fill the parameters from stored variables; `I should be on the "..." page` accepts any value there; codegen's
  `open(String id)` and the recorder understand patterns. New `com.accelerator.model.UrlPattern`.
- **Page states.** When `--explore` clicks something that replaces the page's heading and most of its fields at the
  same url (a wizard step, another view of a single-page app), the state gets a page file of its own
  ("Checkout Payment"), recorded in the crawl report, instead of being merged into the page's file.
- **crawl.yaml.** Crawl settings in a file (or `--config <file>`): start pages, maxPages, maxDepth, maxMinutes,
  delayMs, allow and block lists, risky words, follow, scope, include, crawl, explore, exploreClicks. Unknown keys
  are errors; command-line options win. New options `--max-depth`, `--max-minutes`, `--delay`, `--allow`. Urls left
  out by block, allow or depth are in the crawl report with the reason.
- `kind: file` for file inputs.

### Changed (roadmap phase 1 of the AutoCrawl merge: foundation)
- **Modules.** The single `selenium-accelerator` jar is now a multi-module build with one version:
  `accelerator-model` (page file format, locator grammar, reader, validator, migrator; no browser code),
  `accelerator-core` (Selenium runtime, page objects, healing, components, data, listeners),
  `accelerator-bdd` (Cucumber steps), `accelerator-discovery` (scan, crawl, explore, watch, record, heal, codegen),
  `accelerator-cli` (one command line, plus a self-contained `-all` jar) and `accelerator-tests` (the framework's own
  checks and samples, not published). TestNG-only projects no longer need Cucumber on the classpath.
- **Page file format version 2.** `schemaVersion: 2`, `extends:` (pages whose elements this page also has, looked up
  before common.yaml), `frames:`, `ready:`, url patterns (`/orders/{id}`), and a long form for elements with `kind`,
  `locators`, `frame`, `rules`, `data` and `waitFor`. Version 1 files are read as before. Unknown keys, kinds and
  rules, undeclared frames and locators that don't compile are errors. `extends` works now; `kind`, `rules` and
  `data` are read and checked for the later phases; `frame`, `ready` and `waitFor` are applied since phase 4.
- **Engine-neutral locators.** Every locator form compiles to plain CSS or XPath (`link=` and `partialLink=` are now
  XPath on `<a>` text; `id=` and `name=` attribute selectors; `class=` accepts several classes), so the same locator
  finds the same elements in any browser engine. New `role=button[name='Pay']`: explicit or implied ARIA role plus
  accessible name. Locators print as written in the page file (`id=username`) in logs and reports.
- **One command line.** `generate-page.ps1` / `.bat` / `.sh` run `com.accelerator.cli.Main` with commands: `scan`,
  `crawl`, `explore`, `watch`, `record`, `validate`, `migrate`, `heal`, `codegen`, `version`, `help`; the old flags
  still work. `java -jar accelerator-cli-<version>-all.jar <command>` runs without Maven from a project folder.
- The generator writes `schemaVersion: 2`, reads long-form elements when merging, and `heal` and the record
  comparison change only the locators of a long-form element.

### Upgrade notes (phase 1)
- Dependency: replace `com.accelerator:selenium-accelerator` with `accelerator-bdd` (Cucumber projects) or
  `accelerator-core` (TestNG only), plus `accelerator-cli` in test scope for the generator scripts.
- Copy the new `generate-page.ps1` / `.bat` / `.sh` (they start `com.accelerator.cli.Main`).
- Imports: `com.accelerator.bdd.repository.ObjectRepository` -> `com.accelerator.repository.ObjectRepository`;
  `com.accelerator.bdd.repository.PageFileValidator` -> `com.accelerator.model.PageFileValidator`;
  `PageDefinition` -> `com.accelerator.model.PageModel`; the deprecated `com.accelerator.bdd.repository.LocatorParser`
  is gone (use `com.accelerator.locator.LocatorParser`).
- Run `.\generate-page.ps1 migrate` once to add `schemaVersion: 2` to the page files, and copy the new
  `schemas/page.schema.json`.
- `link=` and `partialLink=` now match `<a>` elements by their normalized text, hidden links included.

### Added (roadmap phase 2: faster authoring)
- **`generate-page.bat`** for cmd and for machines where PowerShell scripts are blocked: the same arguments and
  behaviour as `generate-page.ps1`, in the accelerator and in projects from the archetype. The classpath goes to
  java in an argfile (`target/generator.args`), so its length is not limited by cmd.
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
- **Watch mode**: `generate-page --url / --watch` opens a visible browser; every page you open is scanned once it has
  loaded (pages that differ by an id count once, existing files are merged), and the Capture button, Alt+Shift+C or
  `c` + Enter merge an open dialog, tab or panel into the page's file. A form, dialog or tab that opens on the same
  page (e.g. "Add expense") is merged by itself once its new fields have settled (`--no-auto-capture` to turn off).
  A status pill next to the Capture button shows on the page what is being scanned and what was saved.
- **Merging**: an element is "already in the file" only if its best locator is there, or a fallback is there under
  the same name. A shared generic fallback (`css=button[type='submit']`) no longer hides a new element, so an edit
  form's "Save" button is added next to the add form's button. `q` + Enter or closing the browser ends it
  and writes the crawl report. Other sites and sign-out or download pages are not scanned. Also usable from code:
  `Watcher.start(driver, ...)`, `step()`, `finish()`.
- **Page objects that follow the page file**: `--code` writes `<Page>Base` (elements and generated methods,
  rewritten on every run) and `<Page> extends <Page>Base` (written once, for your own methods); `--single-file` keeps
  one class. New generated methods: values (`nameValue()`, a dropdown's selected text, `isCfo()` for checkboxes and
  radios), `isLoaded()` and `waitUntilLoaded()`, run by `open()`, and `open(String id)` when the page file's url names
  one record. `BasePage` has `openPath(path)` and the `onOpened()` hook; `SmartElement.selectedText()`.
- **More from `--code`**: links return the page they open (from the fingerprint's href and the page files' urls),
  `pages/common.yaml` becomes `CommonPage` with `common()` on every page, `${...}` elements get their action
  (`clickRemoveItem(String item)`), date inputs take a `LocalDate`, file inputs `uploadX(Path)`, tables give a
  `WebTable` and messages `isXDisplayed()`. `--test` writes a TestNG class per page; the feature template fills in the
  whole form and sends it. `BasePage.whenLoaded()` for a page reached by a click.
- **Record numbers and counts**: headings, buttons and links whose text has a record number (EC-2026-00002) or a
  count badge (In progress 13) are named and found by the part that stays (`//h3[contains(normalize-space(),
  'In progress')]`); `--validate` warns about text locators with a record number. `--watch` adds a status, alert or
  toast message that appears after an action (e.g. "Profile saved.").
- **Record data in page files**: a heading, link or button whose text is a value in one of the page's fields (the
  person's name on their profile) is named after its role ("Page heading" for the h1) and found by its place
  (`css=main h1`), not its text, so it works for every record.
- **Data is kept out of page files**: an element whose text or label holds a record number, e-mail address or
  known value is written once for the list, with `${record}`, `${email}` or `${name}` in its locator and the value as
  a comment; amounts, dates, times, phone numbers, ages and percentages are cut from names and locators. Known
  values come from `generator.data.values`, `src/test/resources/generator/data-values.txt` (`generator.data.file`)
  and from comparing two records: `--watch` and `--crawl` check the second record of a page against its file and
  rename elements named after the first record's data. The crawl report lists them under "Looks like data".
- **`--watch` blocks input while it scans**: while the status says scanning or adding, clicks and typing on the
  page are held back (a click shows a progress cursor), so a page can't change halfway through a scan; the page
  is free again when the step ends, and after 30 seconds whatever happens.
- **Sign-in screens and loaded checks**: `--watch` saves a sign-in form shown in place of a page (same address)
  in `login.yaml` and scans the page itself once you have signed in, instead of mixing the two in one file;
  controls caught mid-action ("Signing in…", `aria-busy`) are no longer captured; `--code`'s `isLoaded()` checks
  the page's own h1, or the first stable element that isn't on every page (not `body`, `main`, header or nav);
  a page file with a `# placeholder:` line (the template's `home.yaml`) is replaced by the first scan;
  `--validate` warns about page-wide elements, mid-action controls and password fields outside `login.yaml`.
- **Project template follows the generator**: the sample page object is what `--code` writes (`HomePageBase` and
  `HomePage`, with a generated test), and new projects get `src/test/resources/generator/data-values.txt`; the
  README shows `--watch`, `--code ... --test` and `--heal`.
- **`--code` on names without a kind word**: an element such as "Page body" (`tag=body`) gets `pageBodyText()`
  instead of field methods; the tag from the fingerprint or a bare `tag=`/`css=` locator decides (inputs, textareas
  and editable elements stay fields, `select` becomes a dropdown).
- **Crawl report layout**: the site is named once and the tables show paths and file names, so rows stay readable;
  the report and url lists are written to a temporary file and swapped in, so an open viewer never shows them empty.
- **Components**: `DatePicker` (native, typed, calendar pop-ups), `Autocomplete`, `Modal`, `Toast`, `DataGrid`
  (ARIA grids incl. AG Grid, with scrolling through virtualised rows), `RichTextEditor` (contenteditable and iframe
  editors), `FileDropZone`, with Cucumber steps for each.
- **Test data**: `Fake` (Datafaker: `${fake:fullName}`, unique `Fake.email()`, `Fake.fill(Customer.class)` for
  records and POJOs), `Database` (JDBC: query, insert with automatic cleanup) and database steps.
- **Email and SMS**: `Mailbox` (Mailpit, Microsoft Graph, IMAP) and `SmsInbox` (Twilio) with `code()` and
  `link(...)`, `Mailbox.uniqueAddress()`, and steps for codes and links.

### Fixed
- **Page generator on sites that replace `Array.from`** (MooTools on Joomla sites such as uKnowva, Prototype.js,
  old polyfills): the scan failed with "'[object Set]' is not a valid selector", or with Prototype found only
  message areas. The scanner no longer uses `Array.from`.
- **A page the generator can't scan no longer ends the run.**
  - `--watch` tries such a page 3 times, reports it ("not saved, the scan failed 3 times (...)"), lists it as
    failed in the crawl report and goes on with the other pages. A failed capture is reported and the watch goes on.
  - `--crawl` skips the page and still follows its links.
- **`--watch` cancelled the browser's own dialogs and then stopped.**
  - **The cause:** the watch looks at the browser every half second, and by default a WebDriver command sent while a
    `confirm()`, `alert()` or `prompt()` is open dismisses it. "Delete this record?" was answered with Cancel before
    the person could read it. The error was then taken for a closed browser, because Chrome's messages contain
    "Session info", and the watch ended.
  - **Now:** `--watch` and `--record` start the browser with `unhandledPromptBehavior=ignore`. While a dialog is open
    the watch waits ("waiting: the browser shows a dialog ...") and goes on once it is answered. A closed browser is
    recognised by the kind of error, not by words in the message.
  - Code that calls `Watcher.start(...)` itself calls `Watcher.leaveDialogsToThePerson()` before starting the browser.
- **Fingerprints hold only text a person sees.** For an element in a closed menu or hidden panel, its text and
  surroundings used to include inline `<script>` and `<style>` code (JomSocial menus on uKnowva, Joomla pages),
  which made fingerprints noisy and lowered match scores once that code changed. `fingerprint.js` and `heal.js`
  leave script, style, noscript and template content out. Existing fingerprints are refreshed by the next test run
  on a developer machine (`healing.store.update=true`) or by generating the page again.
- **Shorter error messages**: one line instead of the scanner script and browser capabilities;
  `-Dgenerator.debug=true` shows the full error.

### Changed
- Internal: the page generator is restructured into small classes, one job each (see
  `docs/design/generator-restructure.md`): `Cli` and `Options` (command line, set once), `Urls`, `Scanner` with
  `ScanRequest`, `Capture` with `WritePolicy`, `PageFiles` (the only reader and writer of page files), `SinglePage`,
  `StartPage`, `Explorer`, and for --watch `WatchConsole` (the q/c console loop), `WatchPage`, `WatchSignIn`, `WatchComparison` and `WatchRetries`. No change for projects: the same commands, options, messages, page files,
  fingerprints and reports; `Watcher` and `Recorder` keep their public methods.
- Internal: `SmartElement` leaves finding the element (primary, fallbacks, fingerprint) to `ElementLocator`;
  `DriverFactory` takes each browser's options from `Browser`; page readiness moved to
  `com.accelerator.driver.PageReadiness` (`Waits.pageReady()` and `Waits.appIdle()` are unchanged).
- `ValueResolver` moved to `com.accelerator.data` and `LocatorParser` to `com.accelerator.locator`, so the driver,
  data and healing code no longer depend on the BDD layer. The old classes
  (`com.accelerator.bdd.context.ValueResolver`, `com.accelerator.bdd.repository.LocatorParser`) still work and are
  deprecated. `ShadowBy` (what `shadow=` locators parse to) moved to `com.accelerator.locator` with it.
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
- Projects that import `com.accelerator.bdd.context.ValueResolver` or `com.accelerator.bdd.repository.LocatorParser`:
  change the import to `com.accelerator.data.ValueResolver` or `com.accelerator.locator.LocatorParser` (the old
  ones are deprecated and will be removed in 2.0).
- `--code` now writes `<Page>Base.java` next to your `<Page>.java`. A page object written by an earlier `--code`
  stays as it is (a note says so): move your own methods into a class that extends the base, run with `--force`, or
  keep one class with `--single-file`.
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
