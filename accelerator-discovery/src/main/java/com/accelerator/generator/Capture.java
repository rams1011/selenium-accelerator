package com.accelerator.generator;

import com.accelerator.locator.LocatorParser;
import com.accelerator.repository.ObjectRepository;
import com.accelerator.healing.Fingerprints;
import com.accelerator.healing.Healer;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.WebElement;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * Scans the open page and writes what it found to a page file, with the elements' fingerprints: the one step every
 * mode (single page, crawl, explore, watch) shares. Prints nothing of its own apart from the scan's dropped
 * locators; callers say what happened from the {@link Result}.
 */
final class Capture {

    /**
     * What a capture did.
     *
     * @param elements     the elements written: all of them, or with {@code merged} only the new ones
     * @param merged       added to an existing file (false: the file was written anew, or printed)
     * @param printed      shown in the console, nothing written
     * @param fingerprints fingerprints saved
     */
    record Result(List<ScannedElement> elements, boolean merged, boolean printed, int fingerprints) {

        /** Merged, and nothing was new. */
        boolean nothingNew() {
            return merged && elements.isEmpty();
        }
    }

    private Capture() {
    }

    /**
     * Scans the open page as {@code request} says and writes, merges or prints the page file {@code file} of the page
     * {@code pageName} as {@code policy} says. A placeholder file is replaced, never merged into.
     */
    static Result capture(WebDriver driver, String pageName, Path file, ScanRequest request, WritePolicy policy)
            throws IOException {
        Scanner.ScannedPage page = Scanner.scan(driver, request);
        List<ScannedElement> elements = page.elements();
        boolean merging = policy.merge() && Files.exists(file) && !PageFiles.placeholder(file);
        String yaml;
        if (merging) {
            yaml = PageFiles.merge(file, elements, page.frames());
            if (yaml == null) {
                return new Result(List.of(), true, policy.print(), 0);
            }
        } else {
            yaml = PageFiles.render(Urls.pattern(driver.getCurrentUrl()), driver.getCurrentUrl(), elements,
                    PageFiles.schemaReference(file.getParent()), page.frames());
        }
        if (policy.print()) {
            System.out.println(yaml);
            return new Result(elements, merging, true, 0);
        }
        PageFiles.write(file, yaml);
        int saved = fingerprints(driver, ObjectRepository.fileName(pageName), elements);
        return new Result(elements, merging, false, saved);
    }

    /**
     * Adds the elements inside the request's scope that aren't in the page file yet (a tab, dialog or panel opened
     * on the page). Returns how many; 0 when the scope isn't on the page in this state.
     */
    static int addNew(WebDriver driver, String pageName, Path file, ScanRequest request, WritePolicy policy) throws IOException {
        try {
            return capture(driver, pageName, file, request, policy.merging(true)).elements().size();
        } catch (IllegalArgumentException e) {
            return 0;   // the scope isn't there in this state
        }
    }

    /** Records the fingerprint of every element written, so tests can heal them later. Returns how many. */
    private static int fingerprints(WebDriver driver, String pageFile, List<ScannedElement> elements) {
        int saved = 0;
        for (ScannedElement e : elements) {
            if (!e.params.isEmpty() || e.frame != null) {
                continue;   // one element per row, or inside an iframe: nothing the healer can find yet
            }
            try {
                List<WebElement> found = driver.findElements(LocatorParser.parse(e.locators.get(0)));
                if (found.size() == 1) {
                    Map<String, Object> fp = Healer.capture(driver, found.get(0));
                    if (fp != null) {
                        Fingerprints.put(pageFile, e.name, fp);
                        saved++;
                    }
                }
            } catch (org.openqa.selenium.WebDriverException ex) {
                // e.g. inside a shadow root the healer's script can't describe: the element just has no fingerprint
            }
        }
        Fingerprints.save();
        return saved;
    }
}
