package com.accelerator.discovery.extension;

import com.accelerator.config.ConfigManager;
import com.accelerator.discovery.options.Options;
import com.accelerator.discovery.pagefile.PageFiles;
import com.accelerator.discovery.scan.ScanRequest;
import com.accelerator.discovery.scan.Scanner;
import com.accelerator.discovery.support.Urls;
import com.accelerator.driver.DriverManager;
import com.accelerator.element.Waits;
import com.accelerator.model.PageFileReader;
import org.openqa.selenium.By;
import org.openqa.selenium.JavascriptExecutor;
import org.openqa.selenium.Keys;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.WebElement;
import org.openqa.selenium.interactions.Actions;
import org.openqa.selenium.support.ui.Select;
import org.testng.Assert;
import org.testng.annotations.AfterClass;
import org.testng.annotations.BeforeClass;
import org.testng.annotations.DataProvider;
import org.testng.annotations.Test;

import javax.tools.ToolProvider;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The browser extension's scripts in a page: the same page file as the command line's scan, page objects that compile
 * and work, and the panel with stand-ins for the browser's extension functions.
 */
@Test(singleThreaded = true)
public class ExtensionBrowserTest {

    private Path dir;
    private WebDriver d;

    @BeforeClass
    public void start() throws Exception {
        dir = Files.createTempDirectory("extension");
        ExtensionWriter.write(dir, "1.0.0");
        DriverManager.start();
        d = DriverManager.getDriver();
    }

    @AfterClass(alwaysRun = true)
    public void stop() {
        DriverManager.quit();
    }

    @DataProvider
    public Object[][] pages() {
        return new Object[][]{{"/home.html"}, {"/forms.html"}, {"/pick.html"}, {"/widgets.html"}, {"/shadow.html"}, {"/signin.html"},
                {"/rows/employees.html"}, {"/rows/list.html"}, {"/rows/table.html"}, {"/rows/wrapped-cards.html"},
                {"/rows/unaligned.html"}, {"/rows/requests.html"}, {"/rows/approvals.html"}, {"/rows/clickable-cards.html"},
                {"/rows/people-cells.html"},
                {"/jsp/login.html"}, {"/jsp/claim.html"}};
    }

    @Test(dataProvider = "pages")
    public void thePageFileIsTheOneTheCommandLineWrites(String url) throws Exception {
        open(url);
        Scanner.ScannedPage page = Scanner.scan(d, ScanRequest.of(new Options()));
        String expected = PageFiles.render(Urls.pattern(d.getCurrentUrl()), d.getCurrentUrl(), page.elements(), null, page.frames());
        String yaml = export("accYaml(page, ACC_SETTINGS, 'NOW')", captured("Page"));
        Assert.assertEquals(yaml.replaceFirst("on NOW from", "on DATE from"),
                expected.replaceFirst("on [0-9-]+ [0-9:]+ from", "on DATE from"));
        PageFileReader.read("Page", yaml, url);   // and the page file reader takes it
    }

    @Test
    public void thePageObjectCompilesAndWorks() throws Exception {
        for (String url : List.of("/shadow.html", "/rows/employees.html", "/jsp/claim.html", "/widgets.html")) {
            open(url);
            compile(export("accJava(page, ACC_SETTINGS).text", captured("Orders")), "OrdersPage");
        }
        open("/forms.html");
        String java = export("accJava(page, ACC_SETTINGS).text", captured("Check out"));
        Class<?> type = compile(java, "CheckOutPage");
        Object page = type.getConstructor(WebDriver.class).newInstance(d);
        type.getMethod("enterEmail", String.class).invoke(page, "ada@example.org");
        type.getMethod("selectCountryDropdown", String.class).invoke(page, "India");
        type.getMethod("enterCardNumber", String.class).invoke(page, "4111");   // in the frame, and back
        Assert.assertEquals(d.findElement(By.id("email")).getDomProperty("value"), "ada@example.org");
        Assert.assertEquals(new Select(d.findElement(By.id("country"))).getFirstSelectedOption().getText(), "India");
        d.switchTo().frame("payment");
        Assert.assertEquals(d.findElement(By.id("card")).getDomProperty("value"), "4111");
    }

    /** Page scripts only: the panel's answers are given by the test. */
    @Test
    public void eachPickIsHandedOverAtOnceAndCanBeTakenBack() throws Exception {
        open("/jsp/login.html");
        js("window.chrome = window.chrome || {}; window.sent = []; window.names = ['Agent', 'Password', ''];"
                + "window.chrome.runtime = { sendMessage: async m => { sent.push(m);"
                + "  return m.type === 'acc-picked' ? { name: names.shift(), why: 'Already in the list' } : undefined; } };"
                + script("resolve.js", "page.js") + "__accPage.pick(true);");
        d.findElement(By.name("userName")).click();
        Assert.assertEquals(js("return sent[1].result.elements.map(e => e.name + ' ' + e.locators[0])"),
                List.of("User Name name=userName"), "sent on the click");
        new Actions(d).doubleClick(d.findElement(By.name("password"))).perform();   // one pick, not one taken back
        Assert.assertEquals(js(PICKED), List.of("Agent", "Password"), "named as the panel answered");
        d.findElement(By.cssSelector("input[type=submit]")).click();
        Assert.assertEquals(js(PICKED), List.of("Agent", "Password"), "what the panel has already gets no outline");

        js("__accPage.pickChanged(sent[1].pick, 'Agent id')");
        Assert.assertEquals(js(PICKED), List.of("Agent id", "Password"));
        d.findElement(By.name("password")).click();
        Assert.assertEquals(js("const m = sent[sent.length - 1]; return m.type + (m.pick === sent[2].pick)"), "acc-unpickedtrue");
        new Actions(d).sendKeys(Keys.ENTER).perform();
        Assert.assertEquals(js("return __accPage.picker().on()"), true, "Enter does nothing");
        new Actions(d).sendKeys(Keys.ESCAPE).perform();
        Assert.assertEquals(js("return JSON.stringify(sent[sent.length - 1])"), "{\"type\":\"acc-picking\",\"on\":false}");

        js("__accPage.pick(true); chrome.runtime.sendMessage = async () => { throw new Error('no panel'); }");
        d.findElement(By.name("userName")).click();
        Assert.assertEquals(js("return __accPage.picker().on()"), false, "without a panel the page is given back");
        Assert.assertEquals(js("return document.querySelectorAll('[data-acc-pick], [data-acc-pick-name]').length"), 0L);
        Assert.assertTrue(d.getCurrentUrl().endsWith("/jsp/login.html"));
    }

    /** Pick in 3 s: a menu that the page closes when the pointer leaves it stays open while picking. */
    @Test
    public void aMenuStaysOpenWhilePickingAndTypedLocatorsAreCounted() throws Exception {
        open("/jsp/login.html");
        js("const m = document.createElement('div'); m.id = 'm'; m.innerHTML = '<button>More</button><a href=\"#x\" hidden>Item</a>';"
                + "document.body.prepend(m); const item = m.querySelector('a');"
                + "m.addEventListener('mouseenter', () => { item.hidden = false; }); m.addEventListener('mouseleave', () => { item.hidden = true; });"
                + "window.chrome = window.chrome || {}; window.chrome.runtime = { sendMessage: async () => ({ name: 'Item link' }) };"
                + script("resolve.js", "page.js"));
        Actions mouse = new Actions(d);
        WebElement item = d.findElement(By.cssSelector("#m a"));
        mouse.moveToElement(d.findElement(By.cssSelector("#m button"))).perform();
        Assert.assertTrue(item.isDisplayed());
        js("__accPage.pick(true)");
        mouse.moveToElement(d.findElement(By.name("password"))).perform();
        Assert.assertTrue(item.isDisplayed(), "still open with the pointer elsewhere");
        item.click();
        Assert.assertEquals(js(PICKED), List.of("Item link"));
        js("__accPage.pick(false)");
        mouse.moveToElement(d.findElement(By.cssSelector("#m button"))).moveToElement(d.findElement(By.name("password"))).perform();
        Assert.assertFalse(item.isDisplayed(), "the page hears the pointer again");

        Assert.assertEquals(js("return ['[name=password]', '//input[@name=\"password\"]', 'name=password', './/form', '#none', '//a[', 'a:b('].map(l => {"
                + " const r = __accPage.test(l); return r.error ? 'error' : String(r.found); }).join()"), "1,1,1,1,0,error,error");
        Assert.assertEquals(js("__accPage.test('input'); const n = document.querySelectorAll('input:not([type=hidden])').length;"
                + " return document.querySelectorAll('acc-pointer').length === n && n > 1"), true, "every match is outlined");
        Assert.assertEquals(js("return __accPage.count(['name=password', 'css=#none'], {})"), List.of(1L, 0L));
    }

    @Test
    public void aCardOfABoardIsPickedByItsWholeTitle() throws Exception {
        open("/rows/clickable-cards.html");
        js("window.chrome = window.chrome || {}; window.sent = []; window.chrome.runtime = { sendMessage: async m => { sent.push(m);"
                + " return m.type === 'acc-picked' ? { name: 'Ticket button' } : undefined; } };"
                + script("resolve.js", "page.js") + "__accPage.pick(true);");
        List<WebElement> cards = d.findElements(By.cssSelector(".ticket b"));
        for (int i : new int[]{0, 1, 4, 6, 8}) {   // two of one order, one in each other column, one of them alone there
            cards.get(i).click();
        }
        Assert.assertEquals(js("return sent.filter(m => m.type === 'acc-picked').map(m => m.result.elements.map(e =>"
                        + " e.name + ' ' + e.params.ticket + ' ' + __accPage.count(e.locators, e.params)).join() || m.result.notes.join())"),
                List.of("Ticket button OR-1071 · Hotel 1", "Ticket button OR-1071 · Travel advance 1", "Ticket button OR-1071 · Flight 1",
                        "Ticket button OR-1062 · Hotel 1", "Ticket button OR-1053 · Hotel 1"));
        Assert.assertEquals(js("return new Set(sent.filter(m => m.type === 'acc-picked').map(m => m.result.elements[0].locators[0])).size"), 1L);
    }

    @Test
    public void aControlOfARowIsPickedForEveryRowAndAnIconIsAnIcon() throws Exception {
        open("/rows/requests.html");
        js("window.chrome = window.chrome || {}; window.sent = []; window.chrome.runtime = { sendMessage: async m => { sent.push(m);"
                + " return m.type === 'acc-picked' ? { name: m.result.elements[0].name } : undefined; } };"
                + script("resolve.js", "page.js") + "__accPage.pick(true);");
        List<WebElement> links = d.findElements(By.linkText("View request"));
        links.get(1).click();
        links.get(4).click();
        d.findElement(By.cssSelector("i.fa-filter")).click();
        Assert.assertEquals(js("return sent.filter(m => m.type === 'acc-picked').map(m => { const e = m.result.elements[0];"
                        + " return e.name + ' ' + e.kind + ' ' + JSON.stringify(e.params) + ' ' + e.quality; })"),
                List.of("View request row link link {\"id\":\"1701\"} good", "View request row link link {\"id\":\"1369\"} good",
                        "Filter icon image {} ok"));
        Assert.assertEquals(js("return sent[1].result.elements[0].locators[0] === sent[2].result.elements[0].locators[0]"), true);
    }

    /** The table is picked; with it goes a plain XPath for the cell, by a text of its row and its column's header. */
    @Test
    public void aCellOfATableComesWithALocatorAnyToolCanUse() throws Exception {
        open("/rows/people-cells.html");
        js("window.chrome = window.chrome || {}; window.sent = []; window.names = []; window.chrome.runtime = { sendMessage: async m => {"
                + " sent.push(m); if (m.type !== 'acc-picked') return undefined; const e = m.result.elements[0];"
                + " return names.includes(e.name) ? { name: '', why: 'there' } : { name: (names.push(e.name), e.name) }; } };"
                + script("resolve.js", "page.js") + "__accPage.pick(true);");
        String id = "#people tbody tr:nth-child(%d) td:nth-child(%d)";
        Assert.assertEquals(cell(id.formatted(1, 4)), "People table|Employee ID cell|name=Asha Verma", "not by the row's number or its role");
        String locator = (String) js("return sent[sent.length - 1].result.cell.element.locators[0]");
        Assert.assertEquals(locator, "//table[@id='people'][.//th[normalize-space()='Employee ID']]//tr[.//*[normalize-space()='${name}']]"
                + "/*[count(ancestor::table[1]//th[normalize-space()='Employee ID']/preceding-sibling::*)+1]");
        Assert.assertEquals(d.findElement(By.xpath(locator.replace("${name}", "Cara Diaz"))).getText(), "EM-1013", "and any other row");
        js("document.querySelectorAll('#people tr').forEach(r => r.prepend(r.cells[3]))");
        Assert.assertEquals(d.findElement(By.xpath(locator.replace("${name}", "Cara Diaz"))).getText(), "EM-1013", "the columns in another order");
        js("document.querySelectorAll('#people tr').forEach(r => r.cells[3].after(r.cells[0]))");
        js("document.querySelectorAll('#people th')[3].textContent = 'Number'");
        Assert.assertEquals(d.findElements(By.xpath(locator.replace("${name}", "Cara Diaz"))).size(), 0, "not another column when the header is gone");
        js("document.querySelectorAll('#people th')[3].textContent = 'Employee ID'");

        Assert.assertEquals(cell(id.formatted(2, 2)), "People table|Role cell|name=Ben Cole", "another cell of the picked table");
        Assert.assertEquals(cell(id.formatted(2, 5)), "People table|Note cell|name=Ben Cole", "a text of two lines");
        Assert.assertEquals(cell(id.formatted(3, 5)), "People table|Note cell|name=Cara Diaz", "an empty cell");
        Assert.assertEquals(cell(id.formatted(1, 6)), "People table|no locator", "a column without a name");
        Assert.assertEquals(js(PICKED), List.of("People table"), "still picked");
        d.findElement(By.cssSelector(id.formatted(1, 6))).click();
        Assert.assertEquals(js("return sent[sent.length - 1].type"), "acc-unpicked", "the same cell again takes the table back");
        Assert.assertEquals(js(PICKED), List.of());

        Assert.assertEquals(cell("caption + thead + tbody tr td:nth-child(3)"), "Staff table|Staff no cell|person=Mary O'Neil",
                "by the person, whose cell has more lines, not by a role that others may get");
        Assert.assertEquals(cell("#plain tr:nth-child(2) td"), "Plain table|no locator", "no headers");
        Assert.assertEquals(cell("#regions tbody td"), "Regions table|Sales cell|region=North", "rows that start with a header");
        Assert.assertEquals(cell("#regions thead th"), "", "a header isn't a cell to find");
        Assert.assertEquals(cell("#orders [role=row]:nth-child(3) [aria-colindex='2']"), "Orders table|Status cell|order=OR-2", "a grid");
        Assert.assertEquals(cell(id.formatted(1, 3) + " a"), "", "a link in a cell is picked itself");
    }

    /** Clicks it and says which table and cell went to the panel; "" when what was sent has no cell. */
    private Object cell(String css) throws Exception {
        long before = (long) js("return sent.length");
        WebElement clicked = d.findElement(By.cssSelector(css));
        clicked.click();
        Object said = js("const m = sent.slice(" + before + ").find(x => x.type === 'acc-picked'); if (!m) return 'nothing sent';"
                + "const c = m.result.cell; if (!c) return ''; const e = c.element;"
                + "return m.result.elements[0].name + '|' + (e ? e.name + '|' + Object.entries(e.params).map(p => p.join('=')).join() : 'no locator');");
        if (String.valueOf(said).contains("=")) {
            String xpath = (String) js(script("resolve.js") + "const e = sent.filter(x => x.type === 'acc-picked').pop().result.cell.element; return accFill(e.locators[0], e.params);");
            Assert.assertEquals(d.findElements(By.xpath(xpath)), List.of(clicked), xpath);
        }
        return said;
    }

    private static final String PICKED = "return __accPage.picker().picked().map(p => p.label)";

    private Object js(String script) {
        return ((JavascriptExecutor) d).executeScript(script);
    }

    /** The worker and the panel with stand-ins: what a click on the icon does, by what the panel shows. */
    @Test
    public void theIconOpensAndClosesThePanel() throws Exception {
        String standIn = """
                <script>const none = { addListener() {} }, on = {}, said = [], opens = [];
                const event = name => ({ addListener(f) { (on[name] = on[name] || []).push(f); } });
                let readable = true, closed = 0;
                window.close = () => { closed++; };
                window.chrome = { action: { onClicked: event('icon') },
                  runtime: { onMessage: event('message'), sendMessage: async m => { on.message.forEach(f => f(m, {})); } },
                  sidePanel: { open: async o => { opens.push(JSON.stringify(o)); }, onOpened: event('opened'), onClosed: event('closed') },
                  tabs: { query: async () => [{ id: 7, windowId: 3 }], onActivated: event('tab'), onUpdated: none }, permissions: {},
                  storage: { local: { get: async () => ({}), set: async () => {}, remove: async () => {} } },
                  scripting: { executeScript: async o => { if (!readable) throw new Error('Cannot access contents of the page');
                    said.push(...(o.args || []).slice(0, 1)); return [{ result: o.args && o.args[0] === 'pick' ? o.args[1][0] : { url: 'http://localhost/a', title: 'A', picking: false } }]; } } };
                const pause = () => new Promise(r => setTimeout(r, 20));
                const click = async windowId => { await pause(); on.icon[0]({ id: 7, windowId }); await work; const n = closed; closed = 0; return n; };
                </script><script src="worker.js"></script>""";
        Path panel = dir.resolve("panel-icon.html");
        Files.writeString(panel, Files.readString(dir.resolve("panel.html")).replace("<script src=\"settings.js\">", standIn + "<script src=\"settings.js\">"));
        d.get(panel.toUri().toString());
        Object got = ((JavascriptExecutor) d).executeAsyncScript("""
                const done = arguments[0], r = [];
                (async () => {
                  await work;
                  r.push('open: ' + await click(3), 'in another window: ' + await click(4));
                  on.closed.forEach(f => f({ windowId: 3 }));
                  r.push('behind another panel: ' + await click(3), 'in front again: ' + await click(3));
                  on.closed.forEach(f => f({ windowId: 3 })); await pause();
                  on.icon[0]({ id: 7, windowId: 3 }); on.opened.forEach(f => f({ windowId: 3 })); await work;
                  r.push('opened by this click: ' + closed);
                  readable = false; on.tab.forEach(f => f()); await work; readable = true;
                  r.push('gives access: ' + await click(3), 'has access: ' + await click(3));
                  readable = false; on.tab.forEach(f => f()); await work;
                  r.push('never readable: ' + await click(3)); readable = true; on.tab.forEach(f => f()); await work;
                  document.getElementById('pick').click(); await pause(); await work; said.length = 0;
                  r.push('picking: ' + await click(3) + ' ' + said.join());
                  r.push([...new Set(opens)].join());
                  done(r);
                })().catch(e => done([String(e)]));""");
        Assert.assertEquals(got, List.of("open: 1", "in another window: 0", "behind another panel: 0", "in front again: 1",
                "opened by this click: 0", "gives access: 0", "has access: 1", "never readable: 1", "picking: 1 pick",
                "{\"tabId\":7}"));
    }

    @Test
    public void thePanelKeepsRenamesReordersAndExportsTheList() throws Exception {
        open("/jsp/login.html");
        String found = (String) ((JavascriptExecutor) d).executeScript(script("resolve.js", "page.js")
                + "return JSON.stringify(globalThis.__accPage.capture());");
        String standIn = "<script>const FOUND = " + found.replace("</", "<\\/") + ";\n"
                + "const none = { addListener() {} }, store = {};\n"
                + "const asked = []; let heard, loaded, gate;\n"
                + "window.chrome = { runtime: { onMessage: { addListener(f) { heard = f; } } }, permissions: {},\n"
                + "  tabs: { query: async () => [{ id: 7 }], onActivated: none, onUpdated: { addListener(f) { loaded = f; } } },\n"
                + "  storage: { local: { get: async k => structuredClone(k === null ? store : { [k]: store[k] }), set: async o => { Object.assign(store, structuredClone(o)); }, remove: async k => { [k].flat().forEach(x => delete store[x]); } } },\n"
                + "  scripting: { executeScript: async o => { if (o.files) return []; asked.push(o.args); if (o.args[0] === 'capture') { const f = structuredClone(FOUND); await gate; return [{ frameId: 0, result: f }]; } const canned = { point: true, pick: true, count: [1, 2, 0], test: window.tested }; return [{ frameId: 0, result: o.args[0] in canned ? canned[o.args[0]] : structuredClone(FOUND) }]; } } };</script>";
        Path panel = dir.resolve("panel-test.html");
        Files.writeString(panel, Files.readString(dir.resolve("panel.html")).replace("<script src=\"settings.js\">", standIn + "<script src=\"settings.js\">"));
        d.get(panel.toUri().toString());
        d.findElement(By.id("capture")).click();
        waitFor("elements added");
        js("loaded(7, { status: 'complete' })");   // the same page again: the message stays
        Assert.assertTrue((boolean) ((JavascriptExecutor) d).executeAsyncScript(
                "const done = arguments[0]; work.then(() => done(document.getElementById('status').textContent.includes('elements added')));"));
        // another page loads while the first is still being captured: its late answer doesn't bring the first one back
        js("window.home = FOUND.url; let open; gate = new Promise(r => { open = r; }); document.getElementById('capture').click();"
                + "setTimeout(() => { FOUND.url = home + '/other'; loaded(7, { status: 'complete' }); open(); }, 300);");
        waitFor("Pick elements, or capture");
        Assert.assertFalse(d.findElement(By.id("content")).isDisplayed());
        js("FOUND.url = home; loaded(7, { status: 'complete' });");   // back again, with its list
        new org.openqa.selenium.support.ui.WebDriverWait(d, java.time.Duration.ofSeconds(5)).until(x -> x.findElement(By.id("content")).isDisplayed());
        int all = cards().size();
        d.findElement(By.id("capture")).click();
        waitFor("Nothing new");

        // chosen another first locator: still the same element
        useSecond("Password");
        d.findElement(By.id("capture")).click();
        waitFor("Nothing new");

        WebElement name = d.findElement(By.xpath("//input[@aria-label='Name of element 1']"));
        String old = name.getDomProperty("value");
        name.sendKeys(Keys.chord(Keys.CONTROL, "a"), "password", Keys.TAB);   // taken, whatever the case
        Assert.assertEquals(name.getDomProperty("value"), "password 2");
        String second = useSecond("User Name");
        List<String> matches = d.findElements(By.cssSelector(".locators .badge")).stream().map(WebElement::getText)
                .filter(t -> t.contains("match") || t.contains("page")).toList();
        Assert.assertEquals(matches, List.of("1 match", "2 matches", "Not on the page now"), "what each locator finds now");
        // a click right after typing a name isn't lost
        d.findElement(By.xpath("//input[@aria-label='Name of element 1']")).sendKeys("x");
        d.findElement(By.cssSelector("button[aria-label='Locators of Login button']")).click();
        Assert.assertEquals(d.findElement(By.cssSelector("[aria-expanded=true]")).getDomAttribute("aria-label"), "Locators of Login button");
        d.findElement(By.cssSelector("button[aria-label='Remove Clear button']")).click();
        Assert.assertEquals(cards().size(), all - 1);

        // the filter shows what a strength has; the counts add up
        List<WebElement> filters = d.findElements(By.cssSelector("#filters button"));
        Assert.assertEquals(filters.get(0).getText(), "All " + (all - 1));
        String last = filters.get(filters.size() - 1).getText();
        filters.get(filters.size() - 1).click();
        Assert.assertEquals(cards().size(), Integer.parseInt(last.replaceAll("\\D", "")));

        d.findElement(By.id("as-yaml")).click();
        String yaml = d.findElement(By.id("output")).getText();
        Assert.assertTrue(yaml.contains("password 2x:") && !yaml.contains(old) && !yaml.contains("Clear button"), yaml);
        Assert.assertTrue(yaml.matches("(?s).*User Name:\\s+- " + java.util.regex.Pattern.quote(second) + ".*"), yaml);
        d.findElement(By.id("as-java")).click();
        Assert.assertTrue(d.findElement(By.id("output")).getText().contains("public class JspLoginPage"));
        everyKeptPageIsListedOpenedAndDownloaded(all - 1);
        d.findElement(By.id("clear")).click();
        waitFor("is deleted");
        Assert.assertFalse(d.findElement(By.id("content")).isDisplayed());

        // the test box
        for (var t : Map.of("{ found: 1, seen: 1 }", "1 match.", "{ found: 3, seen: 2 }", "3 matches, 1 hidden: not unique.",
                "{ found: 0, seen: 0 }", "No match on this page.", "{ error: true }", "This isn't a CSS or XPath the browser can read.").entrySet()) {
            js("window.tested = " + t.getKey());
            d.findElement(By.id("locator")).sendKeys("x", Keys.ENTER);
            new org.openqa.selenium.support.ui.WebDriverWait(d, java.time.Duration.ofSeconds(5))
                    .until(x -> x.findElement(By.id("matches")).getText().equals(t.getValue()));
        }

        // Pick in 3 s: a second click calls it off, else picking starts
        d.findElement(By.id("later")).click();
        Assert.assertEquals(d.findElement(By.id("later")).getText(), "Cancel (3)");
        d.findElement(By.id("later")).click();
        Assert.assertEquals(d.findElement(By.id("later")).getText(), "Pick in 3 s");
        d.findElement(By.id("later")).click();
        waitFor("each one is added here");
        d.findElement(By.id("pick")).click();   // the stand-in says it is still on
        js("heard({ type: 'acc-picking', on: false }, { tab: { id: 7 } })");

        // picks: added as they come, the page hears of changes to them
        d.findElement(By.id("pick")).click();
        waitFor("each one is added here");
        Assert.assertEquals(d.findElement(By.id("pick")).getText(), "Stop picking");
        Assert.assertEquals(pickInPanel("p1", "User Name"), Map.of("name", "User Name"));
        Assert.assertEquals(pickInPanel("p2", "User Name"), Map.of("name", "", "why", "Already in the list"));
        waitFor("already in the list");
        pickInPanel("p3", "Password");
        Assert.assertEquals(cards().size(), 2);
        Assert.assertEquals(d.findElements(By.cssSelector("#elements > li.new")).size(), 1, "only the newest is lit up");
        Assert.assertEquals(d.findElement(By.cssSelector("[aria-expanded=true]")).getDomAttribute("aria-label"), "Locators of Password", "and open");
        d.findElement(By.xpath("//input[@aria-label='Name of element 1']")).sendKeys(Keys.chord(Keys.CONTROL, "a"), "Agent", Keys.TAB);
        d.findElement(By.cssSelector("button[aria-label='Remove Password']")).click();
        Assert.assertEquals(js("return JSON.stringify(asked.filter(a => a[0] === 'pickChanged').slice(-2))"),
                "[[\"pickChanged\",[\"p1\",\"Agent\"]],[\"pickChanged\",[\"p3\",null]]]");
        // a cell of a table: what was picked, and a locator for the cell, which can go into the list too
        By code = By.cssSelector("#cell code");
        js("window.tableIs = element => heard({ type: 'acc-picked', pick: 'p4', result: { url: FOUND.url, notes: [], cell: { element },"
                + " elements: [{ name: 'Table', kind: 'table', locators: ['id=t'], params: {} }] } }, { tab: { id: 7 } }, a => { window.told = a; });"
                + "window.noteOf = who => ({ name: 'Note cell', kind: 'cell', tag: 'td', locators: [\"//tr[.//*[.='${name}']]/*[2]\"], strategies: ['cell'],"
                + " quality: 'ok', params: { name: who }, rules: {} }); tableIs(noteOf('Asha Verma'));");
        waitFor("'Table' added");
        Assert.assertEquals(d.findElement(code).getText(), "//tr[.//*[.='Asha Verma']]/*[2]", "ready to use, without a placeholder");
        Assert.assertTrue(d.findElement(By.id("cell")).getText().startsWith("This is a cell in 'Table'. The list has the whole table, not the cell."));
        d.findElement(By.cssSelector("#cell button.icon")).click();
        new org.openqa.selenium.support.ui.WebDriverWait(d, java.time.Duration.ofSeconds(5))
                .until(x -> x.findElement(By.id("status")).getText().matches("Locator copied\\.|Could not copy.*"));
        d.findElement(By.xpath("//input[@aria-label='Name of element 2']")).sendKeys(Keys.chord(Keys.CONTROL, "a"), "People", Keys.TAB);
        Assert.assertTrue(d.findElement(By.id("cell")).getText().startsWith("This is a cell in 'People'."), "renamed");
        By add = By.xpath("//*[@id='cell']/button[.='Add this cell']");
        d.findElement(add).click();
        waitFor("'Note cell' added");
        Assert.assertEquals(cards().size(), 3);
        Assert.assertTrue(cards().get(2).getText().contains("One for every row"));
        Assert.assertEquals(d.findElements(add).size(), 0, "it is there now");
        js("tableIs(noteOf('Ben Cole'))");
        waitFor("'People' is already in the list");
        Assert.assertTrue(d.findElement(By.id("cell")).getText().contains("The list has it as 'Note cell', for every row."), "another row's, too");
        Assert.assertEquals(d.findElement(code).getText(), "//tr[.//*[.='Ben Cole']]/*[2]");
        d.findElement(By.id("as-java")).click();
        Assert.assertTrue(d.findElement(By.id("output")).getText().contains("public String noteCellText(String name) {"));
        d.findElement(By.id("as-list")).click();
        js("tableIs(null)");
        new org.openqa.selenium.support.ui.WebDriverWait(d, java.time.Duration.ofSeconds(5)).until(x -> x.findElements(code).isEmpty());
        Assert.assertTrue(d.findElement(By.id("cell")).getText().contains("a cell in 'People'"), "nothing finds it: only the message");
        Assert.assertEquals(js("return told.why"), "A cell in 'People': see the panel");
        d.findElement(By.cssSelector("button[aria-label='Remove People']")).click();
        Assert.assertEquals(d.findElement(By.id("cell")).getText(), "", "gone with the table");
        d.findElement(By.cssSelector("button[aria-label='Remove Note cell']")).click();

        js("heard({ type: 'acc-unpicked', pick: 'p1' }, { tab: { id: 7 } })");
        waitFor("'Agent' removed");
        js("heard({ type: 'acc-picking', on: false }, { tab: { id: 7 } })");
        Assert.assertEquals(d.findElement(By.id("pick")).getText(), "Pick");
    }

    /** The page in the tab has {@code n} elements; two others of its app are kept, one with its name, and one of another app. */
    private void everyKeptPageIsListedOpenedAndDownloaded(int n) throws Exception {
        js("const copy = (path, name, at) => { const p = structuredClone(page); p.url = (path[0] === '/' ? new URL(FOUND.url).origin : '') + path; p.name = name; p.at = at;"
                + " store['page:' + p.url] = p; }; copy('/orders', 'Orders', 2); copy('/jsp/login', page.name, 1); copy('https://shop.example/cart', 'Cart', 3);"
                + "window.saved = []; URL.createObjectURL = b => { saved.push(b); return '#'; }; work = work.then(readKept);");
        var wait = new org.openqa.selenium.support.ui.WebDriverWait(d, java.time.Duration.ofSeconds(5));
        wait.until(x -> x.findElement(By.id("as-pages")).getText().equals("All pages 3"));
        d.findElement(By.id("as-pages")).click();
        By name = By.cssSelector("#pages > ol button.name");
        Assert.assertEquals(d.findElements(name).stream().map(WebElement::getText).toList(), List.of("Jsp Login", "Orders", "Jsp Login"), "the newest first");
        Assert.assertTrue(d.findElement(By.cssSelector("#pages li")).getText().contains("In the tab"));
        Assert.assertTrue(d.findElement(By.cssSelector("#pages li")).getText().contains(n + " elements"));

        // one zip, which Java reads; the older of two pages with one name keeps it
        d.findElement(By.id("download-all")).click();
        waitFor("Downloaded accelerator-pages-");
        Assert.assertTrue(d.findElement(By.id("notes")).getText().contains("'Jsp Login 2'"));
        String zip = (String) ((JavascriptExecutor) d).executeAsyncScript("const done = arguments[0], r = new FileReader();"
                + "r.onload = () => done(r.result.split(',')[1]); r.readAsDataURL(saved[0]);");
        Map<String, String> files = new java.util.TreeMap<>();
        Path file = Files.write(Files.createTempDirectory("zip").resolve("pages.zip"), java.util.Base64.getDecoder().decode(zip));
        try (var z = new java.util.zip.ZipFile(file.toFile())) {   // checks the sizes and checksums
            for (var e : java.util.Collections.list(z.entries())) {
                files.put(e.getName(), new String(z.getInputStream(e).readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
            }
        }
        Assert.assertEquals(files.keySet(), java.util.Set.of("pages/jsp-login.yaml", "pages/jsp-login-2.yaml", "pages/orders.yaml",
                "java/JspLoginPage.java", "java/JspLogin2Page.java", "java/OrdersPage.java"));
        Assert.assertEquals(com.accelerator.model.PageFileReader.read("Orders", files.get("pages/orders.yaml"), "orders").elementNames().size(), n);
        Assert.assertTrue(files.get("java/JspLogin2Page.java").contains("class JspLogin2Page"));

        // the other app's pages are apart, with their own download and delete
        By apps = By.cssSelector("#pages details button.name");
        Assert.assertEquals(d.findElement(By.cssSelector("#pages summary")).getText(), "Other apps (1)");
        Assert.assertFalse(d.findElement(apps).isDisplayed(), "closed at first");
        d.findElement(By.cssSelector("#pages summary")).click();
        d.findElement(apps).click();
        Assert.assertEquals(d.findElement(By.cssSelector("#pages h2")).getText(), "shop.example");
        Assert.assertEquals(d.findElement(By.cssSelector("#pages > ol button.name")).getText(), "Cart");
        d.findElement(By.id("clear-all")).click();
        waitFor("The list of 'Cart' is deleted.");
        Assert.assertEquals(js("return Object.keys(store).length"), 3L, "only that app's");
        Assert.assertEquals(d.findElements(name).size(), 3, "back at the app in the tab");
        d.findElement(By.cssSelector("#status button")).click();
        waitFor("Put back.");

        // the tab shows the other app, then a page that can't be read
        js("FOUND.url = 'https://shop.example/pay'; loaded(7, { status: 'complete' });");
        wait.until(x -> x.findElement(By.cssSelector("#pages h2")).getText().equals("shop.example"));
        Assert.assertEquals(d.findElement(By.id("as-pages")).getText(), "All pages 1");
        js("window.was = chrome.scripting.executeScript; chrome.scripting.executeScript = async () => { throw new Error('Cannot access contents of the page'); };"
                + "loaded(7, { status: 'complete' });");
        wait.until(x -> x.findElement(By.id("as-pages")).getText().equals("All pages"));
        Assert.assertEquals(d.findElement(By.cssSelector("#pages summary")).getText(), "Apps (2)");
        Assert.assertTrue(d.findElement(apps).isDisplayed(), "nothing else to show");
        Assert.assertFalse(d.findElement(By.id("clear-all")).isDisplayed(), "no app, nothing to delete at once");
        js("chrome.scripting.executeScript = was; FOUND.url = home; loaded(7, { status: 'complete' });");
        wait.until(x -> x.findElement(By.id("as-pages")).getText().equals("All pages 3"));

        // another page than the one in the tab is shown; picking goes back to the one in the tab
        d.findElements(name).get(1).click();
        waitFor("'Orders' isn't the page in the tab");
        Assert.assertEquals(cards().size(), n);
        js("loaded(7, { status: 'complete' })");
        d.findElement(By.id("as-yaml")).click();
        Assert.assertTrue(d.findElement(By.id("output")).getText().contains("/orders"), "a reload of the tab doesn't change it");
        d.findElement(By.id("pick")).click();
        waitFor("each one is added here");
        Assert.assertEquals(d.findElement(By.id("page-name")).getDomProperty("value"), "Jsp Login");
        js("heard({ type: 'acc-picking', on: false }, { tab: { id: 7 } })");

        // deleted, one or all, and put back
        d.findElement(By.id("as-pages")).click();
        d.findElement(By.cssSelector("#pages button[aria-label='Delete Orders']")).click();
        waitFor("The list of 'Orders' is deleted.");
        Assert.assertEquals(d.findElements(By.cssSelector("#pages > ol button.name")).size(), 2);
        d.findElement(By.id("clear-all")).click();
        waitFor("2 pages deleted.");
        Assert.assertEquals(js("return Object.keys(store).join()"), "page:https://shop.example/cart", "the other app's stays");
        Assert.assertTrue(d.findElement(By.cssSelector("#pages .none")).isDisplayed());
        d.findElement(By.cssSelector("#status button")).click();
        waitFor("Put back.");
        Assert.assertEquals(d.findElement(By.id("as-pages")).getText(), "All pages 2");
        d.findElement(By.id("as-list")).click();
        Assert.assertEquals(cards().size(), n, "the page in the tab has its elements again");
    }

    private List<WebElement> cards() {
        return d.findElements(By.cssSelector("#elements > li"));
    }

    /** Opens the element's card and makes its second locator the first; returns that locator. */
    private String useSecond(String element) {
        WebElement toggle = d.findElement(By.cssSelector("button[aria-label='Locators of " + element + "']"));
        if (!"true".equals(toggle.getDomAttribute("aria-expanded"))) {
            toggle.click();
        }
        String second = d.findElements(By.cssSelector(".locators code")).get(1).getText();
        d.findElement(By.cssSelector(".locators button[aria-label^='Use first']")).click();
        Assert.assertEquals(d.findElement(By.cssSelector(".locators code")).getText(), second);
        return second;
    }

    /** The page's message for a picked element, from the tab the panel looks at; returns the panel's answer. */
    private Object pickInPanel(String id, String name) {
        return ((JavascriptExecutor) d).executeAsyncScript("const [id, name, done] = arguments;"
                + "heard({ type: 'acc-picked', pick: id, result: { url: FOUND.url, notes: [],"
                + " elements: FOUND.elements.filter(e => e.name === name) } }, { tab: { id: 7 } }, done);", id, name);
    }

    private void waitFor(String text) {
        new org.openqa.selenium.support.ui.WebDriverWait(d, java.time.Duration.ofSeconds(5))
                .until(x -> x.findElement(By.id("status")).getText().contains(text));
    }

    private void open(String url) {
        d.switchTo().defaultContent();
        d.get(ConfigManager.baseUrl() + url);
        Waits.pageReady();
        Scanner.waitUntilStable(d);
    }

    /** What the panel would hold after Capture: the page's elements, then those of its frames. */
    @SuppressWarnings("unchecked")
    private Map<String, Object> captured(String name) throws Exception {
        JavascriptExecutor js = (JavascriptExecutor) d;
        String scripts = script("resolve.js", "page.js");
        List<WebElement> iframes = d.findElements(By.tagName("iframe"));
        for (WebElement f : iframes) {
            d.switchTo().frame(f);
            js.executeScript(scripts);
            d.switchTo().defaultContent();
        }
        Map<String, Object> top = (Map<String, Object>) js.executeScript(scripts + "return globalThis.__accPage.capture();");
        List<Object> inside = new ArrayList<>();
        for (WebElement f : iframes) {
            d.switchTo().frame(f);
            inside.add(js.executeAsyncScript("const done = arguments[0]; globalThis.__accPage.captureFrame().then(done);"));
            d.switchTo().defaultContent();
        }
        Map<String, Object> page = new HashMap<>(top);
        page.put("inside", inside);
        page.put("name", name);
        return page;
    }

    private String export(String expression, Map<String, Object> found) throws Exception {
        return (String) ((JavascriptExecutor) d).executeScript(
                script("settings.js", "resolve.js", "model.js", "export-yaml.js", "export-java.js") + """
                const found = arguments[0];
                const page = { url: found.url, name: found.name, elements: [], frames: {} };
                accAdd(page.elements, found.elements, null);
                for (const f of found.frames) {
                  const inside = found.inside.find(a => a && a.no === f.no);
                  if (inside && inside.elements.length) { page.frames[f.name] = f.locator; accAdd(page.elements, inside.elements, f.name); }
                }
                return""" + " " + expression + ";", found);
    }

    private String script(String... files) throws Exception {
        StringBuilder sb = new StringBuilder();
        for (String f : files) {
            sb.append(Files.readString(dir.resolve(f))).append('\n');
        }
        return sb.toString();
    }

    private static Class<?> compile(String java, String name) throws Exception {
        Path out = Files.createTempDirectory("page-object");
        Path source = Files.writeString(out.resolve(name + ".java"), java);
        var errors = new java.io.ByteArrayOutputStream();
        int exit = ToolProvider.getSystemJavaCompiler().run(null, null, errors, "-encoding", "UTF-8", "-cp",
                System.getProperty("surefire.test.class.path", System.getProperty("java.class.path")),
                "-d", out.toString(), source.toString());
        Assert.assertEquals(exit, 0, errors + "\n" + java);
        return new URLClassLoader(new URL[]{out.toUri().toURL()}, ExtensionBrowserTest.class.getClassLoader()).loadClass(name);
    }
}
