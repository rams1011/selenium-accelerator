# Pick and Capture as a browser extension

Status: step 1 implemented (`ExtensionWriter`, `resources/extension/`, `ExtensionWriterTest`, `ExtensionBrowserTest`).
Steps 2 and 3 are not started.

Decided: the plan's defaults (working name "Accelerator Picker", Java export in step 1, Chrome and Edge, feedback
before step 2). Found while building: one click on the icon does open the panel and give access, when the worker opens
the panel itself. Installed Chrome and Edge can load the extension over a debugging pipe, so it was checked end to end
in both without Chrome for Testing; that check isn't part of the suite yet. The Java export switches into frames
itself instead of leaving a comment.

## Context

Pick and Capture work only in a browser that `watch` starts. That needs a terminal, a JDK and Maven, and the person
signs in again in a fresh browser. Manual testers and analysts often have none of these, and SSO or MFA makes the
second sign-in slow.

The work in the page is already JavaScript: `scan.js` (names, kinds, locators), `rows.js` (rows, cards, lists) and
`watch.js` (outline, shortcuts). An extension can run the same scripts in the browser the person already uses.

What Java does after the page scripts, and what each needs in an extension:

| Step | Where today | In the extension |
|---|---|---|
| Fill in `/*ROWS*/` and `/*SCAN*/` | `Scanner.script`, `Recorder.withScanHelpers` | Done when the extension is written (below) |
| Find every locator again, make names unique | `Scanner.verify` | Small JavaScript version |
| Scan iframes | `Scanner.frames` | The scan runs in each frame the extension may access |
| Render YAML | `PageFiles.render` | Small JavaScript version, held to the Java output by a test |
| Merge into a file, leave out `common.yaml`, row hints | `Capture.write`, `PageFiles.merge`, `CommonElements.leaveOut`, `RowEntries` | Stays in Java: local helper (step 2) |
| Fingerprints | `Healer.capture` (a script run in the page), `Fingerprints` | Read in the page, saved by the helper |
| Page objects | `CodeGenerator` | Stays in Java for accelerator projects; plain Selenium Java is written in the extension |

## Goals

- Pick elements or capture a page in Chrome or Edge, in the person's own signed-in browser, with the same names and
  locators as `watch`.
- Useful without Java: review the list, then copy or download it.
- With the helper running: merge into the project's page files, as `watch` does.
- One copy of the scanner. A fix in `scan.js` reaches both `watch` and the extension.
- Nothing leaves the person's machine.

## Not in this plan

- Recording, crawling, healing and navigation tests: these stay in the command line.
- Firefox and Safari.
- Publishing to a store (see "Distribution").
- Replacing `watch`. Some customers block extensions.

## How it works for the person

1. Click the extension's icon on a page. A side panel opens.
2. **Pick**: click elements, Shift+click a container, Enter adds, Esc cancels. Or **Capture**: the whole page, or the
   open dialog.
3. The panel lists what was found: name, kind, first locator, and a mark on weak ones. In the list you can:
   - rename or remove an element
   - change the order of its locators
   - point at it to outline it on the page
4. Export as **page file (YAML)** or **Selenium page object (Java)**: copy or download. With the helper connected,
   **Save to project**.

The list is kept per page address in the browser's storage on disk until it is deleted, so all pages can be downloaded at the end.

## Step 1: the extension on its own

### Files

Static files in `accelerator-discovery/src/main/resources/extension/`:

- `manifest.json`: Manifest V3, with the accelerator's version filled in
- `panel.html`, `panel.css`, `panel.js`: the side panel
- `worker.js`: puts the scripts in the page and passes messages
- `resolve.js`: finds elements by the locator forms the scanner writes (`id=`, `name=`, `css=`, `xpath=`, `text=`,
  `link=`, `shadow=`)
- `export-yaml.js`, `export-java.js`

### Writing the extension

New command: `generate-page extension [--out dir]` (default `target/extension`). It writes the folder that Chrome's
**Load unpacked** opens. `ExtensionWriter`:

- copies the static files
- writes `scan.js`, with the rows script put in, as a named function. Extensions may not build code from text while
  they run, and `scan.js` is a function body that reads `arguments[0]`
- writes the pick mode script with the scan helpers put in

The scripts therefore always come from the same jar as `watch`, and no Node or extra build tool is needed.

### Changes to existing scripts

- `watch.js`: move pick mode (outline, keys, list, rename) to `pick.js`, used by both. `watch.js` keeps the Capture
  button, status, blocking and click record. `pick.js` reports through one `send` function: BiDi or the queue in
  `watch`, an extension message in the extension.
- `scan.js`, `rows.js`: no change expected. Extension scripts run apart from the page's own scripts, so libraries that
  replace built-in functions don't affect them.

### Permissions

| Permission | Why |
|---|---|
| `activeTab`, `scripting` | Read the page, only after the person clicks the icon |
| `sidePanel` | The panel |
| `storage` | The list, for the session, and settings |
| `downloads` | Not asked for: the panel downloads with a link |

No access to all sites. A frame from another site needs its own permission: the panel names the site and offers
**Allow this site**.

### Java export

A plain Selenium class with no accelerator dependency: one `By` field per element, and `click`, `type`, `select` or
`text` methods by kind. `${...}` elements become methods with a parameter. `shadow=` uses `getShadowRoot()`. An
element inside a frame gets a comment naming the frame.

### Edge cases

- Browser pages (`chrome://`, the store): the panel says that extensions can't read them.
- Moving to another site takes `activeTab` away: the panel asks for another click on the icon.
- An extension reload leaves old scripts in open pages: the panel asks for a page reload.
- Closed shadow DOM: extensions can read it (`chrome.dom.openOrClosedShadowRoot`), but tests couldn't find the
  elements. The panel says so and doesn't add them.

## Step 2: the local helper

`generate-page serve` runs in the test project and listens on `127.0.0.1` only. It uses the JDK's own `HttpServer`,
so there is no new dependency.

| Request | Does |
|---|---|
| `GET /status` | Version, project folder, number of page files |
| `GET /page?url=` | The page file for an address and its names, to mark what's already there |
| `POST /preview` | The merge result, without writing |
| `POST /save` | Merges, and saves fingerprints |
| `POST /codegen` | Page objects for that page |

### Changes in Java

`Capture.write` needs a `WebDriver` for three things: whether a `common.yaml` element is on the page, which entries
are rows, and fingerprints. Put these behind an interface, `PageEvidence`:

- `DriverEvidence`: today's code, used by `watch`, `scan` and `crawl`
- `SentEvidence`: answers the extension worked out in the page and sent with the elements

Merging, naming and file writing are then the same code for both.

### Security

- `serve` prints a one-time pairing code, which the person types into the panel. Every request carries the token it
  gives; it ends when `serve` stops.
- Requests are refused without the token, from an origin other than the paired extension, or with a `Host` other than
  `127.0.0.1` (a web page could otherwise reach the helper through its own domain name).
- Writes only inside the project's pages, fingerprints and page object folders. File names come from
  `ObjectRepository.fileName`, never from the request.
- No field values are sent. The scan reads them in the page only to keep data out of names and locators.

## Step 3: later

- Picking inside open shadow DOM, for `watch` too: use the event's `composedPath` and `shadow=` locators.
- Closed shadow DOM, only together with a way for tests to reach it.
- Playwright, C# and Python export.
- Learning data values by comparing two records, as `watch` does.

## Distribution

1. **Load unpacked** from `generate-page extension` for the first users.
2. A **private or unlisted** store listing once it's stable, for automatic updates.
3. **Company policy** for customers whose IT manages extensions.

A store needs a privacy policy and a reason for every permission. A public listing also needs company approval, a
license and someone to support it. The name must be our own.

## Tests

- **`ExtensionWriterTest`** (no browser): every file is there, the manifest is valid and has only the permissions
  above, no placeholder is left, and no script builds code from text.
- **`ExtensionScanTest`**: on the local site's pages (`forms`, `pick`, `rows/*`, `jsp/*`, `shadow`), the extension's
  scan gives the same names and locators as `Scanner.scan`. This is what keeps the two together.
- **Export**: the YAML equals `PageFiles.render` for the same elements, and passes `PageFileValidator`. The Java
  class compiles.
- **`PanelTest`**: the panel served by the local site with a stand-in for the extension functions: rename, reorder,
  remove, export.
- **`PickTest`** passes unchanged after `pick.js` is split out.
- **Step 2**: a missing or wrong token, another origin, another host, and a path outside the project are refused. A
  save gives the same file as `watch` for the same picks.
- **The real extension in a browser**: by hand at first, in Chrome and Edge, with a checklist. Current Chrome no longer
  loads extensions from the command line, so an automated run needs Chrome for Testing.

## Risks

| Risk | What we do |
|---|---|
| Two scanners drift apart | One source, and `ExtensionScanTest` |
| The JavaScript YAML and locator code differ from Java | Tests compare both on the same elements |
| Clicking the icon may not both open the panel and give `activeTab` | Try this first, before building anything else. If it doesn't, open the panel from the worker |
| Customers block extensions | `watch` stays |
| Anyone who installs it can read its JavaScript | Merging, healing and codegen stay in Java |

## Order of work

1. A minimal extension: icon, panel, permission, one scan. Settles the `activeTab` question.
2. Split `pick.js` out of `watch.js`; `PickTest` still passes.
3. `ExtensionWriter`, the `extension` command and `ExtensionScanTest`.
4. The panel, `resolve.js`, both exports and their tests.
5. User guide, changelog, and a check by hand in Chrome and Edge. **Step 1 is done: let a few people use it.**
6. `PageEvidence`, then `serve`, pairing and Save to project.

## Decisions needed

1. **Name.** Suggested: a neutral working name, "Accelerator Picker".
2. **Java export in step 1?** Suggested: yes. It makes the extension useful to people without the accelerator.
3. **Edge from the start?** Suggested: yes, the same files, checked in both.
4. **Stop after step 1 to get feedback?** Suggested: yes. The helper is worth building only if people use step 1.
