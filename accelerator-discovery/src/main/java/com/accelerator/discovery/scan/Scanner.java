package com.accelerator.discovery.scan;

import com.accelerator.config.ConfigManager;
import com.accelerator.config.Resources;
import com.accelerator.locator.LocatorParser;
import com.accelerator.support.Text;
import org.openqa.selenium.JavascriptExecutor;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.WebDriverException;
import org.openqa.selenium.WebElement;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Reads the elements of the page that is open: runs {@code generator/scan.js}, then checks every locator from Java
 * with the same {@link LocatorParser} the steps use and makes the names unique. Writes no files.
 */
public final class Scanner {

    /** Marks the open dialog so the scanner can be scoped to it; returns true if one is open. */
    public static final String MARK_DIALOG = """
            document.querySelectorAll('[data-acc-explore]').forEach(e => e.removeAttribute('data-acc-explore'));
            const open = [...document.querySelectorAll(arguments[0])].filter(e => {
              const r = e.getBoundingClientRect(); return r.width > 0 && r.height > 0; });
            if (!open.length) return false;
            open[open.length - 1].setAttribute('data-acc-explore', '1');
            return true;
            """;

    /** The scope that {@link #markDialog} gives the open dialog. */
    public static final String DIALOG_SCOPE = "[data-acc-explore]";

    /**
     * Visible iframes inside the scope (or the page) that are big enough to hold a form: for each, a name and
     * locators to find it by, best first. Returns null if the scope is missing.
     */
    public static final String FRAMES = """
            const root = arguments[0] ? document.querySelector(arguments[0]) : document;
            if (!root) return null;
            const human = s => (s || '').replace(/[-_.]+/g, ' ').replace(/([a-z])([A-Z])/g, '$1 $2').trim();
            const lit = v => "'" + v.replace(/\\\\/g, '\\\\\\\\').replace(/'/g, "\\\\'") + "'";
            const stable = id => !!id && id.length <= 40 && !/\\d{3,}|^[0-9a-f]{8}-|[:\\s]/i.test(id);
            const out = [];
            [...root.querySelectorAll('iframe, frame')].forEach((f, i) => {
              const r = f.getBoundingClientRect();
              if (r.width < 40 || r.height < 20 || getComputedStyle(f).visibility === 'hidden') return;
              const tag = f.tagName.toLowerCase();
              const title = (f.getAttribute('title') || '').trim();
              const name = f.getAttribute('name');
              const locators = [];
              if (stable(f.id)) locators.push('id=' + f.id);
              if (name && stable(name)) locators.push('name=' + name);
              if (title) locators.push('css=' + tag + '[title=' + lit(title) + ']');
              const src = (f.getAttribute('src') || '').split(/[?#]/)[0];
              const file = src.split('/').filter(Boolean).pop();
              if (file && !/^(about:|data:|javascript:)/.test(src)) locators.push('css=' + tag + '[src*=' + lit(file) + ']');
              locators.push('css=' + tag + ':nth-of-type(' + ([...f.parentElement.children].filter(c => c.tagName === f.tagName).indexOf(f) + 1) + ')');
              const label = title || human(name) || (stable(f.id) ? human(f.id) : '') || human((file || '').replace(/\\.\\w+$/, ''));
              out.push({ name: label ? label.charAt(0).toUpperCase() + label.slice(1) : 'Frame ' + (i + 1), locators });
            });
            return out;
            """;

    /**
     * What a scan found: the page's title, its elements (each with at least one locator that is unique now), and the
     * iframes elements were found in: the page file's name of each frame -> its locator.
     */
    public record ScannedPage(String title, List<ScannedElement> elements, Map<String, String> frames) {
        public ScannedPage {
            frames = frames == null ? Map.of() : frames;
        }
    }

    private Scanner() {
    }

    /**
     * Scans the open page as {@code request} says. Throws IllegalArgumentException("Scope element not found ...")
     * when the scope isn't on the page, and WebDriverException when the page's scripts break the scan.
     */
    public static ScannedPage scan(WebDriver driver, ScanRequest request) throws IOException {
        hoverRows(driver, request);
        ScannedPage raw;
        try {
            raw = run(driver, request);
        } finally {
            if (RowSettings.hover() && request.picked() == null) {
                ((JavascriptExecutor) driver).executeScript(UNMARK_HOVER);
            }
        }
        Set<String> names = new HashSet<>();
        List<ScannedElement> elements = verify(driver, raw.elements(), names);
        Map<String, String> frames = request.frames() ? frames(driver, request, elements, names) : Map.of();
        return new ScannedPage(raw.title(), elements, frames);
    }

    /**
     * Scans the page's iframes one level deep: switches into each, scans it whole and checks the locators there,
     * then returns to the page. Elements found get {@link ScannedElement#frame}; returns the frames that had any.
     */
    @SuppressWarnings("unchecked")
    private static Map<String, String> frames(WebDriver driver, ScanRequest request, List<ScannedElement> elements,
                                              Set<String> names) throws IOException {
        Object raw = ((JavascriptExecutor) driver).executeScript(FRAMES, request.scope());
        if (!(raw instanceof List<?> list) || list.isEmpty()) {
            return Map.of();
        }
        Map<String, String> found = new LinkedHashMap<>();
        Set<String> frameNames = new HashSet<>();
        for (Map<String, Object> f : (List<Map<String, Object>>) list) {
            String locator = ((List<String>) f.get("locators")).stream()
                    .filter(l -> driver.findElements(LocatorParser.parse(l)).size() == 1).findFirst().orElse(null);
            if (locator == null) {
                System.out.printf("  skipped frame '%s': no unique locator%n", f.get("name"));
                continue;
            }
            String frameName = uniqueName(String.valueOf(f.get("name")), frameNames);
            try {
                WebElement frame = driver.findElement(LocatorParser.parse(locator));
                driver.switchTo().frame(frame);
                ScannedPage inside = run(driver, request.within(null));
                List<ScannedElement> kept = verify(driver, inside.elements(), names);
                if (kept.isEmpty()) {
                    continue;
                }
                kept.forEach(e -> e.frame = frameName);
                elements.addAll(kept);
                found.put(frameName, locator);
            } catch (WebDriverException | IllegalArgumentException | IllegalStateException e) {
                System.out.printf("  skipped frame '%s': %s%n", frameName, Text.brief(e));
            } finally {
                driver.switchTo().defaultContent();
            }
        }
        return found;
    }

    @SuppressWarnings("unchecked")
    private static ScannedPage run(WebDriver driver, ScanRequest request) throws IOException {
        Map<String, Object> result = execute(driver, request, Map.of());
        List<ScannedElement> elements = new ArrayList<>();
        for (Map<String, Object> e : (List<Map<String, Object>>) result.get("elements")) {
            elements.add(element(e));
        }
        for (Object note : (List<Object>) result.getOrDefault("notes", List.of())) {
            System.out.println("  rows: " + note);
        }
        return new ScannedPage((String) result.get("title"), elements, Map.of());
    }

    /**
     * For each of {@code entries} (elements found by a page file's entries; null for one not found), the element of
     * the page file that covers it because it is in a row, card or list item ("Edit row button"), else null. Its
     * name is the scan's, before names are made unique; elements of the same control are equal by first locator.
     */
    @SuppressWarnings("unchecked")
    public static List<ScannedElement> rowsOf(WebDriver driver, ScanRequest request, List<WebElement> entries) throws IOException {
        Map<String, Object> result = execute(driver, request, Map.of("rowsOf", entries));
        List<ScannedElement> out = new ArrayList<>();
        ((List<Map<String, Object>>) result.get("rowsOf")).forEach(e -> out.add(e == null ? null : element(e)));
        return out;
    }

    private static final String UNMARK_HOVER =
            "document.querySelectorAll('[data-acc-hover]').forEach(e => e.removeAttribute('data-acc-hover'));";

    /** Marks the controls of a row that show while the mouse is over it, and weren't on screen before. */
    private static final String MARK_HOVER = """
            const shown = e => { const r = e.getBoundingClientRect(), s = getComputedStyle(e);
              return r.width > 0 && r.height > 0 && s.visibility !== 'hidden'; };
            const all = [...arguments[0].querySelectorAll('a[href], button, input, select, [role=button], [role=link]')];
            if (arguments[1]) { all.filter(e => !shown(e)).forEach(e => e.setAttribute('data-acc-hover', 'no')); return; }
            all.filter(e => e.getAttribute('data-acc-hover') === 'no').forEach(e => {
              if (shown(e)) e.setAttribute('data-acc-hover', 'yes'); else e.removeAttribute('data-acc-hover'); });
            """;

    /** With generator.rows.hover: moves the mouse over the first rows of each list, to see the buttons that shows. */
    @SuppressWarnings("unchecked")
    private static void hoverRows(WebDriver driver, ScanRequest request) throws IOException {
        if (!RowSettings.hover() || request.picked() != null) {
            return;
        }
        JavascriptExecutor js = (JavascriptExecutor) driver;
        Object items = execute(driver, request, Map.of("rowItems", true)).get("rowItems");
        for (WebElement row : items instanceof List<?> l ? (List<WebElement>) l : List.<WebElement>of()) {
            try {
                js.executeScript(MARK_HOVER, row, true);
                new org.openqa.selenium.interactions.Actions(driver).moveToElement(row)
                        .pause(java.time.Duration.ofMillis(200)).perform();
                js.executeScript(MARK_HOVER, row, false);
            } catch (WebDriverException e) {
                System.out.println("  note: a row could not be hovered: " + Text.brief(e));
            }
        }
    }

    /** generator.generic.classes: the project's class names that say what an element is, not which one. */
    public static List<String> genericClasses() {
        return Stream.of(ConfigManager.get("generator.generic.classes", "").split("[,;\\s]+"))
                .filter(w -> !w.isBlank()).map(w -> w.toLowerCase(Locale.ROOT)).toList();
    }

    /** scan.js with the row detection (rows.js) put in. */
    public static String script() throws IOException {
        return Resources.builtIn("generator/scan.js").replace("/*ROWS*/", Resources.builtIn("generator/rows.js"));
    }

    /**
     * A browser script with the page scanner's naming and locator helpers put in place of its SCAN placeholder
     * comment (recorder.js, watch.js): the same names and locators as the page files get.
     */
    public static String withScanHelpers(String script) throws IOException {
        String scan = script();
        int start = scan.indexOf("const opts = arguments[0]");
        int end = scan.indexOf("// ------------------------------------------------------------------ scan");
        if (start < 0 || end < 0) {
            throw new IllegalStateException("generator/scan.js has changed: withScanHelpers can't find its helpers");
        }
        String helpers = scan.substring(start, end)
                .replace("const opts = arguments[0] || {};", "const opts = { rows: "
                        + new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(RowSettings.options())
                        + ", generic: " + new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(genericClasses()) + " };");
        return script.replace("/*SCAN*/", helpers);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> execute(WebDriver driver, ScanRequest request, Map<String, Object> more) throws IOException {
        Map<String, Object> options = new LinkedHashMap<>();
        options.put("scope", request.scope());
        options.put("include", request.include());
        options.put("max", request.max());
        options.put("dataValues", new ArrayList<>(DataValues.all()));
        options.put("shadow", request.shadow());
        options.put("picked", request.picked());
        options.put("rows", RowSettings.options());
        options.put("generic", genericClasses());
        options.putAll(more);

        Object raw = ((JavascriptExecutor) driver).executeScript(script(), options);
        if (!(raw instanceof Map)) {
            throw new IllegalStateException("Scanner returned no data");
        }
        Map<String, Object> result = (Map<String, Object>) raw;
        if (result.get("error") != null) {
            throw new IllegalArgumentException(String.valueOf(result.get("error")));
        }
        return result;
    }

    /** One element as scan.js returns it. */
    @SuppressWarnings("unchecked")
    private static ScannedElement element(Map<String, Object> e) {
        Map<String, String> params = new LinkedHashMap<>();
        if (e.get("params") instanceof Map<?, ?> p) {
            p.forEach((k, v) -> params.put(String.valueOf(k), String.valueOf(v)));
        }
        // in the order the locators use them (the browser's map has none)
        String best = ((List<String>) e.get("locators")).get(0);
        Map<String, String> ordered = new LinkedHashMap<>();
        params.entrySet().stream().sorted(java.util.Comparator.comparingInt(p -> best.indexOf("${" + p.getKey() + "}")))
                .forEach(p -> ordered.put(p.getKey(), p.getValue()));
        ScannedElement element = new ScannedElement((String) e.get("name"), (String) e.get("kind"),
                new ArrayList<>((List<String>) e.get("locators")), (String) e.get("quality"), ordered);
        if (e.get("strategies") instanceof List<?> s && s.size() == element.locators.size()) {
            s.forEach(x -> element.strategies.add(String.valueOf(x)));
        }
        if (e.get("rules") instanceof Map<?, ?> r) {
            element.rules.putAll(rules((Map<String, Object>) r));
        }
        if (e.get("pick") != null) {
            element.pick = String.valueOf(e.get("pick"));
        }
        element.slot = Boolean.TRUE.equals(e.get("slot"));
        element.review = (String) e.get("review");
        element.rows = (String) e.get("rows");
        return element;
    }

    /** The order rules are written in. */
    private static final List<String> RULE_ORDER = List.of("required", "minLength", "maxLength", "pattern", "min", "max",
            "options", "readonly");

    /**
     * The rules the scan found, in the page file's order, as the page file reader will read them: whole numbers as
     * Integer, and a pattern only if Java reads it too (the browser's regular expressions differ in a few details).
     */
    static Map<String, Object> rules(Map<String, Object> raw) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (String key : RULE_ORDER) {
            Object v = raw.get(key);
            if (v == null) {
                continue;
            }
            if (v instanceof Number n && (key.equals("minLength") || key.equals("maxLength"))) {
                v = n.intValue();
            }
            if (key.equals("pattern")) {
                try {
                    java.util.regex.Pattern.compile(String.valueOf(v));
                } catch (java.util.regex.PatternSyntaxException e) {
                    continue;
                }
            }
            out.put(key, v);
        }
        Object min = out.get("minLength");
        Object max = out.get("maxLength");
        if (min instanceof Integer a && max instanceof Integer b && a > b) {
            out.remove("minLength");   // contradicts maxLength: the page can't mean it
        }
        return out;
    }

    /**
     * Second opinion from the Java side: every locator must resolve to exactly one element through
     * the same LocatorParser the steps use. Locators that do not are dropped; names are made unique.
     */
    private static List<ScannedElement> verify(WebDriver driver, List<ScannedElement> scanned, Set<String> names) {
        List<ScannedElement> kept = new ArrayList<>();
        for (ScannedElement e : scanned) {
            for (int i = e.locators.size() - 1; i >= 0; i--) {
                String loc = e.locators.get(i);
                int count = driver.findElements(LocatorParser.parse(e.resolved(loc))).size();
                if (count != 1) {
                    System.out.printf("  dropped locator for '%s' (%d matches): %s%n", e.name, count, loc);
                    e.locators.remove(i);
                    if (!e.strategies.isEmpty()) {
                        e.strategies.remove(i);
                    }
                }
            }
            if (e.locators.isEmpty()) {
                System.out.printf("  skipped '%s': no unique locator%n", e.name);
                continue;
            }
            e.name = uniqueName(e.name, names);
            kept.add(e);
        }
        return kept;
    }

    /** {@code name}, or "name 2", "name 3" ... if it is taken (case ignored); the result is added to {@code taken}. */
    public static String uniqueName(String name, Set<String> taken) {
        String candidate = name;
        int i = 2;
        while (!taken.add(candidate.toLowerCase())) {
            candidate = name + " " + i++;
        }
        return candidate;
    }

    /**
     * Single-page apps keep rendering after document.readyState is "complete" (data arrives from an API).
     * Waits until the number of elements and the visible text stop changing for about a second (max 15 s).
     */
    public static void waitUntilStable(WebDriver driver) {
        JavascriptExecutor js = (JavascriptExecutor) driver;
        String probe = "return document.getElementsByTagName('*').length + ':' + document.body.innerText.length";
        long deadline = System.currentTimeMillis() + 15_000;
        String last = "";
        int same = 0;
        while (System.currentTimeMillis() < deadline && same < 4) {
            String now = String.valueOf(js.executeScript(probe));
            same = now.equals(last) ? same + 1 : 0;
            last = now;
            try {
                Thread.sleep(300);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    /** Marks the open dialog (if any) with data-acc-explore, so {@link #DIALOG_SCOPE} scans only inside it. */
    public static boolean markDialog(WebDriver driver) {
        return Boolean.TRUE.equals(((JavascriptExecutor) driver).executeScript(MARK_DIALOG,
                com.accelerator.components.Modal.DIALOGS.toString().replaceFirst("^By\\.cssSelector: ", "")));
    }
}
