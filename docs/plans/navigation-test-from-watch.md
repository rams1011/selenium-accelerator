# A TestNG navigation test from what --watch saw

Status: implemented on branch `nav-test-from-watch` (not committed). Differences from the plan:
- the click label is the element's full name ("Orders button"), as the page files name it;
- a click kept in sessionStorage is timed by the browser's clock, so a click long before a typed address isn't taken
  for the way there;
- common elements are clicked with `new CommonPage().click…()`, so the test doesn't depend on a `common()` accessor.

## Context

After a `--watch`, the project has a page file for every page you opened, but navigation tests are still written by
hand (tx-traveldesk-automation's `NavigationTest`). The pieces to generate them almost exist:

- `--watch` keeps the order of pages in `target/crawl-graph.json`, but only as `visit` links with no label
  (`Watcher.doStep`: `report.edge(lastUrl, url, null, "visit")`). `watch.js` doesn't listen to clicks.
- `--record` already turns a click into the element's name and locators (`recorder.js`, with the scanner's helpers),
  and sends it over the BiDi channel or keeps it in sessionStorage.
- `flows` already finds the shortest way from the start page to every page in the graph, and matches each click to an
  element of the page file. But it skips `visit` links, and it writes only a Cucumber feature.
- `--code` already writes `click<Link>()` methods. When a link's address belongs to a page file, the method opens
  that page and returns it (`CodeGenerator`, CLICK with `page.links()`).

This plan covers three changes:

1. `--watch` records which element you clicked to go to the next page.
2. `flows` matches a click to the page file by its locators, not only by its label.
3. `flows --test` writes a TestNG `NavigationTest` that uses the page objects.

## 1. `--watch` records the click that changed the page

**Browser side (`watch.js`).** Add a click listener in the capture phase, like `recorder.js`'s:
- It reuses the same element filter (`button, a, [role=link], [role=tab], [role=menuitem], …`) and the scanner's
  `describe()` helpers. `WatchPage` builds the script the way `Recorder.script()` does: `/*SCAN*/` is replaced
  with the scan.js helpers. Move that builder into one shared method used by both.
- It sends `{"click": {name, kind, locators, quality, url, time}}` over `__accSend`. Without BiDi, it keeps the
  last click in sessionStorage under `__acc_watch_click`, so the click survives a full page load. The generator
  reads it at the next step.
- Only clicks, never typing or values: nothing typed, and no password, ever leaves the page.
- Clicks on the Capture button aren't seen: its closed shadow root already stops their propagation.

**Java side.**
- `WatchPage` keeps the last click, from the channel message or the sessionStorage read. Capture messages stay as
  they are.
- In `Watcher.doStep`, when the page key changes, the step looks at the last click. If it happened on the previous
  page (same key as `lastUrl`) within `generator.watch.click.window` seconds (default 10), the step saves a
  `click` link with that label and those locators. Otherwise it saves a `visit` link, as today: a typed address,
  the back button, a bookmark, or a redirect after a form was submitted.
- The last click is cleared after every page change, so an old click can't label a later visit.
- While the sign-in form is shown (`signIn.capture()`), clicks give no link: the Sign in button is how you signed
  in, not a way between pages.

**Graph format.** `NavGraph.Link` gets an optional `locators` list (`null` for crawl links and old files). Existing
`crawl-graph.json` files read unchanged. `CrawlReport.Edge` carries the locators. Add a 4-argument `Link`
constructor, so current callers don't change.

## 2. `flows` matches clicks by locator

`Flows.element(page, link)` tries, in order:
1. any of the link's `locators` equal to a locator of an element in the page's file → that element;
2. the same against `common.yaml`. Menus and headers live there once the shared-layout workstream has moved them,
   so the element is marked as common;
3. today's label rules: name, then `link=` / `text=` locator, then "<label> link|button|tab|menu item";
4. else an inline locator: the first recorded locator, or `link=` / `text=` as today.

`visit` links are still not ways between pages. A page reached only by visits is listed in the output (see 3), not
dropped silently.

The Cucumber output of `flows` gains this for free: after a watch it writes scenarios too.

## 3. `flows --test`: a TestNG navigation class

New options for `flows`:
- `--test`;
- `--java-out` (default `src/test/java`);
- `--package` (page objects; default read from an existing `*Base.java`, else `pages`);
- `--test-package` (default `.pages` → `.tests`, as `--code`);
- `--class` (default `NavigationTest`).

Like the other generated tests, the class is written once and kept. `--force` writes it again.

Each page reached by clicks gets one test: the shortest way from the start page, as the feature does.

```java
/** Made by 'accelerator flows --test' on 2026-12-08 from target/crawl-graph.json (a --watch). Written once: edit freely. */
public class NavigationTest extends SignedInTest {

    @Test(description = "Reach Trips New from Trips")
    public void reachTripsNew() {
        TripsPage trips = new TripsPage().open();
        trips.clickNewRequestLink();
        new TripsNewPage().whenLoaded();
    }

    @Test(description = "Reach Approvals from Trips")
    public void reachApprovals() {
        TripsPage trips = new TripsPage().open();
        trips.common().clickInboxLink();             // in pages/common.yaml
        new ApprovalsPage().whenLoaded();
    }

    // Not reached by a click during the watch (typed address, back button or redirect): Executive
    // Not in a page file, so an inline locator: Admin Rules > "Run test" (add it with Capture, then use the page method)
}
```

The rules:
- **Base class:** `SignedInTest` when the project has a sign-in page, else `BaseTest`. The rule is the same as
  `--code --test`, and `CodeGenerator.SignIn.of` is reused (made package-visible).
- **Start page:**
  - the graph's first page, skipping the sign-in page if the watch started there;
  - `new X().open()` when its page file has a fixed `url:`;
  - otherwise `driver().get(baseUrl + path)` and then `whenLoaded()`.
- **Each step:**
  - `page.click<Element>()` on the current page object, or `page.common().click<Element>()` for a common element;
  - then `new <Next>Page().whenLoaded()`, which fails with the page's own "did not load" message.

  This works whether or not the click method returns the next page, so it doesn't depend on `page.links()`.
- **An element in no page file:**
  - `SmartElement.of("<label>", <recorded locators>).click()`;
  - with a comment saying to capture it and use the page method instead.
- **Methods and classes:**
  - method names come from the target page: `reach<Page>`;
  - the class names are the ones `--code` writes (`CodeGenerator.className`), so the test compiles against the
    generated page objects;
  - a page with no page-object class is left out, with a comment.

`Watcher.finish()` prints the next step:
`Next: generate-page flows --test (a TestNG navigation test from this watch)`.

## Not in this plan

- Replaying typing or form submits between pages (that's `--record`'s job, which writes a full feature).
- Choosing which pages matter: every page reached gets a test; delete the ones you don't want.
- A watch that opens pages in new tabs: a click that opens a tab is recorded as a visit (no way to replay it as one
  test step yet).
- Writing `auth.*` from the watch: workstream F of `generator-hand-edits-automation.md`.

## Tests

- `FlowsAndCoverageTest` (no browser):
  - a graph link with `locators` is matched to the page file's element by locator, and to `common.yaml`'s;
  - an old graph with no `locators` reads and works as before;
  - `flows --test` output:
    - extends `SignedInTest` with a sign-in page, else `BaseTest`;
    - one `reach…` test per page;
    - `common()` for common elements;
    - an inline `SmartElement` for an unknown element;
    - pages reached only by visits are listed;
    - the file is kept without `--force`;
  - the written class compiles against page objects that `--code` writes into a temporary folder (`javax.tools`
    compiler, as `CodeGeneratorTest` does if it compiles; otherwise a string check).
- `GeneratorCrawlTest` watch tests (Selenium plays the person, against LocalSite):
  - clicking a link to the next page gives a `click` link with the link's locators;
  - typing an address gives a `visit`;
  - a click followed by a later address change outside the window gives a `visit`;
  - the sign-in submit gives no link;
  - with and without BiDi (the sessionStorage path).
- The full suite, SpotBugs, and the reference capture (page files must not change).

## Docs

- User guide: "Generating tests" gets "A navigation test from a watch": `--watch`, then `flows --test`, and what is
  and isn't replayed.
- README commands: `flows --test` and its options.
- CHANGELOG: Added.

## Critical files

- `accelerator-discovery/src/main/resources/generator/watch.js`
- `accelerator-discovery/src/main/java/com/accelerator/generator/WatchPage.java`, `Watcher.java`
- `.../Recorder.java` (share the script builder), `NavGraph.java`, `CrawlReport.java`
- `.../Flows.java` (locator matching, `--test` writer), `CodeGenerator.java` (`SignIn` and `className` visible)
- `accelerator-tests/.../FlowsAndCoverageTest.java`, `accelerator-tests/.../GeneratorCrawlTest.java`
- `docs/user-guide.html`, `README.md`, `CHANGELOG.md`

## Verification

1. `mvn install` from the root: the suite passes, and SpotBugs reports 0.
2. In a TravelDesk-style project:
   - `--watch`: sign in, click through the menu, and type one address by hand;
   - then run `flows --test`.

   Expected:
   - `crawl-graph.json` has `click` links with labels;
   - `NavigationTest` compiles, extends `SignedInTest`, and its tests pass from IntelliJ and Maven;
   - the typed page is listed as "not reached by a click".
3. An existing hand-written `NavigationTest` is kept. Use `--class GeneratedNavigationTest` to get the generated one
   next to it.
