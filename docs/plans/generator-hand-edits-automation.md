# Generator: remove the hand edits generated page files need, for any web application

Status: all implemented. A (`common.yaml`) and E (rows) are described in `common-elements.md` and
`repeated-structures-in-scanner.md`; F is `SignInSetup`, `SignInSettings` and `SignInSettingsTest`; B and C are in
`scan.js` (`NamesAndLocatorsTest`), D in `CodeGenerator.anchor`.
B differs from the plan: a counter id is kept for a field with a label of its own (address1 "Street"). C: short common
words in capitals (SIGN IN) are changed too, and only the first word keeps its capital.
F differs from the plan: the sign-out button comes before the user's menu as the signed-in element, since its name and
text hold no personal data; a menu link is the last choice; every locator is checked against a copy of the sign-in form;
`generator.user.widget.words` was left out until an application needs it.

## Context

The page generator writes a good first draft, but a generated project needs hand edits before tests work well. A
recent project showed seven kinds. None of them is specific to that application: they come from patterns most web
applications share (a layout around every page, a sign-in form, lists of records, CSS frameworks):

| # | Problem | Typical example |
|---|---|---|
| 1 | Shared layout (header, menu, search, footer) is repeated in every page file | dozens of identical elements in each file |
| 2 | The generated `isLoaded()` checks an element every page has | the logo, so it passes on the wrong page or the sign-in page |
| 3 | Sign-in settings (`auth.*`, the test user) are written by hand | although `--watch` saw the sign-in happen |
| 4 | Locators hold the signed-in user's personal data | `//button[normalize-space()='<user's full name>']` |
| 5 | Fallbacks are too general | `css=button.button`, `css=div[role='button']` |
| 6 | Names are copied in capitals | `LOGIN button` |
| 7 | Lists of records become one element per record | profile or detail links; rows with counter ids `item0` … `item7` and symbol-only buttons (`+ link`, `"- link"`); avatar lists with position-only locators (`Link 7`) |

Goal: the generator handles all of this itself, for any application, so a project from one `--watch` session signs
in with `Auth.signInAs` and has clean page files without developer edits.

Every rule below uses only signals found in ordinary HTML:
- the DOM structure;
- `href` shapes;
- ids, classes and ARIA attributes;
- forms with a password field;
- what differs between pages, records or users.

No application names, ids or words specific to one product are built in. Where a rule needs a word list (user-menu
words, generic class names, symbol words), the list is a default that a project can extend in config.

Not automated, because it can't be inferred reliably: naming a message area by its meaning, for example turning a
generic "System message container" into "Login error message".

## Decisions (from the user)

- Shared elements move to `common.yaml` when found in **2 or more** page files.
- Page objects reach moved elements only through `page.common()`.
- Sign-in settings are **written** to `src/test/resources/config/default.properties`, only when it has no `auth.*`
  lines yet, and printed.
- The typed **user name** goes to `users.user.username`, and the **display name** shown after sign-in goes to
  `generator/data-values.txt`. The password is never read.

## Workstreams, in implementation order

### A. Shared elements to `common.yaml`

**Rules**
- **Same element**: same name and same primary locator (trimmed). A copy under another name stays on its page,
  because tests may use that name.
- **Moves** when the same element is in at least `generator.common.min.pages` page files (default 2).
- **Removed from pages without appending** when `common.yaml` already has it.
- **Stays**:
  - elements with `frame:`;
  - name conflicts with `common.yaml` (reported);
  - `# placeholder:` files;
  - files named in another file's `extends:`;
  - flow-style files.
- **The moved block** is the copy with the most locators, long form preferred, with its key-line comments.

**Code**
- **New `accelerator-discovery/.../generator/CommonElements.java`**: `known(dir)`, `isCommon(e, known)` and
  `extract(dir, print)` → `Summary`. Text-based like `PageFiles`.
  - `isCommon` is stricter than `PageFiles.known`: the scanned primary locator must equal a common **primary**, or
    the name must match and the locators overlap. Generic common fallbacks alone don't count.
- **`PageFiles`**: `removeBlock(content, name)` and `block(content, name)`, built on the existing `keyLine` and
  `blockEnd`.
- **`Fingerprints`** (`accelerator-core/.../healing/Fingerprints.java`): `remove(page, element)`. The extraction moves
  each fingerprint to the key `common`, which is where runtime healing looks for common elements.
- **`Capture.capture`**: drops scanned elements that `isCommon` finds in `common.yaml`. This is the single write path
  for scan, crawl, explore states, watch, auto-capture and the watch sign-in.
- **Extraction at the end of each run** (not with `--print`, `--diff`, `--no-common` or `generator.common=false`):

  | Run | Where |
  |---|---|
  | crawl, explore, `--urls`, `--sitemap` | `Crawler.crawl`, before `report.write`, after the workers finish |
  | watch | `Watcher.finish()`, which also runs on Ctrl+C |
  | scan | `Cli.run`, after `SinglePage.write` |
  | record | `Recorder.run` |

  The crawl report gets a section "Moved to common.yaml" via `CrawlReport.common(Summary)`.
- **`ObjectRepository.find`** (`accelerator-core/.../repository/ObjectRepository.java`): `"Other Page > Element"`
  falls back to `common.yaml` when the other page and its `extends` don't have it. Without this, moving an element
  breaks references such as `auth.signed.in=Home > User menu button`, `ready:` entries and steps written as
  `"Orders > Search box"`.
- **`Recorder.PageFile`**: seed `byLocator` and `names` from `common.yaml`, so menu clicks use the common names.
- **`UiDiff.compare`**: common elements count as known for "new". They are checked for "found by a fallback" where a
  locator works, never for "missing" (the sign-in page has no menu).
- **`Flows.element`**: look in the page's elements, then `common.yaml`'s.
- **Switches**:
  - `generator.common=true` and `generator.common.min.pages=2` (defaults file);
  - `--no-common`;
  - command `accelerator common [dir] [--print] [--min-pages n]` and the flag style `--common`, registered in
    `accelerator-cli/.../Main.java` like `stability`, for already-generated projects.

### B. Locator hygiene (in `accelerator-discovery/src/main/resources/generator/scan.js`, `candidates()`)

- **Generic fallbacks.** Don't offer a `class` candidate when the class is the tag or kind word, or a generic word:
  button, btn, link, item, row, col, container, wrapper, content, box, card, text, label, icon, input, field. This
  covers framework classes such as `button.button` or `a.link`. Don't offer `tag[role=x]` when the role is only what
  the kind already says: `div[role='button']` for a button. The word list is a default, extended by
  `generator.generic.classes`.
- **Counter ids.** An id ending in a number is not stable when two or more other ids on the page share its prefix
  with other numbers (`item0`, `item1`, …). `stableId` gets a page-level check (`counterId(el)`), and the id
  candidate is skipped.

### C. Names (`scan.js`, `baseName()`)

- **Capitals.** All-capital words of 5 or more letters become capitalised (`LOGIN` → `Login`, `SUBMIT` → `Submit`).
  Shorter ones stay as acronyms (`API`, `ID`, `FAQ`). The locator keeps the exact text.
- **Symbol-only text** (`+`, `-`, `−`, `×`, `…`, `›`, `<`, `>`): use `aria-label` or `title` first, else a word:
  Add, Remove, Close, More, Next, Previous. Inside a record family (E) the row's value becomes the parameter. Icon-only
  elements (an `<i>`/`<svg>` with no text) follow the same order.

### D. Page-loaded check (`CodeGenerator.anchor`, `accelerator-discovery/.../generator/CodeGenerator.java`)

- `anchor(page, allPages)` prefers elements whose primary locator is in no other page file read in the same run,
  before falling back to today's order.
- On the sign-in page (`auth.page`, or a page with a password field), it prefers the user name field.
- With A, shared logos and menus usually leave the page files anyway; this also covers projects with
  `--no-common`.

### E. Record families (`scan.js`, before the element loop; reuses `isRepeatedItem`, `uniqueXpath`, `paramOf`)

A family is 3 or more look-alike links, buttons or tabs with a data signal. Structure alone is not enough: menus
look alike too, and must stay separate elements. The signals:

| Signal | Example |
|---|---|
| The same href template with an id or slug segment | `/users/{id}`, `/products/{id}-{slug}`, `?id={n}` |
| Counter ids (from B) | `item0` … `item7`, `row-1` … `row-9` |
| Symbol-only or icon-only controls in rows that differ by text | `+` / `-`, `×`, a trash icon per row |
| Today's record numbers and known values | order or ticket numbers, names from `data-values.txt` |

For each family:
1. **Value per member**: its own text when the texts differ (the shortest unique leading words, e.g. a person's or
   product's name); otherwise its row's text (the nearest ancestor holding one member) without the symbols.
2. **Parameter name**, in order:
   - href segment words for people (profile, user, users, people, person, member, employee, customer, contact,
     author) → `${name}`; extendable by `generator.family.people.words`;
   - otherwise the singular of the href segment, the container's heading, `aria-label` or id (`/products/…` →
     `${product}`, a "Tags" list → `${tag}`);
   - otherwise `${item}`.
3. **Element name**: the members' shared words + kind, or the symbol word + parameter: `Profile link`,
   `Product link`, `Add tag link`, `Remove tag link`. Members that differ in symbol or class become separate families.
4. **Locators**:
   - href families: `//a[starts-with(@href, '<prefix>')][contains(normalize-space(), '${name}')]`;
   - row families: `<container>/<row>[contains(normalize-space(), '${tag}')]//<tag>[<distinguisher>]`, where the
     distinguisher is the symbol text, the id prefix (`starts-with(@id, 'item')`), `aria-label` or a stable class.
   - table rows: the cell-based form already used for tables, keyed by the row's text.
5. **Check**: each member's value must find exactly that member, and a nonsense value must find nothing. If not,
   the family is dropped and the members are handled as today.
6. **Write**: one element with `params` (written today as `# ${name}: e.g. <first member's value>`) and `covers`,
   the members' own would-be primary locators.

The example value in the comment is the first member's text, except when it is the signed-in user's display name or
another value from `data-values.txt`; then a different member's value is used.

Also:
- **Position-only list items** (only a `position` candidate, inside a list of 3 or more look-alike items, such as
  `Link 7`) are skipped as data and reported under "Looks like data".
- **`--merge` collapses old per-record elements**: existing elements whose primary locator is in a new family
  element's `covers` are replaced by it, reported as `replaced 8 element(s) named after data by 'Profile link'`
  (`PageFiles.merge`, new field `ScannedElement.covers`).

### F. Sign-in setup from `--watch`

- **`scan.js`** marks fields in a form that has a password input: `signin: username | password | submit`
  (new `ScannedElement.signin`).
- **`watch.js`**, on submit of that form, sends the user-name field's **value only** over the existing `__accSend`
  channel (BiDi, or the polling fallback). The password field is never read.
- **`WatchSignIn` / `Watcher`**, once the form is gone (signed in) and before the first page is scanned:
  1. Probe the page for the user widget, in order:
     - an element whose text equals or starts with the typed user name (many apps show the e-mail or login);
     - in the header, banner or top navigation, an element whose id, class, `aria-label`, `title` or `alt` contains
       user, account, profile, avatar, me or person (default words, extendable by `generator.user.widget.words`);
     - a sign-out / log-out / sign off link or button, and the toggle that opens the menu holding it.
  2. Take its text as the display name if it looks like a person's name (2–4 capitalised words, not a known label)
     or is the typed user name or an e-mail.
     Call `DataValues.learn(name)` before scanning, so no locator or name holds it, and append it to
     `generator/data-values.txt` once, with a comment.
  3. After that page is written, the **signed-in marker** is the user widget's element in the page file, or else the
     sign-out link, as `<Page> > <Element>`. A references fallback to `common.yaml` (A) keeps it working after the
     element moves.
  4. Append to `default.properties` (path from `generator.auth.file`; skipped if any `auth.` line exists):
     ```
     # Sign-in, written by the page generator on <date> from what --watch saw
     users.user.username=<typed user name>
     auth.page=Login
     auth.username=<field name>
     auth.password=<field name>
     auth.submit=<button name>
     auth.signed.in=Home > User menu button
     ```
     Then print it, with `Set UI_USERS_USER_PASSWORD to the password; tests sign in with Auth.signInAs("user")`.
     The old hint line in `WatchSignIn` is replaced by this.
  5. Report it in the crawl report: section "Sign-in".
- **Not for crawl or scan:** they sign in with `--select`, `--click` or `--interactive` and see no form submission;
  they keep the printed hint.

### G. Docs and tests

**Docs**
- README: Generating, commands (`common`), settings.
- `docs/user-guide.html`:
  - Capturing pages (sign-in setup);
  - Header, menu and footer: `common.yaml` (now automatic);
  - After generating;
  - How the generator scans a page (families, counter ids, names, fallbacks);
  - All options;
  - Configuration;
  - Command line;
  - Troubleshooting.
- CHANGELOG.
- The defaults file.

**Tests**

New LocalSite pages in `accelerator-tests/src/test/resources/site/` (LocalSite serves the folder):
All are generic and share one layout (header with logo, menu, search and a user menu with a sign-out link):
- `people.html`: person cards with `/profile/{id}-{slug}` links, and a side menu **not** in `<nav>` that must stay
  separate elements;
- `products.html`: a table of products with `?id=n` links and a trash icon per row;
- `tags.html`: rows with counter ids and `+`/`-` links, and an avatar list with no text;
- `styles.html`: an all-capitals button, a `button.button` class and a `div[role=button]`;
- the existing `signin.html` → `members.html` flow gets the shared layout and a display name in the user menu.

Unit tests (no browser):
- `CommonElementsTest`: every rule in A, `--print`, idempotence, fingerprints moving;
- `PageFilesTest` additions: `removeBlock`, merge collapse;
- `ObjectRepository` "Page > X" falls back to common;
- `CodeGeneratorTest`: anchor skips elements shared with other pages;
- the `default.properties` writer: skipped when `auth.*` exists.

Browser tests (`GeneratorCrawlTest`, `GeneratorDiscoveryTest`):
- **A**: a crawl puts the shared layout into `common.yaml` only, and the `--urls --merge` rerun stays "nothing new";
- **B, C**: no generic fallbacks, `Login button` naming, no counter ids, icon-only controls named by `aria-label`;
- **D**: no page's `isLoaded()` uses the logo or another shared element;
- **E**:
  - `Profile link` with `${name}`, `Product link` with `${product}`, `Add tag link` / `Remove tag link` with `${tag}`;
  - the side menu stays separate;
  - `Link N` avatars are skipped;
  - a `--merge` over old per-record elements collapses them;
- **F**: a watch on `signin.html` → `members.html` with a typed user name writes the `auth.*` block, learns the
  display name, and `Auth.signInAs("user")` then works in a test.

**Test safety:** generator browser tests use temporary `--out` folders but the shared fingerprint store. Point
`healing.store` at a temporary folder in `GeneratorCrawlTest`, `GeneratorDiscoveryTest` and `OptionsTest`, so moving
fingerprints never touches the samples' real `fingerprints/`. Check `git status` after the suite.

## New settings (all in `accelerator-defaults.properties`, overridable per project)

| Setting | Default | Used by |
|---|---|---|
| `generator.common` | `true` | A |
| `generator.common.min.pages` | `2` | A |
| `generator.generic.classes` | (empty; adds to the built-in list) | B |
| `generator.family.people.words` | (empty; adds to the built-in list) | E |
| `generator.user.widget.words` | (empty; adds to the built-in list) | F |
| `generator.auth.file` | `src/test/resources/config/default.properties` | F |

`scan.js` receives the word lists from `Scanner` with the other scan options, so no word is fixed in the script.

## Critical files

- **`accelerator-discovery/.../generator/`:**
  - new `CommonElements.java`;
  - `PageFiles.java`, `Capture.java`, `ScannedElement.java`, `Scanner.java` (new fields from scan.js);
  - `Crawler.java`, `CrawlReport.java`, `Watcher.java`, `WatchSignIn.java`, `Recorder.java`;
  - `Cli.java`, `Options.java`, `UiDiff.java`, `Flows.java`, `CodeGenerator.java`, `DataValues.java`.
- **`accelerator-discovery/src/main/resources/generator/`:** `scan.js`, `watch.js`.
- **`accelerator-core`:**
  - `healing/Fingerprints.java`, `repository/ObjectRepository.java`;
  - `resources/config/accelerator-defaults.properties`.
- **`accelerator-cli/.../Main.java`.**
- **Tests:** `accelerator-tests` (new site pages and tests).
- **Docs:** README.md, `docs/user-guide.html`, CHANGELOG.md.

## Verification

1. **Focused runs per workstream**, using a scratchpad suite XML that includes `LocalSiteSetup`:
   `mvn -B -o test -Pframework -Dheadless=true -Dsurefire.suiteXmlFiles=<xml>` from `accelerator-tests`.
2. **Full suite**: `mvn -B install -Pframework -Dheadless=true`, in the background, about 15–20 minutes. Expect
   0 failures and a clean `git status` apart from the intended changes.
3. **Public practice sites** (no sign-up of ours needed), crawled into temporary folders, to check the rules are
   not tuned to one app: a site with a shared header and footer, a product list, and a demo sign-in form with
   published test credentials. Check that shared layout lands in `common.yaml`, product links become one element,
   and no generic fallback or capitalised name is written. Findings that need a rule change go back into the plan.
4. **Any real application you own**, after `mvn install`:
   - on an existing generated project: `accelerator common --print`, then `common`, on a copy of its pages — the
     shared layout moves, `validate` is clean, and `codegen` gives `CommonPage` and `isLoaded()` checks that aren't
     shared elements;
   - you run one new `--watch` sign-in into a fresh folder: `default.properties` gets the `auth.*` block, the display
     name is in `data-values.txt` and in no locator, record lists come out as one element each, and a generated
     sign-in test passes with only `UI_USERS_USER_PASSWORD` set.
