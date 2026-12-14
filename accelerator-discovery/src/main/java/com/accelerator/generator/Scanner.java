package com.accelerator.generator;

import com.accelerator.locator.LocatorParser;
import org.openqa.selenium.JavascriptExecutor;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.WebDriverException;
import org.openqa.selenium.WebElement;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Reads the elements of the page that is open: runs {@code generator/scan.js}, then checks every locator from Java
 * with the same {@link LocatorParser} the steps use and makes the names unique. Writes no files.
 */
final class Scanner {

    /** Marks the open dialog so the scanner can be scoped to it; returns true if one is open. */
    private static final String MARK_DIALOG = """
            document.querySelectorAll('[data-acc-explore]').forEach(e => e.removeAttribute('data-acc-explore'));
            const open = [...document.querySelectorAll(arguments[0])].filter(e => {
              const r = e.getBoundingClientRect(); return r.width > 0 && r.height > 0; });
            if (!open.length) return false;
            open[open.length - 1].setAttribute('data-acc-explore', '1');
            return true;
            """;

    /** The scope that {@link #markDialog} gives the open dialog. */
    static final String DIALOG_SCOPE = "[data-acc-explore]";

    /**
     * Visible iframes inside the scope (or the page) that are big enough to hold a form: for each, a name and
     * locators to find it by, best first. Returns null if the scope is missing.
     */
    private static final String FRAMES = """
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
    record ScannedPage(String title, List<ScannedElement> elements, Map<String, String> frames) {
        ScannedPage(String title, List<ScannedElement> elements) {
            this(title, elements, Map.of());
        }
    }

    private Scanner() {
    }

    /**
     * Scans the open page as {@code request} says. Throws IllegalArgumentException("Scope element not found ...")
     * when the scope isn't on the page, and WebDriverException when the page's scripts break the scan.
     */
    static ScannedPage scan(WebDriver driver, ScanRequest request) throws IOException {
        ScannedPage raw = run(driver, request);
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
                System.out.printf("  skipped frame '%s': %s%n", frameName, Cli.brief(e));
            } finally {
                driver.switchTo().defaultContent();
            }
        }
        return found;
    }

    @SuppressWarnings("unchecked")
    private static ScannedPage run(WebDriver driver, ScanRequest request) throws IOException {
        String script;
        try (InputStream in = Scanner.class.getClassLoader().getResourceAsStream("generator/scan.js")) {
            if (in == null) {
                throw new IllegalStateException("generator/scan.js missing from classpath");
            }
            script = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        Map<String, Object> options = new LinkedHashMap<>();
        options.put("scope", request.scope());
        options.put("include", request.include());
        options.put("max", request.max());
        options.put("dataValues", new ArrayList<>(DataValues.all()));
        options.put("shadow", request.shadow());
        options.put("picked", request.picked());
        options.put("withRoot", request.withRoot());

        Object raw = ((JavascriptExecutor) driver).executeScript(script, options);
        if (!(raw instanceof Map)) {
            throw new IllegalStateException("Scanner returned no data");
        }
        Map<String, Object> result = (Map<String, Object>) raw;
        if (result.get("error") != null) {
            throw new IllegalArgumentException(String.valueOf(result.get("error")));
        }
        List<ScannedElement> elements = new ArrayList<>();
        for (Map<String, Object> e : (List<Map<String, Object>>) result.get("elements")) {
            Map<String, String> params = new LinkedHashMap<>();
            if (e.get("params") instanceof Map<?, ?> p) {
                p.forEach((k, v) -> params.put(String.valueOf(k), String.valueOf(v)));
            }
            ScannedElement element = new ScannedElement((String) e.get("name"), (String) e.get("kind"),
                    new ArrayList<>((List<String>) e.get("locators")), (String) e.get("quality"), params);
            if (e.get("rules") instanceof Map<?, ?> r) {
                element.rules.putAll(rules((Map<String, Object>) r));
            }
            if (e.get("pick") != null) {
                element.pick = String.valueOf(e.get("pick"));
            }
            elements.add(element);
        }
        return new ScannedPage((String) result.get("title"), elements);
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
            e.locators.removeIf(loc -> {
                int count = driver.findElements(LocatorParser.parse(e.resolved(loc))).size();
                if (count != 1) {
                    System.out.printf("  dropped locator for '%s' (%d matches): %s%n", e.name, count, loc);
                    return true;
                }
                return false;
            });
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
    static String uniqueName(String name, Set<String> taken) {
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
    static void waitUntilStable(WebDriver driver) {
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
    static boolean markDialog(WebDriver driver) {
        return Boolean.TRUE.equals(((JavascriptExecutor) driver).executeScript(MARK_DIALOG,
                com.accelerator.components.Modal.DIALOGS.toString().replaceFirst("^By\\.cssSelector: ", "")));
    }
}
