# StandardElement: design

Status: implemented. Decisions taken: the interface is `PageElement`; `element.strict` is `true` for both engines;
StandardElement, the timing log and `actionability.stable` were built together. Not done: the report's environment
section doesn't show the engine (the accelerator writes no environment section); the per-step `[standard]` marker
covers that.

A second kind of page element, next to `SmartElement`. It acts the way plain Selenium does: it acts first and tries
again if WebDriver refuses. Like `SmartElement` it never clicks with JavaScript. The point is a cheaper engine you can
switch to, for the whole project, a page or one element, if `SmartElement`'s checks turn out to cost too much (long
suites, or a remote Grid where every browser call is slow). No code changes when you switch: both implement one
interface.

## 1. Where SmartElement spends its time

One click by each engine, in browser round trips (local: about 3–10 ms each; remote Grid: 50–150 ms each):

| Step | SmartElement | StandardElement |
|---|---|---|
| Find | `findElements` for each locator until one finds something (1 when the primary works) | `findElements` the same way (1) |
| Check | 1 `executeAsyncScript`: visible, in view, covered, enabled, plus **two animation frames** for "stable" (about 33 ms) | 1 `isEnabled` for clicks and typing; nothing else |
| Act | native click (1) | native click (1); WebDriver itself scrolls it into view and refuses if it's covered or hidden |
| Total, local | about 3 calls + 33 ms | about 3 calls |
| Total, Grid | about 3 calls + 33 ms | about 3 calls |

So the measurable saving is the stable check (two frames, about 33 ms per action) and the cost of the bigger script.
The number of round trips is about the same. Before switching engines, try the cheaper options in §8. They keep
`SmartElement`'s guarantees.

## 2. One interface, two engines

```
               PageElement (interface)
               ├── SmartElement      checks first, then acts            (default)
               └── StandardElement   acts first, retries what WebDriver refuses
ObjectRepository.element(...) ──▶ ElementEngine.create(name, locators, options) ──▶ one of the two
```

- **`PageElement`** (new, in `com.accelerator.core`) holds today's public `SmartElement` API: actions, reads,
  `isVisible`/waits, the `should…` assertions, `nth`/`first`/`force`/`unstable`, `element()`/`findAll()`.
  `SmartElement` implements it unchanged.
- **Everything that takes an element uses `PageElement`:**
  - steps (`ScenarioContext`, `StepSupport`), `ObjectRepository`, `BasePage.element(...)`;
  - components (`DataGrid`, `DatePicker`, `Modal`, `WebTable` ...), `FormFiller`, `FormRules`, `FormSignIn`;
  - generated page objects: fields are typed `PageElement`.
- **Shared by both engines** (moved out of `SmartElement` into package-private helpers): the locator list and
  `ElementLocator.resolve()`, frames (`inContext`, `element()` leaving the frame), the Allure step and `waitFor:`
  (`ActionWait`), `Replay`, masking, highlighting, the error-message format. So the engines differ only in the wait
  before acting.

## 3. How StandardElement acts

```
run(what, action, timeout):
    deadline = Deadline(timeout)
    loop:
        el = find()                                   // first locator that finds anything; first match (§4)
        if el found:
            if action needs enabled and !el.isEnabled(): last = "disabled"
            else:
                try:   return action(el)              // native WebDriver: scrolls, checks hidden and covered itself
                catch ElementClickIntercepted:         last = "covered by <…>" (from WebDriver's message)
                catch ElementNotInteractable:          last = "not interactable (hidden or zero size)"
                catch StaleElementReference:           last = "replaced while acting"
                catch InvalidElementState:             last = "read-only or disabled"
        else: last = "not found with [...]"
        if deadline passed: fail with last          // same messages and exception types as SmartElement
        pause (50 ms, growing to wait.polling.ms)
```

| Action | Before acting | WebDriver checks itself |
|---|---|---|
| `click`, `doubleClick` | `isEnabled` | scrolled into view, displayed, not covered at the click point |
| `hover` | nothing | scrolled into view |
| `fill`, `clear` | `isEnabled` | interactable; read-only throws `InvalidElementState` |
| `select` (native) | `isEnabled` | – |
| `select` (custom) | as `click`, for the box, then for the option | |
| `check`, `uncheck` | as `click`, then reads the state again to confirm | |
| `upload`, `scrollIntoView`, reads | nothing | – |

**What it doesn't check**, and what that means:

| Not checked | Effect |
|---|---|
| Stable (still moving) | A click during an animation can land where the element was. WebDriver then usually reports it as covered and the click is retried, but a click on a sliding menu can miss. Wait for the animation to end (`waitFor: visible …`) or use `SmartElement` for that element. |
| Covered, before acting | WebDriver checks this at the moment of the click and throws; the click is retried. Same outcome, one failed click per try instead of a script. |
| `aria-disabled`, `fieldset[disabled]` | `isEnabled` sees only the `disabled` attribute. A button disabled only by `aria-disabled` gets clicked and nothing happens: assert the result (`shouldHaveText`) after the click. |
| Editable before typing | WebDriver throws on read-only fields; `contenteditable` and custom inputs are typed into as is. |

**Unchanged from SmartElement:**
- the element is found again on every try (no stale elements);
- one deadline per call (`timeout.action` / `timeout.explicit`);
- no global request wait: use `waitFor:` or `Waits.response`;
- no JavaScript click unless `force()`;
- the same error messages;
- the same assertions, which retry with the same cheap reads.

## 4. Finding: first match, or strict

The look is `ElementLocator.resolve()` with one difference, set by `element.strict` (default **`true`** for both
engines):

- `true`: two matches fail with `AmbiguousElementException`, as in `SmartElement`. It costs nothing extra:
  `findElements` returns every match anyway.
- `false`: the first match is used, as `driver.findElement` does. Use this only for an existing project that relies
  on it.

Fallback locators work as in `SmartElement`: the first locator that finds anything decides.

## 5. Healing

| | SmartElement | StandardElement |
|---|---|---|
| Fallback locators | yes | yes |
| Fingerprint recorded | once per element per run (one script) | **off** by default (`healing.fingerprint.standard=false`): no script at all |
| Fingerprint healing | after `healing.after.ms` | only if recorded |
| `healing.fail` on CI | yes | yes |

## 6. Choosing the engine

From the widest setting to the narrowest; the narrowest wins:

| Where | How |
|---|---|
| Whole run | `element.engine=smart` (default) or `standard` in `accelerator.properties`, or `-Delement.engine=standard` |
| A page file | `engine: standard` at the top of `pages/claims.yaml` |
| One element | `engine: standard` in its long form |
| In code | `StandardElement.of("Save button", By.id("save"))`, or `element.standard()` / `element.smart()` to switch one element |

```yaml
engine: standard          # every element of this page
elements:
  Save button:
    locators: [id=save]
  Status dropdown:
    locators: [css=.status]
    engine: smart         # this one keeps the full checks (a sliding menu)
```

The report's environment section shows the run's engine. Each Allure step of an element that uses the non-default
engine is marked `[standard]`, so a failure can be traced to the engine.

## 7. API

`PageElement` is today's `SmartElement` API, unchanged. The table shows only how the two engines differ.

| Method | SmartElement | StandardElement |
|---|---|---|
| `click()`, `doubleClick()`, `hover()` | waits for actionable, then acts | acts, retries on refusal |
| `fill`, `clear`, `select`, `check` | as above | as above |
| `isVisible()` | the accelerator's visibility rule (a box with size, not `visibility:hidden`) | Selenium's `isDisplayed()` (also hidden when `opacity: 0`) |
| `unstable()` | skips the stable check | no effect (never checked) |
| `force()` | JavaScript, no checks | the same |
| `standard()` / `smart()` | a copy on the other engine | the same |

## 8. Before switching: the cheaper settings

Measure first. `element.timing=true` logs, for each action, how long the find, the check and the action took, and a
summary at the end of the run: `actions: 1,240; find 4.1 s, checks 41.8 s, act 6.0 s`. If the checks are what costs:

1. **`actionability.stable=false`** for the whole run: no animation frames, about 33 ms less per action. Elements that
   do animate (menus, drawers) get `stable: true` in their page file.
2. **Grid latency:** run the tests on a machine close to the Grid nodes. Each engine needs about 3 browser calls per
   action, so latency costs both the same and switching engines won't help with it.
3. **Then the engine:** `engine: standard` for the pages that are slow, or `element.engine=standard` for the run.

## 9. Settings

| Setting | Default | |
|---|---|---|
| `element.engine` | `smart` | `smart` or `standard` |
| `element.strict` | `true` | two matches are an error |
| `element.timing` | `false` | per-action timing and a run summary |
| `actionability.stable` | `true` | SmartElement: wait for still elements |
| `healing.fingerprint.standard` | `false` | record fingerprints for StandardElement too |

## 10. Work done

1. Add the `PageElement` interface. Move the shared parts out of `SmartElement` (finding, frames, steps, messages, the
   assertion loop) into a package-private base class, `AbstractElement`.
2. Add `StandardElement` (§3), `ElementEngine` (§6), and `engine:` at page and element level (model, reader, schema).
3. Switch the callers from `SmartElement` to `PageElement`: about 26 main files, the generator's output and the tests.
4. Add `element.timing`, `actionability.stable` and the settings in §9.
5. Tests:
   - `StandardElementTest` on `actionability.html`: waits for enabled, retries when covered, reports "covered by …",
     two matches, re-rendered elements, the assertions;
   - an engine-switch test (run, page, element);
   - a timing test that compares the two engines on 50 clicks.
6. Update the docs: the user guide, CHANGELOG and `smart-element.md`.
