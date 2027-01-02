package com.accelerator.discovery.pagefile;

import com.accelerator.discovery.scan.ScanRequest;
import com.accelerator.discovery.scan.ScannedElement;
import com.accelerator.discovery.scan.Scanner;
import com.accelerator.discovery.support.Urls;
import com.accelerator.locator.LocatorParser;
import com.accelerator.model.ElementModel;
import com.accelerator.model.PageFileReader;
import com.accelerator.model.PageModel;
import com.accelerator.model.UrlPattern;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.WebDriverException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * {@code --diff}: what changed on a page since its page file was written, without writing anything.
 * <ul>
 *   <li><b>missing</b>: no locator of the element finds anything on the page (it was removed or changed, or only
 *       shows in a dialog, tab or after an action);</li>
 *   <li><b>healed</b>: the first locator no longer finds it but a fallback does (tests still pass, slower; run
 *       {@code heal} after a test run, or fix the file);</li>
 *   <li><b>new</b>: elements the scanner finds that the file doesn't have.</li>
 * </ul>
 * Elements in a frame, and elements whose locators hold {@code ${...}} (one per record), aren't checked.
 */
public final class UiDiff {

    public record Result(List<String> missing, List<String> healed, List<String> added, int checked, int notChecked, String rowHint) {

        public boolean clean() {
            return missing.isEmpty() && healed.isEmpty() && added.isEmpty();
        }

        public String summary() {
            if (clean()) {
                return "no change (" + checked + " element(s) checked)";
            }
            List<String> parts = new ArrayList<>();
            if (!missing.isEmpty()) {
                parts.add(missing.size() + " missing");
            }
            if (!healed.isEmpty()) {
                parts.add(healed.size() + " found by a fallback");
            }
            if (!added.isEmpty()) {
                parts.add(added.size() + " new");
            }
            return String.join(", ", parts);
        }
    }

    private UiDiff() {
    }

    /** Compares the open page with {@code file}. */
    public static Result compare(WebDriver driver, Path file, ScanRequest request) throws IOException {
        String yaml = Files.readString(file, StandardCharsets.UTF_8);
        PageModel page = PageFileReader.read("page", yaml, file.toString());
        List<String> missing = new ArrayList<>();
        List<String> healed = new ArrayList<>();
        int checked = 0;
        int notChecked = 0;
        for (ElementModel e : page.elements().values()) {
            if (e.frame() != null || e.locators().stream().anyMatch(l -> l.contains("${"))) {
                notChecked++;
                continue;
            }
            checked++;
            int working = -1;
            for (int i = 0; i < e.locators().size() && working < 0; i++) {
                if (finds(driver, e.locators().get(i))) {
                    working = i;
                }
            }
            if (working < 0) {
                missing.add(e.name() + " (" + String.join(", ", e.locators()) + ")");
            } else if (working > 0) {
                healed.add(e.name() + ": " + e.locators().get(0) + " finds nothing; " + e.locators().get(working) + " does");
            }
        }
        Set<String> knownLocators = new HashSet<>();
        Set<String> knownNames = new HashSet<>();
        page.elements().forEach((name, e) -> {
            knownNames.add(name.toLowerCase());
            e.locators().forEach(l -> knownLocators.add(l.trim()));
        });
        List<String> added = new ArrayList<>();
        for (ScannedElement s : CommonElements.leaveOut(driver, file, Scanner.scan(driver, request).elements())) {
            if (!PageFiles.known(s, knownLocators, knownNames)) {
                added.add(s.name + " (" + s.locators.get(0) + ")");
            }
        }
        return new Result(missing, healed, added, checked, notChecked,
                RowEntries.hint(file.getFileName().toString(), RowEntries.find(driver, page, request)));
    }

    private static boolean finds(WebDriver driver, String locator) {
        try {
            return !driver.findElements(LocatorParser.parse(locator)).isEmpty();
        } catch (IllegalArgumentException | WebDriverException e) {
            return false;   // a locator that no longer compiles or runs finds nothing
        }
    }

    /**
     * The page file for the page at {@code url}: one whose url is that page (a pattern such as /orders/{id} matches
     * any record), else {@code byName}. Null if there is none.
     */
    public static Path fileFor(Path pagesDir, String url, Path byName) {
        if (Files.isDirectory(pagesDir)) {
            String path = Urls.relative(Urls.clean(url)).split("[?#]")[0];
            try (var files = Files.list(pagesDir)) {
                for (Path f : files.filter(p -> p.toString().endsWith(".yaml")).sorted().toList()) {
                    String pageUrl;
                    try {
                        pageUrl = PageFileReader.read("page", Files.readString(f, StandardCharsets.UTF_8), f.toString()).url();
                    } catch (RuntimeException e) {
                        continue;   // a broken file: validate reports it
                    }
                    if (pageUrl == null) {
                        continue;
                    }
                    if (UrlPattern.isPattern(pageUrl) ? UrlPattern.matches(pageUrl, url)
                            : pageUrl.split("[?#]")[0].equals(path) || pageUrl.equals(Urls.clean(url))) {
                        return f;
                    }
                }
            } catch (IOException e) {
                // fall back to the name
            }
        }
        return byName != null && Files.exists(byName) ? byName : null;
    }
}
