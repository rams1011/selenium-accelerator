# SmartElement: final design

The design that `docs/plans/playwright-style-smart-element.md` leads to. **Implemented** (2026-12-12). It uses the
plan's proposed answers to its three open decisions:
- the API is renamed;
- `healing.fail` is on when running on CI;
- `timeout.action` is 15 s.

No backward compatibility: it replaces today's `SmartElement` and `ElementLocator`.

## 1. Principles

1. **Wait for the element, not the page.** An action waits only until **its** element can take it. There's no global wait for requests.
2. **Look again on every try.** No found element is kept between tries, so stale elements can't happen.
3. **One deadline per call.** Every action, check and assertion has one deadline for all of its locators and checks together. Nothing waits one locator after another.
4. **Exact or fail.**
   - The first locator that finds anything decides which element is meant.
   - Two matches is an error.
   - Nothing is forced unless the code says `force()`.
5. **Say why.** A failure names the condition that never held (covered by what, still moving, disabled, read-only, 2 matches, not found).
6. **Healing never hides problems.** It is used only when nothing is found at all, is never kept between actions, and fails CI runs when `healing.fail` is on.

## 2. Parts

```
ObjectRepository ──builds──▶ SmartElement ──uses──▶ ElementLocator ──▶ Resolution
   (page files)               │  (API: actions,          (locators, frame,      (found / none / ambiguous)
                              │   checks, assertions)     nth, healing)
                              ├──uses──▶ Actionability ──runs──▶ actionability.js (in the browser)
                              ├──uses──▶ ActionWait (waitFor: after an action)
                              └──uses──▶ Deadline (one clock per call, growing tick)
```

| Part | Responsibility | State |
|---|---|---|
| `SmartElement` | The public API. Each call runs one loop under one `Deadline`, and reports one Allure step. | name, kind, frame, nth, waitFor, forced flag. **No found element.** |
| `ElementLocator` | `resolve()`: one look with every locator, in order, with no waiting. Fingerprint healing. | locators, page file, raw locators. **No `healedBy`.** |
| `Resolution` | The result of one look. | `Found(el, by, index)`, `None`, or `Ambiguous(by, count)` |
| `Actionability` | One browser call that says whether the element can take an action now, and if not, why. | none |
| `actionability.js` | The checks themselves, run in the page (§5). | none |
| `Deadline` | The time left in one call, and the tick: 50 ms, growing to `wait.polling.ms`. | start, timeout |
| `ActionWait` | The page file's `waitFor:` after an action: api, visible, gone, url. | unchanged |

## 3. Finding the element: `resolve()`

```
resolve():
    enter frame if the element has one (frame: in the page file), else the page
    for each locator in order (primary first, then fallbacks):
        matches = findElements(locator)            // no waiting
        if matches is empty: continue              // only now is the next locator tried
        if nth is set:       return Found(matches[nth]) or None if there aren't that many
        if matches > 1:      return Ambiguous(locator, matches.size)
        return Found(matches[0], locator, index)   // even if it is hidden: it decides
    return None
```

- **A hidden element found by an earlier locator wins.** A later locator never answers for it, so a look-alike can't stand in.
- **A locator that can't be evaluated on this page** (an invalid selector, say) is treated as "finds nothing" and logged once.
- **When a fallback is used** (index > 0), it's written to the healing report as `fallback`, and logged as `SELF-HEAL` once per element and run. The next call starts from the primary again.

## 4. One loop for everything

Every call (action, wait, check or assertion) runs the same loop with what it needs:

```
run(what, needs, timeout):
    deadline = Deadline(timeout)
    lastReason = "not found with " + locators
    loop:
        r = resolve()
        if r is Ambiguous:                  fail now: "<name>: 2 elements match <locator> (<page file>)"
        if r is None:
            if no locator found anything for healing.after.ms:
                r = fingerprintHeal()       // §8; never used when a locator found something
        if r is Found:
            check = needs.isEmpty() ? OK : Actionability.check(r.el, needs)
            if check.ok:
                try: return what.apply(r.el)       // native WebDriver
                catch stale / intercepted / not interactable: lastReason = …   // next tick, never JavaScript
            else: lastReason = check.reason       // "covered by div.modal-backdrop", "moving", …
        if deadline.passed: fail "<name> can't be <action>ed: <lastReason> (after <t> s)"
        sleep(deadline.tick())
```

A forced call (`force()`) uses `needs = {attached}` and acts with JavaScript. Its Allure step is marked `[forced]`.

## 5. Actionability checks (`actionability.js`)

One `executeAsyncScript` per try. It returns `{ok, reason, detail}`:

| Check | Rule | Fails with |
|---|---|---|
| attached | `el.isConnected` | `detached` |
| visible | width and height > 0, `visibility` isn't hidden, no `display:none` on it or its parents, `opacity` > 0 | `hidden` |
| stable | `getBoundingClientRect()` the same in two `requestAnimationFrame`s | `moving` |
| inView | if outside the viewport: `scrollIntoView({block:'center'})`, then measure again | (scrolls, then checks again) |
| receivesEvents | `elementFromPoint(centre)` (through open shadow roots) is the element or inside it | `covered by <tag#id.class>` |
| enabled | not `disabled`, no `aria-disabled=true`, not inside `fieldset[disabled]` | `disabled` |
| editable | enabled, not `readonly`, and an input, textarea or contenteditable | `read-only` / `not editable` |

What each action needs:

| Action | Checks |
|---|---|
| `click`, `doubleClick` | attached, visible, stable, inView, receivesEvents, enabled |
| `hover` | attached, visible, stable, inView, receivesEvents |
| `fill`, `clear` | attached, visible, enabled, editable |
| `press` | attached, visible, enabled |
| `select` (native) | attached, visible, enabled |
| `select` (custom) | as `click`, for the box, then for the option |
| `check`, `uncheck` | as `click` (the element or its label) |
| `upload` | attached (a file input is often hidden) |
| `scrollIntoView` | attached |
| reads (`text`, `value`, `attribute`) | attached |

Per element, in the page file's long form: `stable: false` (or `unstable()` in code) skips the stable check (for
spinners and carousels). Components that click elements found some other way (an option in a pop-up, a grid cell)
use `Actionability.click(element, what)`, which runs the same click checks.

## 6. The API

### Building (used by `ObjectRepository` and generated page objects)

```java
static SmartElement of(String name, By primary, By... fallbacks)
SmartElement kind(Kind k)                     // kind: in the page file
SmartElement inFrame(String name, By frame)   // frame:
SmartElement waitAfter(ActionWait w)          // waitFor:
SmartElement definedIn(String pageFile, List<String> rawLocators)
SmartElement alongside(String name, By by)    // another element in the same frame (a dropdown's options)
SmartElement first()                          // = nth(0)
SmartElement nth(int i)                       // nth: in the page file; one of several matches, on purpose
SmartElement force()                          // a view that skips the checks and acts with JavaScript
SmartElement unstable()                       // stable: false: actions don't wait for it to stop moving
```

Each of these returns a new `SmartElement`, so they can be chained safely and shared between threads.

### Actions (wait until actionable, then act; each is one Allure step)

```java
SmartElement click()
SmartElement doubleClick()
SmartElement hover()
SmartElement fill(String text)                // focus, clear, type
SmartElement fillSecret(String text)          // same, masked in reports and logs
SmartElement clear()
SmartElement press(Keys key)
SmartElement select(String optionText)        // native <select>, or a custom dropdown: open, click the option
String selectContaining(String part)          // waits for an option containing part; returns the option's full text
SmartElement selectValue(String value)        // native <select> only, by value
SmartElement check()                          // ticks a checkbox or radio; nothing if already ticked
SmartElement uncheck()
SmartElement upload(Path file)
SmartElement scrollIntoView()
SmartElement thenWait(ExpectedCondition<?> c) // after the last action, like waitFor: in code
```

### Reads (wait until attached, then read once)

```java
String text()          // visible text, trimmed
String value()
String attribute(String name)
String selectedText()  // native or custom dropdown
boolean isEnabled()
boolean isChecked()
int count()            // how many elements the deciding locator matches now (0 if none)
```

### State now, and waits (no exceptions from `isVisible`)

```java
boolean isVisible()                      // one resolve(): the deciding element is visible now
SmartElement waitUntilVisible(int s)     // one deadline for all locators; fails with the last reason
SmartElement waitUntilHidden(int s)      // gone or hidden, by every locator; fails naming what is still shown
boolean becomesVisible(int s)            // as waitUntilVisible, but returns false instead of failing
String shownBy()                         // the first locator (every one counts) that shows something now, or null
```

### Assertions (retry until true or `timeout.explicit`; pass the moment they're true)

```java
shouldBeVisible()       shouldBeHidden()
shouldBeEnabled()       shouldBeDisabled()
shouldBeChecked()       shouldNotBeChecked()
shouldHaveText(String)  shouldContainText(String)
shouldHaveValue(String) shouldHaveSelected(String)
shouldHaveCount(int)
shouldHaveAttribute(String name, String value)
```

A failure reads like: `'Status message' should have text 'Saved' (after 15 s, actual: 'Saving…')`.

### No checks (for what the API doesn't cover)

```java
WebElement element()        // the element now: no checks, may go stale; leaves the browser in its frame
List<WebElement> findAll()  // every match of the deciding locator
```

### Removed

`type`, `clearAndType`, `typeSecret`, `setValue`, `selectByText`, `selectByValue`, `clickAndWait`, `pressKey`,
`isDisplayed()`, `isDisplayed(int)`, `isDisplayedNow`, `visibleNowBy`, `waitUntilInvisible`, `uploadFile`,
`getText`, `getValue`, `getAttribute`, `isSelected`, `by()`, the internal `retry`, and `components/Clicks`.

## 7. Waiting for the page and for requests

| When | What waits | How |
|---|---|---|
| A page is opened (`open()`, navigation steps) | `pageReady` | document complete, then requests and DOM quiet (`wait.ignore.urls`, `wait.angular`, `wait.dom.quiet.ms`), then the page file's `ready:` entries |
| Before an action | the element only | §4 and §5. **No request wait.** |
| After an action that starts a request | the page file's `waitFor: api POST /claims`, or `Waits.response("/claims", save::click)` in code | the request that started after the action has finished |
| Data that shows up later | assertions | `shouldHaveText`, `shouldHaveCount`, … |
| A grid loading rows | `DataGrid` | waits until its row count and text stop changing |

## 8. Healing

1. **Fallback locators** are part of every `resolve()` (§3). They cost no extra time.
2. **Fingerprint healing** starts when **no locator found anything** for `healing.after.ms` (default 2000) within the current call. It's never used when a locator found something hidden or several matches, and never for `${…}` locators.
3. **A healed match** is used for the current call only, written to the healing report (`fingerprint`, with its score), and logged as `SELF-HEAL`.
4. **With `healing.fail=true`**, a test that needed any healing (fallback or fingerprint) fails when it finishes. The message lists each element, the locator that failed and the one that worked, and points to `generate-page --heal`.

## 9. Frames, shadow DOM and threads

- **Frames:** each call enters the element's frame (`frame:`) before `resolve()` and returns to the page afterwards. `element()` and `findAll()` leave the browser in the frame, as today. The next call of any element goes back to the page first.
- **Shadow DOM:** `shadow=` locators are found by `LocatorParser`, as today. The covered check looks through open shadow roots.
- **Threads:** a `SmartElement` holds no driver and no found element. It asks `DriverManager` for the thread's driver on each call, so page objects can be shared between threads.

## 10. Errors

| Situation | Exception | Message |
|---|---|---|
| No locator finds anything by the deadline (healing found nothing) | `NoSuchElementException` | `'Save button' not found with [id=save, css=button.primary] (after 15 s; page file claims.yaml)` |
| Found but not actionable by the deadline | `ElementNotInteractableException` | `'Save button' can't be clicked: covered by <div class="modal-backdrop"> (after 15 s)` |
| Several matches | `AmbiguousElementException` (new) | `'Edit button': 3 elements match xpath=//button[.='Edit'] (claims.yaml); use nth: or a more exact locator` |
| A native-only call on a custom element | `UnsupportedOperationException` | `'Status dropdown' isn't a <select>: selectValue needs one; use select("Open")` |
| An assertion | `AssertionError` | `'Status message' should have text 'Saved' (after 15 s, actual: 'Saving…')` |
| A wait | `TimeoutException` | `'Spinner' should be hidden: still shown by css=.spinner (after 15 s)` |

Every failure also attaches a screenshot and the element's outline to the Allure step, as failures do today.

## 11. Settings

| Setting | Default | Used by |
|---|---|---|
| `timeout.action` | `15` | actions (§4) |
| `timeout.explicit` | `15` | waits and assertions |
| `wait.polling.ms` | `250` | the longest tick (ticks start at 50 ms) |
| `healing.after.ms` | `2000` | fingerprint healing (§8) |
| `healing.fail` | `true` when the `CI` environment variable is set, else `false` | §8 |
| `healing.threshold`, `healing.margin`, `healing.store*` | unchanged | fingerprint matching |
| `wait.ignore.urls`, `wait.angular`, `wait.dom.quiet.ms` | unchanged | `pageReady` only |
| `highlight.elements`, `screenshot.each.step` | unchanged | reporting |
| `wait.app.idle`, `wait.app.idle.timeout` | removed | |

## 12. Page file additions (long form)

```yaml
Edit button:
  locators:
    - xpath=//tr[td[.='${name}']]//button[.='Edit']
  nth: 0          # one of several matches, on purpose
Loading spinner:
  locators:
    - css=.spinner
  stable: false   # never stops moving: don't wait for it to
```

## 13. How it reaches the rest of the accelerator

- **Steps (`accelerator-bdd`):**
  - actions call the new methods;
  - `… should be visible` / `… should not be visible` call `shouldBeVisible()` / `shouldBeHidden()`;
  - text and value steps call `shouldHaveText` / `shouldHaveValue`.
- **Components:**
  - the `Dropdown` logic moves into `select()`, and `Dropdown` keeps only the extra cases (search inside, multi-select);
  - `Modal` uses `waitUntilVisible` and `waitUntilHidden`;
  - `DataGrid` waits on its rows;
  - `Autocomplete` and `DatePicker` lose their JavaScript clicks;
  - `Clicks` is deleted.
- **`BasePage`:** `open()` = `pageReady` + `ready:`; `whenLoaded()` = `waitUntilVisible` on the anchor.
- **Generated code (`CodeGenerator`):**
  - methods are `fill…`, `select…`, `click…`, `is…Visible()`;
  - `isLoaded()` uses `isVisible()`;
  - the generated tests check with `should…`.
- **`FormFiller`, `FormSignIn`:** the new actions; `FormSignIn`'s signed-in check uses `isVisible()` and `becomesVisible(t)`.
