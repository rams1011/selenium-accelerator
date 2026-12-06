package com.accelerator.generator;

import com.accelerator.locator.LocatorParser;
import org.openqa.selenium.JavascriptExecutor;
import org.openqa.selenium.WebDriver;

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

    /** What a scan found: the page's title and its elements, each with at least one locator that is unique now. */
    record ScannedPage(String title, List<ScannedElement> elements) {
    }

    private Scanner() {
    }

    /**
     * Scans the open page as {@code request} says. Throws IllegalArgumentException("Scope element not found ...")
     * when the scope isn't on the page, and WebDriverException when the page's scripts break the scan.
     */
    static ScannedPage scan(WebDriver driver, ScanRequest request) throws IOException {
        ScannedPage raw = run(driver, request);
        return new ScannedPage(raw.title(), verify(driver, raw.elements()));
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
            elements.add(new ScannedElement((String) e.get("name"), (String) e.get("kind"),
                    new ArrayList<>((List<String>) e.get("locators")), (String) e.get("quality"), params));
        }
        return new ScannedPage((String) result.get("title"), elements);
    }

    /**
     * Second opinion from the Java side: every locator must resolve to exactly one element through
     * the same LocatorParser the steps use. Locators that do not are dropped; names are made unique.
     */
    private static List<ScannedElement> verify(WebDriver driver, List<ScannedElement> scanned) {
        List<ScannedElement> kept = new ArrayList<>();
        Set<String> names = new HashSet<>();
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
