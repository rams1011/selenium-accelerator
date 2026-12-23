# Pick the elements to capture in --watch

Status: implemented on branch `nav-test-from-watch` (not committed), with the proposed answers to the four decisions
(plain text is a `message`, `--watch-first-scan none` added, weak locators added with a warning, Alt+Shift+P).
Differences from the plan:
- renaming is done in a list above the Pick button (one name box per pick), not by double-clicking the outline's label;
- `window.__accWatchPicked()` and `window.__accWatchRename(n, name)` let scripts and tests read and rename the picks;
- the test page is `site/pick.html` (the site's pages are one folder), tested by `PickTest` with and without BiDi.

## Context

In `--watch`, the generator adds elements to a page file in three ways, and you can't choose which elements:

- **The first scan of a page** adds everything the scanner finds (`Watcher.step` → `Capture.capture`).
- **Capture** (the button, Alt+Shift+C, or `c` in the console) adds everything new on screen, scoped to the open dialog when there is one (`Watcher.capture` → `Capture.addNew`).
- **Auto-capture** adds new form fields that stay on screen for two steps (`captureNewFields`; turned off by `--no-auto-capture`).

So the page files get either too much (a whole panel when you wanted one button) or too little. The scanner skips
some elements on purpose:

- elements inside a `<table>` or `role=grid`;
- repeated cards and rows without a record number (`isRepeatedItem`);
- plain text that isn't a message area;
- hidden elements.

The only way to add those today is to edit the YAML by hand.

Pick mode lets you point at the elements you want and adds exactly those, with the scanner's names, locators,
merge rules and fingerprints.

What already exists:

- **`watch.js` already contains the scanner.** It has the scanner's helpers (the `/*SCAN*/` injection) and a `describe(target)` function that returns the name, kind and locators the scanner would give an element. It uses this to record clicks for `flows`.
- **The BiDi channel already carries messages** (`capture`, `click:{json}`, handled in `WatchPage`). Without BiDi, there is a polling fallback (`__accWatchTake`, `__accWatchClick`).
- **The overlay can't be scanned.** The Capture button lives in a closed shadow root, which the scanner never sees. The page is blocked while the generator works (`blocked`, the `.shield`).
- **`Scanner` can be scoped to one element.** Scoping works by a marker attribute (`markDialog` → `[data-acc-explore]` → `ScanRequest.within`).
- **The scope root itself is never collected.** `scan.js` runs `root.querySelectorAll(...)` and then the filters above, so a scope set to one button finds nothing.

## Goals

- In `--watch`, choose single elements, or everything inside one container, and add only those.
- See the name and kind an element will get before adding it, and rename it if you want.
- Picked elements get the same treatment as scanned ones:
  - locators checked from Java (`LocatorParser`);
  - unique names;
  - merged with `PageFiles` (an `# Added by PageGenerator` block);
  - fingerprints recorded for healing;
  - an "already in the file as 'X'" check.
- Anything the person explicitly picks is added, even what a scan skips: table cells, repeated items, plain text.

## Non-goals

- Picking inside iframes or closed shadow roots. `watch.js` runs on the top page only, which is the same limit as Capture.
- Editing or removing elements that are already in the page file.
- Pick mode in `--record` or `--interactive`. Those can reuse it later.
- Any change to `--crawl` or `--explore`.

## 1. In the browser (`watch.js`)

### Entering and leaving pick mode

- **A Pick button** next to Capture, in the same shadow root. Shortcut: Alt+Shift+P. In the console, type `p` (see `WatchConsole`).
- **While picking:**
  - the cursor is a crosshair;
  - a status bar shows "Pick: click elements, Shift+click a container, Enter to add, Esc to cancel";
  - the Pick button turns into **Add (n)**.
- **Esc** cancels and nothing is sent. **Enter** or **Add** sends the selection and leaves pick mode.
- **Pick mode ends without sending** if the page navigates or the tab is closed. The status says so the next time the bar shows.

### Hovering

- **An outline box** follows the element under the pointer. It is drawn in the shadow root as a `position:fixed` box sized from `getBoundingClientRect()`, never by styling the page's own element.
- **A label** above the box shows what the element would be named, from `describe(el)` (e.g. `Save button`, `Status message`).
- **A "weak locator" warning** shows when the best locator is only `position` (the scanner's `weak` quality), e.g. `Button 3 · weak locator`.
- **The target is the nearest element worth naming**, not always the exact node under the pointer:
  - the closest interactive ancestor (the same selector list the click recorder uses: `a, button, [role=button], …`);
  - else a field, a heading or a table;
  - else the element itself, which counts as plain text.
- **Alt+hover** walks up one level per press of ↑ and down with ↓. Use it to choose a parent such as a card or a whole row.

### Selecting

- **Click** toggles the element. Selected elements keep a solid outline and a number. The page never gets the click: it is swallowed in the capture phase, as `blocked` already does for keys, and extended to `pointerdown`, `mousedown`, `mouseup` and `click` while picking.
- **Shift+click** selects a container: "everything inside this". It shows a dashed outline with "all inside".
- **Double-click on the label** of a selected element opens a small text box in the shadow root to rename it. The name is kept as typed. The kind suffix (` button`, ` link`…) is added if it's missing, so the codegen method names stay consistent.
- **Hover menus** close when the pointer leaves them. To pick inside one, open it with the mouse, then press Alt+Shift+P. The outline follows the keyboard (Tab moves through the menu's items, Space selects), so the pointer doesn't need to move.

### Sending

- **Each selected element is marked** with `data-acc-pick="<n>"`. A container is marked `data-acc-pick-all="<n>"`.
- **The message `pick:{json}`** carries `[{n, mode: "one"|"all", name: "<typed name or null>"}]` and the page URL. It goes over BiDi (`__accSend`).
- **Without BiDi**, the same JSON is queued in `window.__accWatchPicks` and taken by `__accWatchTakePicks()`, like capture requests are.
- **The markers stay** until the generator removes them (step 2), so the generator scans exactly the elements that were picked.

## 2. In the generator (`WatchPage`, `Watcher`)

- **`WatchPage`** parses `pick:` messages into a `Pick(url, List<Item>)` record, which `takePicks()` returns, the same way it handles `click:`. A pick request also ends the step's wait at once, as a capture request does.
- **`Watcher.step`**, when picks are waiting and the URL matches a page that has been scanned:
  - block the page (`browser.blocked(true)`), with the status "adding n picked element(s)…";
  - call `Scanner.waitUntilStable`;
  - call the new `Capture.addPicked(driver, page.name(), page.file(), picks, ScanRequest.of(o), WritePolicy.of(o))`;
  - remove every `data-acc-pick*` marker in a `finally`, as `capture()` does with `data-acc-explore`.
- **When the page hasn't been scanned yet or couldn't be scanned**, give the same messages `capture()` gives.
- **Each picked element gets one console line:**
  ```
    pick on /claims: added 'Save claim button'
    pick on /claims: 'Status message' is already in the file
    pick on /claims: added 6 inside 'Filters container'
    pick on /claims: 'Button 3' has only a positional locator (weak): check it, or rename it to a stable name
  ```
  The page status shows a summary: "Page generator: added 2, 1 already there".
- **`--print`** shows what would be added, the same as for Capture.

## 3. In the scanner (`scan.js`, `Scanner`, `Capture`)

New scan option `opts.picked`, `{ one: "[data-acc-pick]", all: "[data-acc-pick-all]" }`. When it is set, the scan
collects only these elements:

- **`one`:** each marked element itself. The skip rules are turned off for it, because the person asked for it:
  - inside a table or grid;
  - a repeated item (`isRepeatedItem`);
  - nested inside a clickable or a message.
- **Hidden elements are still skipped.** A picked element is visible by definition, unless it closed in the meantime, and then the line says "it was gone by the time it was scanned".
- **Plain text** (an element that matches none of the selectors, and `kindOf` would call a `field`) gets the kind `message`. Its name comes from `baseName` (e.g. `Total amount message`), so codegen writes `getTotalAmountMessageText()` and `isTotalAmountMessageDisplayed()`. The new `kindOfPicked(el)` uses this; `kindOf` stays unchanged for normal scans.
- **`all`:** a normal scan with the container as the root, plus the container itself when it matches a selector. The skip rules stay on, the same as a scoped Capture.
- **The typed name** replaces `baseName`. Its kind suffix is added if missing (see 1). `Scanner` still makes names unique against the file (`Save button 2`), and the line says so.

`Capture.addPicked` reuses the `addNew` path: it merges into the page file with `PageFiles` and records fingerprints
for what was written. The only difference is the scan request (`ScanRequest.picked(...)`, a new copy method like
`within`). An element whose locator already resolves to an element in the file counts as "already there" (the
existing merge rule).

## 4. Settings and options

- **`--no-auto-capture`** already exists. The user guide will suggest it together with pick mode, so only what you pick and the first scan go into the file.
- **New option `--watch-first-scan=none`:** don't write anything on a page's first visit, only register the page. Without it, the default is `all` (today's behaviour). With `none`, pick mode is the only way elements get into a page file, which suits sites whose pages are mostly noise. The page file is created on the first pick or Capture.
- **No new properties.**

## 5. Tests

These are browser tests in `accelerator-tests`, run against the local site:

- **`site/pick/` (new):**
  - a page with a form;
  - a table with row buttons;
  - three repeated cards without numbers;
  - a plain-text total;
  - a hover menu;
  - a button with only a positional locator.
- **`PickTest`** drives `watch.js` from the test with `executeScript`, which is the same API the Pick button uses. It does not click the shadow root, which the tests can't reach. The test checks each of the following:
  - one picked button → exactly that element in the YAML, with the scanner's name and locators;
  - a row button inside the table → added, even though a scan skips it;
  - a repeated card → added;
  - plain text → kind `message`, `Total amount message`;
  - Shift+click on the form → all its fields, nothing outside it;
  - a typed name `Save claim` → `Save claim button`; a clash → `… 2`;
  - picking an element already in the file → no change, "already in the file";
  - Esc → nothing sent, markers removed;
  - markers are removed after a pick, even when the scan throws;
  - the page doesn't receive a click while picking: the local page counts its clicks;
  - without BiDi (`--no-bidi` or a stubbed `__accSend`) the queue fallback delivers the pick;
  - `--watch-first-scan=none` → no page file until the first pick.
- **`WatcherTest`**: parsing of `pick:` messages.
- **Manual check:**
  - **OrangeHRM:** pick one row's Edit and Delete icons. Expect weak locators and a warning. This is what the repeated-structures plan fixes properly.
  - **TravelDesk:** pick a claim's status text.
  - **uknowva:** pick the menu items.

## 6. Docs

- **User guide, watch section:** pick mode, its keys, the hover-menu tip, `--watch-first-scan=none`.
- **CHANGELOG Added:** an entry for pick mode.
- **The `Watcher` class javadoc:** add pick mode to its list of the ways to add elements.

## Limitations

- **Pages it can't reach:** iframes, closed shadow roots, and other browser windows.
- **Hover-only elements** need the keyboard route (1). Elements that disappear when the page loses focus (some date pickers) may close when the overlay takes the pointer.
- **Weak locators:**
  - Picking one row of a table or one card gives a **positional** locator for that row. The locator is warned about but still added.
  - It doesn't become a `${row}` element: that is the repeated-structures plan (`repeated-structures-in-scanner.md`). Once that plan is in, a picked row element should go through its row-key logic instead.
- **Plain text** is captured as a `message`. Its text is whatever is there at the time; nothing checks that the text is stable.
- **Many picks at once:** picking 50 elements one by one is slower than a Capture. Pick mode is meant for a handful.

## Rollout

1. `scan.js` `opts.picked` + `kindOfPicked`, `ScanRequest.picked`, `Capture.addPicked`, with tests that mark elements by script (no UI yet).
2. `watch.js` pick mode: overlay, select, rename, send. `WatchPage` and `Watcher` handling, plus the console `p`.
3. `--watch-first-scan=none`.
4. Docs, CHANGELOG, and the manual check on the three projects.

## Critical files

- `accelerator-discovery/src/main/resources/generator/watch.js`
- `accelerator-discovery/src/main/resources/generator/scan.js`
- `accelerator-discovery/src/main/java/com/accelerator/generator/WatchPage.java`
- `accelerator-discovery/src/main/java/com/accelerator/generator/Watcher.java`
- `accelerator-discovery/src/main/java/com/accelerator/generator/WatchConsole.java`
- `accelerator-discovery/src/main/java/com/accelerator/generator/Capture.java`
- `accelerator-discovery/src/main/java/com/accelerator/generator/ScanRequest.java`
- `accelerator-discovery/src/main/java/com/accelerator/generator/Scanner.java`
- `accelerator-discovery/src/main/java/com/accelerator/generator/Options.java`
- `accelerator-tests/src/test/resources/site/pick/` (new) and `PickTest` (new)
- `docs/user-guide.html` and `CHANGELOG.md`

## Decisions for you

1. **Plain text kind.** Should a picked plain-text element be a `message` (proposed), or a new kind such as `text`? A new kind needs changes to the model and codegen.
2. **The first-scan option.** Add `--watch-first-scan=none` now (proposed), or leave the first scan as it is?
3. **Weak locators.** Should a picked element with only a positional locator be added with a warning (proposed), or refused until you pick a parent or rename it?
4. **The shortcut.** Is Alt+Shift+P free on the sites you use? A different key can be chosen.
