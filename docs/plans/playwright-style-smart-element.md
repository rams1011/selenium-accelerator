# A Playwright-style SmartElement

Status: implemented on 2026-12-12 with the proposed answers to the decisions at the end; see `docs/design/smart-element.md`.

No project uses the accelerator yet, so this plan doesn't keep backward compatibility. There's no legacy engine, no
switch back to the old behaviour, and no aliases. The old behaviour is replaced in one change. Callers inside the
accelerator are updated in the same change: steps, components, generated code, the generator and the tests.

## Context

`SmartElement` keeps tests green by being forgiving. That makes it slow, and sometimes it lets a broken page pass:

| Today | Where | Effect |
|---|---|---|
| Waits for **all** of the page's requests before every action | `ElementLocator.locate` → `Waits.appIdle()` → `PageReadiness.appIdle` | A ready button waits for an unrelated slow call (up to `wait.app.idle.timeout`, 10 s) |
| The main locator gets the full timeout, then each fallback 2 s, then the fingerprint | `ElementLocator.locate`, `byFallback`, `byFingerprint` | A missing element costs 15 s + 2 s × fallbacks before the error |
| `isDisplayed(t)` waits `t` per locator, one after another | `SmartElement.isDisplayed` | "Not shown" with 3 locators takes 6 s |
| A covered element is clicked with JavaScript | `SmartElement.click`, `components/Clicks` | Passes where a user couldn't click |
| The first match is used when a locator matches several elements | Selenium `findElement` | The wrong row is clicked on some runs |
| A healed locator is kept for the rest of the run | `ElementLocator.healedBy` | A main locator that was only slow once is never used again |
| "Gone" checks only one locator | `waitUntilInvisible` → `Waits.invisible(by())` | An out-of-date main locator reports "gone" at once |
| Stale elements are retried 3 times; other errors fail at once | `SmartElement.retry` | Flaky on re-rendering pages |
| No check that the element has stopped moving | none | Clicks land on a sliding or animating element |
| `selectByText` and friends only work on a native `<select>` | `SmartElement.select*` | A trap on custom dropdowns |

Playwright avoids all of these. Before each action it checks only **that element**:
- attached and visible;
- **stable** (not moving);
- **not covered** at the click point;
- enabled and editable.

It also never waits for "network idle". It looks the locator up again on every try, fails when a locator matches two elements, never forces a click, and has assertions that retry. This plan rebuilds `SmartElement` on those rules, on top of Selenium.

## Goals

- **Each action waits only for its own element to be actionable**, under one deadline. There is no global network wait before actions.
- **Exact:**
  - the first locator that finds anything decides which element is meant;
  - two matches is an error;
  - no JavaScript click unless the code says `force()`.
- **No stale elements:** the element is looked up again on every try.
- **Fast failures and fast negative checks:** one deadline for all locators.
- **Clear errors** that say what blocked the action: "covered by `div.modal-backdrop`", "still moving", "disabled", "2 elements match".
- **Healing stays**, but never hides a hidden or ambiguous element, and never sticks to a fallback.
- **One clear API, renamed where today's names mislead** (§7). Callers in the accelerator are updated in the same change.

## Non-goals

- Replacing Selenium with Playwright.
- Playwright's in-browser selector engine. Locators are still parsed by `LocatorParser` and found with WebDriver.
- Auto-waiting for navigation after a click. That stays explicit (`waitFor: url`, `clickAndWait`).

## 1. Finding the element: a snapshot, not a wait

New `ElementLocator.resolve()`. It takes one look, with no waiting:

1. Try the locators in order with `findElements`.
2. The **first locator that finds anything decides**:
   - **one match:** that's the element, even if it's hidden;
   - **several matches:** a strict error (§4), unless the element is declared `nth`.
3. Only when a locator finds **nothing** is the next one tried. A fallback never answers for a main locator whose element is hidden or still loading.

It returns a `Resolution`: the element and the locator that found it, or "none", or "ambiguous" with the match count.

Every action and check calls `resolve()` again on each try, so a re-rendered element is simply found again, as with Playwright's lazy locators. `healedBy` and the stale-retry loop (`retry`, `MAX_ATTEMPTS`) are removed.

`SmartElement.first()` and `nth(i)` return a new `SmartElement` that picks one of several matches on purpose, like Playwright's `.first()` and `.nth()`.

## 2. Actionability: one deadline, checked in the browser

New `Actionability` class with `actionability.js`. It runs one JavaScript call per try against the resolved element and returns `{ok, reason, detail}`:

| Check | How | Needed by |
|---|---|---|
| Attached | `el.isConnected` | all actions |
| Visible | has a size, not `visibility:hidden`, no `display:none` on it or its parents | click, fill, select, hover, check |
| **Stable** | `getBoundingClientRect()` the same in two `requestAnimationFrame`s (`executeAsyncScript`) | click, hover, double-click |
| In view | `scrollIntoView({block:'center'})` if needed, then measure again | click, hover |
| **Receives events** | `document.elementFromPoint(centre)` is the element or inside it (also across open shadow roots) | click, double-click, hover |
| Enabled | not `disabled`, `aria-disabled` not true, not inside a disabled `fieldset` | click, fill, select, check |
| Editable | enabled and not `readonly` | fill, clear |

The action loop runs under **one** deadline, `timeout.action` (default 15 s):

```
until deadline:
    resolution = resolve()                    // no waiting
    if none      -> try healing (§6), else wait a tick
    if ambiguous -> fail now (strict), naming the count and the locator
    check = Actionability.check(element, needs)
    if ok        -> do the action (native WebDriver); stale or intercepted: next tick, never JavaScript
    else         -> remember why, wait a tick (50 ms, growing to wait.polling.ms)
fail: "'Save button' can't be clicked: covered by <div class="modal-backdrop">"   // the last reason
```

- **No JavaScript fallback anywhere.** `ElementClickInterceptedException` means "not yet actionable". `components/Clicks` is deleted, and its callers (`Autocomplete`, `DataGrid`, `DatePicker`, `Modal`) use `SmartElement` actions.
- **`force()`** returns a forced view of the element: it skips the checks and acts with JavaScript, like Playwright's `force: true`. The report marks the step as forced. `setValue` (sets the value with JavaScript, for date and range inputs) becomes `force().fill(value)`.
- **`fill(text)`:** check editable, then focus, clear and send the keys. It replaces `type` and `clearAndType`.
- **`select(text)` works on both kinds of dropdown.** For a native `<select>` it uses Selenium's `Select`. For a custom dropdown it opens it and clicks the option by its text, which is the `Dropdown` component's logic moved in.

## 3. Waiting for the page: explicit only

- **Actions don't wait for the page's requests.** `Waits.appIdle()` is no longer called before actions, and the `wait.app.idle` / `wait.app.idle.timeout` settings are removed.
- **Kept:** `pageReady` after `open()` and navigation (document complete, then settling, using `wait.ignore.urls`, `wait.angular` and `wait.dom.quiet.ms`).
- **`DataGrid`** waits for its own rows: their count and text stop changing. That's a wait on the grid itself, not the global idle wait.
- **Waiting on a request is explicit, as in Playwright:**
  - the page file's `waitFor: api …` (`ActionWait`);
  - a new `Waits.response("/api/claims")` for page objects;
  - the existing steps.
- **What makes this safe without the global wait:**
  - re-finding the element on every try (§1);
  - the stable check (§2);
  - strict matching (§4);
  - retrying assertions (§5).

## 4. Strict matching

- **A locator that matches several elements fails the action at once**, naming the locator, the count and the page file. There's no setting.
- **`nth(i)` in code, or `nth:` in a page file's long form**, says "one of several, on purpose".
- **The scanner already writes only unique locators.** The `${placeholder}` locators the generator writes are checked too, and any that can match several rows get `nth: 0` written.

## 5. Checks and assertions

- **`isVisible()`** (replaces `isDisplayed()` / `isDisplayedNow()`): one `resolve()`, no waiting. Shown means the deciding locator's element is visible (§1).
- **`waitUntilVisible(t)` / `waitUntilHidden(t)`** (replace `waitUntilVisible()` / `waitUntilInvisible()`): one deadline for all locators, by the same rule. They return the moment the answer is known.
- **Retrying assertions on the element**, like Playwright's `expect(locator)`. They use `Verify.eventually` underneath and pass the moment they're true:
  - `shouldBeVisible()`, `shouldBeHidden()`;
  - `shouldHaveText(…)`, `shouldContainText(…)`;
  - `shouldHaveValue(…)`, `shouldBeEnabled()`, `shouldBeDisabled()`, `shouldHaveCount(n)`.
- **The steps `… should be visible` / `… should not be visible`** use `shouldBeVisible()` / `shouldBeHidden()`.
- **Generated page objects:**
  - `isLoaded()` becomes `waitUntilVisible(timeout)` on the anchor;
  - `isXDisplayed()` becomes `isXVisible()`;
  - the generated tests' checks become `should…` assertions.

## 6. Healing that doesn't hide problems

- **Fallback locators are part of `resolve()` (§1).** They're tried on every tick and cost no extra wait.
- **The fingerprint search starts only after `healing.after.ms` (default 2000) with no locator finding anything.** It's never used when a locator found something that is hidden or matches several elements.
- **Not sticky:** every action starts from the main locator. Each heal is written to the healing report and logged as `SELF-HEAL`.
- **`healing.fail`** (default `true` when the `CI` environment variable is set, else `false`): a test that needed healing fails at the end with its healing report. So a green CI run means the page files are right.

## 7. The API after the change

| Today | After | Why |
|---|---|---|
| `click()` | `click()` | checks: visible, stable, receives events, enabled |
| `clickAndWait(cond)` | `click().thenWait(cond)` (`waitFor:` covers page files) | one way to wait after an action |
| `type`, `clearAndType` | `fill(text)` | one way to type, always clears first |
| `typeSecret` | `fillSecret(text)` | same, masked |
| `setValue` | `force().fill(value)` | says what it is: a JavaScript set |
| `selectByText`, `selectContaining` | `select(text)`, `selectContaining(part)` | native and custom dropdowns |
| `selectByValue` | `selectValue(value)` | native only, says so in its error |
| `isDisplayed()`, `isDisplayed(t)`, `isDisplayedNow()` | `isVisible()` (now), `waitUntilVisible(t)` | no hidden per-locator waits |
| `waitUntilInvisible()` | `waitUntilHidden(t)` | uses every locator |
| — | `should…()` assertions (§5) | retrying, fast when already true |
| — | `first()`, `nth(i)`, `force()` | explicit, like Playwright |
| `element()`, `findAll()` | `element()`, `findAll()` | unchanged, documented as "no checks, may go stale" |
| `kind`, `inFrame`, `alongside`, `waitAfter`, `definedIn` | unchanged | |

## 8. Settings

| Setting | Default | Meaning |
|---|---|---|
| `timeout.action` | `15` | Deadline for one action, including actionability |
| `timeout.explicit` | `15` | Waits and assertions |
| `healing.after.ms` | `2000` | Time with no locator matching before the fingerprint search |
| `healing.fail` | `true` on CI, else `false` | Fail a test that needed healing |
| `wait.ignore.urls`, `wait.angular`, `wait.dom.quiet.ms` | unchanged | Used by `pageReady` only |
| `wait.app.idle`, `wait.app.idle.timeout` | **removed** | |

## 9. Tests (local site, new `site/actionability.html` and `ActionabilityTest`)

- **No global wait:** a request that takes 8 s is running, and a ready button is clicked within 1 s.
- **Stable:** a button sliding in with a CSS transition is clicked only after it stops. The click lands on it, checked by a click counter.
- **Covered:**
  - an overlay that goes away after 1 s: the click waits, then lands;
  - an overlay that never goes away: the error names `div.overlay`, and the counter stays at 0;
  - `force().click()` clicks through it.
- **Re-rendered:** the button is replaced in the DOM every 300 ms, and `click` and `fill` still work.
- **Disabled, then enabled after 1 s:** waits. Read-only field: `fill` fails with "read-only".
- **Strict:** two matches fail with the count; `nth(1)` clicks the second.
- **Exact:**
  - a hidden real element plus a visible look-alike matched by a position fallback: `isVisible()` is false, and `click` waits for the real one;
  - an out-of-date main locator plus a good fallback: `waitUntilHidden` waits until the element really goes.
- **Speed:**
  - `waitUntilVisible(2)` for a missing element with 3 locators returns in about 2 s;
  - a missing element fails in `timeout.action`.
- **Healing:**
  - the fingerprint search starts after `healing.after.ms`;
  - the next action uses the main locator again;
  - `healing.fail=true` fails the test with the report.
- **Assertions:** `shouldBeHidden()` returns at once for a hidden element; `shouldHaveText` waits for text that arrives late.
- **Dropdowns:** `select("Admin")` on a native `<select>` and on an OrangeHRM-style custom dropdown.
- **The whole framework suite is updated to the new API and passes.** Tests that relied on the global wait get an explicit `waitFor:` or an assertion.
- **The demo projects** (OrangeHRM, TravelDesk, uknowva) get the same updates, and each runs 10 times to compare run time and failures with today.

## 10. Order of work (one change, in this order)

1. **`resolve()`, strict matching, `first`/`nth`, and `nth:` in the page file reader.**
2. **`Actionability` + `actionability.js`, and the action loop:** `click`, `fill`, `select`, `hover`, `check`, `force()`.
3. **Checks and assertions:** `isVisible`, `waitUntilVisible`/`Hidden`, `should…`.
4. **Healing changes** and `healing.fail`.
5. **Remove** the global idle wait before actions, `Clicks`, `retry`, `healedBy`, and the old method names. Then update:
   - the components and steps;
   - `CodeGenerator` (the generated page objects and tests);
   - `FormFiller`, `FormSignIn` and `BasePage`.
6. **Tests (§9), docs** (user guide, CHANGELOG under a new major version), **then the demo projects.**

## 11. Limitations

- **An element that never stops moving** (a spinner, a marquee, a carousel) never passes the stable check. Use `force()`, or `stable: false` in the element's long form.
- **The covered check uses the centre of the element.** An element whose centre is covered but whose edge is free still waits.
- **Cross-origin iframes, closed shadow roots and native browser dialogs** are handled as they are today.
- **Pages that re-render right after loading, with no request in flight to wait for**, can still change between the check and the click. Re-finding the element (§1) covers most of these. The rest need an explicit `waitFor:`.
- **Selenium needs a round trip per try**, where Playwright runs its checks in the page. That's about 10–30 ms locally and 50–150 ms on a remote grid; the tick interval grows so a long wait doesn't flood a grid.

## Critical files

- `accelerator-core/src/main/java/com/accelerator/core/SmartElement.java`: rebuilt (§2, §5, §7)
- `accelerator-core/src/main/java/com/accelerator/core/ElementLocator.java`: `resolve()`, strict, healing timing
- `accelerator-core/src/main/java/com/accelerator/core/Actionability.java` and `src/main/resources/actionability.js` (new)
- `accelerator-core/src/main/java/com/accelerator/core/Waits.java`, `driver/PageReadiness.java`: no idle wait before actions, `Waits.response`
- `accelerator-core/src/main/java/com/accelerator/components/*`: `Clicks` removed; `Dropdown` logic moved into `select`; `DataGrid` waits on its rows
- `accelerator-core/.../core/FormFiller.java`, `auth/FormSignIn.java`, `base/BasePage.java`
- `accelerator-model` (page file reader): `nth:` and `stable:` in the long form
- `accelerator-bdd/.../steps/*`: the new API
- `accelerator-discovery/.../generator/CodeGenerator.java`: the generated page objects and tests
- `accelerator-tests`: `site/actionability.html`, `ActionabilityTest`, the suite updated
- `docs/user-guide.html`, `CHANGELOG.md`

## Decisions for you

1. **The renamed API (§7):** should `type`, `isDisplayed` and the rest be renamed as proposed, or keep the current names with the new behaviour?
2. **`healing.fail`:** default on only when the `CI` environment variable is set (proposed), always on, or always off?
3. **`timeout.action`:** 15 s (the same as today's explicit timeout), or shorter, like Playwright's assertion timeout of 5 s?
