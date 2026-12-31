package com.accelerator.discovery.pagefile;

import com.accelerator.discovery.scan.RowSettings;
import com.accelerator.discovery.scan.ScanRequest;
import com.accelerator.discovery.scan.ScannedElement;
import com.accelerator.discovery.scan.Scanner;
import com.accelerator.locator.LocatorParser;
import com.accelerator.model.ElementModel;
import com.accelerator.model.PageModel;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.WebDriverException;
import org.openqa.selenium.WebElement;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * The entries of a page file that were written once per row ("Button 2", "Button 3" ... with a position in the page)
 * and that one element per control of a row now covers ("Edit row button" for ${name}). Found for the hint after a
 * scan and for {@code --tidy-rows}, which replaces them.
 */
final class RowEntries {

    /** A name with a number the scanner added, or a locator that is a place in the page. */
    private static final Pattern NUMBERED = Pattern.compile(".* \\d+");
    private static final Pattern POSITION = Pattern.compile("^css=.* > .*");

    private RowEntries() {
    }

    /** Entry name -> the row element that covers it, for the page now open; empty when there are none. */
    static Map<String, ScannedElement> find(WebDriver driver, PageModel page, ScanRequest request) throws IOException {
        Map<String, ScannedElement> out = new LinkedHashMap<>();
        if (!RowSettings.on()) {
            return out;
        }
        List<String> names = new ArrayList<>();
        List<WebElement> elements = new ArrayList<>();
        for (ElementModel e : page.elements().values()) {
            if (e.frame() != null || e.locators().isEmpty() || e.locators().stream().anyMatch(l -> l.contains("${"))
                    || !NUMBERED.matcher(e.name()).matches() && !POSITION.matcher(e.locators().get(0)).matches()) {
                continue;
            }
            WebElement found = only(driver, e.locators());
            if (found != null) {
                names.add(e.name());
                elements.add(found);
            }
        }
        if (names.isEmpty()) {
            return out;
        }
        List<ScannedElement> rows = Scanner.rowsOf(driver, request.within(null), elements);
        for (int i = 0; i < names.size(); i++) {
            if (rows.get(i) != null) {
                out.put(names.get(i), rows.get(i));
            }
        }
        return out;
    }

    private static WebElement only(WebDriver driver, List<String> locators) {
        for (String l : locators) {
            try {
                List<WebElement> found = driver.findElements(LocatorParser.parse(l));
                if (found.size() == 1) {
                    return found.get(0);
                }
            } catch (IllegalArgumentException | WebDriverException e) {
                // a locator that no longer compiles or runs finds nothing
            }
        }
        return null;
    }

    /** What to tell the person about them, or null when there are none. */
    static String hint(String file, Map<String, ScannedElement> entries) {
        if (entries.isEmpty()) {
            return null;
        }
        List<String> lists = entries.values().stream().map(e -> "'" + e.rows + "'").distinct().toList();
        boolean one = entries.size() == 1;
        return entries.size() + (one ? " entry in " : " entries in ") + file + (one ? " looks" : " look")
                + " like rows of " + String.join(", ", lists) + ": run generate-page tidy-rows " + file
                + " to replace " + (one ? "it" : "them") + " with one element per control";
    }
}
