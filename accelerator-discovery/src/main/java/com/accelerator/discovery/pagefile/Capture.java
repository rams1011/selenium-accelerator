package com.accelerator.discovery.pagefile;

import com.accelerator.discovery.scan.ScanRequest;
import com.accelerator.discovery.scan.ScannedElement;
import com.accelerator.discovery.scan.Scanner;
import com.accelerator.discovery.support.Urls;
import com.accelerator.healing.Fingerprints;
import com.accelerator.healing.Healer;
import com.accelerator.locator.LocatorParser;
import com.accelerator.repository.ObjectRepository;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.WebElement;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Scans the open page and writes what it found to a page file, with the elements' fingerprints: the one step every
 * mode (single page, crawl, explore, watch) shares. Prints nothing of its own apart from the scan's dropped
 * locators; callers say what happened from the {@link Result}.
 */
public final class Capture {

    /**
     * What a capture did.
     *
     * @param elements     the elements written: all of them, or with {@code merged} only the new ones
     * @param merged       added to an existing file (false: the file was written anew, or printed)
     * @param printed      shown in the console, nothing written
     * @param fingerprints fingerprints saved
     * @param rowHint      with {@code merged}: what to say about entries the file has once per row, null for none
     * @param frames       the iframes elements were found in: name -> locator
     */
    public record Result(List<ScannedElement> elements, boolean merged, boolean printed, int fingerprints, String rowHint,
                  Map<String, String> frames) {

        /** Merged, and nothing was new. */
        public boolean nothingNew() {
            return merged && elements.isEmpty();
        }
    }

    private Capture() {
    }

    /**
     * Scans the open page as {@code request} says and writes, merges or prints the page file {@code file} of the page
     * {@code pageName} as {@code policy} says. A placeholder file is replaced, never merged into.
     */
    public static Result capture(WebDriver driver, String pageName, Path file, ScanRequest request, WritePolicy policy)
            throws IOException {
        Scanner.ScannedPage page = Scanner.scan(driver, request);
        return write(driver, driver.getCurrentUrl(), pageName, file, page.elements(), page.frames(), policy, request);
    }

    /**
     * Writes, merges or prints {@code elements} as {@link #capture} does; merging leaves only the new ones in it.
     * {@code driver} is null when the page isn't open any more: then there are no fingerprints and no row hint. No hint
     * either without a {@code request}: the elements weren't found by a scan of the page.
     */
    private static Result write(WebDriver driver, String url, String pageName, Path file, List<ScannedElement> elements,
                                Map<String, String> frames, WritePolicy policy, ScanRequest request) throws IOException {
        boolean merging = policy.merge() && Files.exists(file) && !PageFiles.placeholder(file);
        elements = CommonElements.leaveOut(driver, file, elements);   // the menu and header are in common.yaml
        String yaml;
        String rowHint = null;
        if (merging) {
            rowHint = driver == null || request == null ? null : RowEntries.hint(file.getFileName().toString(), RowEntries.find(driver,
                    com.accelerator.model.PageFileReader.read("page", Files.readString(file), file.toString()), request));
            yaml = PageFiles.merge(file, elements, frames);
            if (yaml == null) {
                return new Result(List.of(), true, policy.print(), 0, rowHint, frames);
            }
        } else {
            yaml = PageFiles.render(Urls.pattern(url), url, elements,
                    PageFiles.schemaReference(file.getParent()), frames);
        }
        if (policy.print()) {
            System.out.println(yaml);
            return new Result(elements, merging, true, 0, rowHint, frames);
        }
        PageFiles.write(file, yaml);
        int saved = driver == null ? 0 : fingerprints(driver, ObjectRepository.fileName(pageName), elements);
        return new Result(elements, merging, false, saved, rowHint, frames);
    }

    /**
     * Adds the elements inside the request's scope that aren't in the page file yet (a tab, dialog or panel opened
     * on the page). Returns them; null when the scope isn't on the page in this state.
     */
    public static Result addNew(WebDriver driver, String pageName, Path file, ScanRequest request, WritePolicy policy) throws IOException {
        try {
            return capture(driver, pageName, file, request, policy.merging(true));
        } catch (IllegalArgumentException e) {
            return null;   // the scope isn't there in this state
        }
    }

    /**
     * What {@link #addFound} did: how many elements were added, how many the file had, notes for the person, and the
     * name each element has in the file now, in the order they were given.
     */
    public record Found(int added, int already, List<String> notes, List<String> names) {
    }

    /**
     * Adds elements found earlier (the panel's list, see {@code PickPanel}) to the page file, as a pick does.
     * {@code driver} is null when {@code url} isn't the page that is open: the elements get no fingerprints then.
     */
    public static Found addFound(WebDriver driver, String url, String pageName, Path file, List<ScannedElement> elements,
                          Map<String, String> frames, WritePolicy policy) throws IOException {
        Map<String, String> inFile = new HashMap<>();
        if (Files.exists(file) && !PageFiles.placeholder(file)) {
            PageFiles.read(Files.readString(file, java.nio.charset.StandardCharsets.UTF_8)).elements()
                    .forEach((name, locators) -> locators.forEach(l -> inFile.putIfAbsent(l.trim(), name)));
        }
        List<String> notes = new ArrayList<>();
        List<ScannedElement> fresh = new ArrayList<>();
        Map<ScannedElement, String> already = new java.util.IdentityHashMap<>();
        for (ScannedElement e : elements) {
            String there = inFile.get(e.locators.get(0).trim());
            if (there == null) {
                fresh.add(e);
                continue;
            }
            already.put(e, there);
            if (!there.equals(e.name)) {
                notes.add("'" + e.name + "' is in the file already, as '" + there + "'");
            }
        }
        List<ScannedElement> left = new ArrayList<>(fresh);
        List<ScannedElement> written = fresh.isEmpty() ? List.of()
                : write(driver, url, pageName, file, fresh, frames, policy.merging(true), null).elements();
        left.removeAll(written);
        left.forEach(e -> notes.add("'" + e.name + "' was not added: the page file or common.yaml has it already"));
        List<String> names = elements.stream().map(e -> already.getOrDefault(e, e.name)).toList();   // made unique in the file
        return new Found(written.size(), already.size(), notes, names);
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
