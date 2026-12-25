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
import java.util.ArrayList;
import java.util.HashMap;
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
     * @param rowHint      with {@code merged}: what to say about entries the file has once per row, null for none
     */
    record Result(List<ScannedElement> elements, boolean merged, boolean printed, int fingerprints, String rowHint) {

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
        return write(driver, driver.getCurrentUrl(), pageName, file, page.elements(), page.frames(), policy, request);
    }

    /**
     * Writes, merges or prints {@code elements} as {@link #capture} does; merging leaves only the new ones in it.
     * {@code driver} is null when the page isn't open any more: then there are no fingerprints and no row hint.
     */
    private static Result write(WebDriver driver, String url, String pageName, Path file, List<ScannedElement> elements,
                                Map<String, String> frames, WritePolicy policy, ScanRequest request) throws IOException {
        boolean merging = policy.merge() && Files.exists(file) && !PageFiles.placeholder(file);
        elements = CommonElements.leaveOut(driver, file, elements);   // the menu and header are in common.yaml
        String yaml;
        String rowHint = null;
        if (merging) {
            rowHint = driver == null ? null : RowEntries.hint(file.getFileName().toString(), RowEntries.find(driver,
                    com.accelerator.model.PageFileReader.read("page", Files.readString(file), file.toString()), request));
            yaml = PageFiles.merge(file, elements, frames);
            if (yaml == null) {
                return new Result(List.of(), true, policy.print(), 0, rowHint);
            }
        } else {
            yaml = PageFiles.render(Urls.pattern(url), url, elements,
                    PageFiles.schemaReference(file.getParent()), frames);
        }
        if (policy.print()) {
            System.out.println(yaml);
            return new Result(elements, merging, true, 0, rowHint);
        }
        PageFiles.write(file, yaml);
        int saved = driver == null ? 0 : fingerprints(driver, ObjectRepository.fileName(pageName), elements);
        return new Result(elements, merging, false, saved, rowHint);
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

    /**
     * One element, or one container ({@code all}), the person picked in --watch: its number in the page's
     * {@code data-acc-pick} / {@code data-acc-pick-all} marker and the name the browser showed for it.
     */
    record PickItem(String n, boolean all, String label) {
    }

    /** What a pick added: how many elements, and a line for each pick (added, already there, not added, weak). */
    record PickOutcome(int added, int already, List<String> notes) {
    }

    /**
     * Adds the elements the person picked (marked in the page by watch.js) to the page file: the scanner's names and
     * locators, merged like a capture, with fingerprints. A picked element is kept even where a scan leaves it out
     * (inside a table, a repeated card, plain text). Creates the file when there is none yet.
     */
    static PickOutcome addPicked(WebDriver driver, String pageName, Path file, ScanRequest base, List<PickItem> items,
                                 WritePolicy policy) throws IOException {
        List<ScannedElement> scanned = new ArrayList<>();
        Map<String, String> frames = Map.of();
        if (items.stream().anyMatch(i -> !i.all())) {
            scanned.addAll(Scanner.scan(driver, base.picked("[data-acc-pick]")).elements());
        }
        for (PickItem item : items) {
            if (!item.all()) {
                continue;
            }
            try {
                List<ScannedElement> inside = Scanner.scan(driver, base.container("[data-acc-pick-all=\"" + item.n() + "\"]")).elements();
                inside.forEach(e -> e.pick = "all:" + item.n());
                scanned.addAll(inside);
            } catch (IllegalArgumentException e) {
                // the container went away: reported below as not added
            }
        }
        // the same element picked twice (alone and inside a container, or in two rows): once
        Map<String, ScannedElement> firsts = new HashMap<>();
        Map<String, ScannedElement> twins = new HashMap<>();
        scanned.removeIf(e -> {
            ScannedElement first = firsts.putIfAbsent(e.locators.get(0).trim(), e);
            if (first != null) {
                twins.put(e.pick, first);
            }
            return first != null;
        });
        // the names the file already has for these elements, by locator
        Map<String, String> inFile = new HashMap<>();
        boolean exists = Files.exists(file) && !PageFiles.placeholder(file);
        if (exists) {
            PageFiles.read(Files.readString(file, java.nio.charset.StandardCharsets.UTF_8)).elements()
                    .forEach((name, locators) -> locators.forEach(l -> inFile.putIfAbsent(l.trim(), name)));
        }
        Map<ScannedElement, String> already = new java.util.IdentityHashMap<>();
        for (ScannedElement e : scanned) {
            String name = inFile.get(e.locators.get(0).trim());
            if (name != null) {
                already.put(e, name);
            }
        }
        List<ScannedElement> fresh = new ArrayList<>(scanned);
        fresh.removeIf(already::containsKey);
        List<ScannedElement> written = fresh.isEmpty() ? List.of()
                : write(driver, driver.getCurrentUrl(), pageName, file, fresh, frames, policy.merging(true), base).elements();

        List<String> notes = new ArrayList<>();
        int added = 0;
        for (PickItem item : items) {
            String key = item.all() ? "all:" + item.n() : item.n();
            List<ScannedElement> mine = scanned.stream().filter(e -> key.equals(e.pick)).toList();
            List<ScannedElement> mineAdded = written.stream().filter(e -> key.equals(e.pick)).toList();
            added += mineAdded.size();
            if (mine.isEmpty() && twins.containsKey(key)) {
                notes.add("'" + item.label() + "' is the same element as '" + twins.get(key).name + "', picked too");
                continue;
            }
            if (mine.isEmpty()) {
                notes.add("'" + item.label() + "' not added: it had gone when it was scanned, or no locator finds only it"
                        + (item.all() ? " (nothing inside it either)" : ""));
                continue;
            }
            if (item.all()) {
                long there = mine.stream().filter(already::containsKey).count();
                notes.add(mineAdded.size() + " added from inside '" + item.label() + "'"
                        + (there > 0 ? ", " + there + " already in the file" : ""));
            } else if (already.containsKey(mine.get(0))) {
                notes.add("'" + item.label() + "' is already in the file as '" + already.get(mine.get(0)) + "'");
            } else if (!mineAdded.isEmpty()) {
                notes.add("added '" + mineAdded.get(0).name + "'");
            } else {
                notes.add("'" + item.label() + "' not added: the file has it already");
            }
            for (ScannedElement e : mineAdded) {
                if ("weak".equals(e.quality)) {
                    notes.add("'" + e.name + "' has only a positional locator (weak): check it, or pick something"
                            + " with an id, label or text around it");
                }
            }
        }
        return new PickOutcome(added, already.size(), notes);
    }

    /** What {@link #addFound} did: how many elements were added, how many the file had, and notes for the person. */
    record Found(int added, int already, List<String> notes) {
    }

    /**
     * Adds elements found earlier (the panel's list, see {@link PickPanel}) to the page file, as a pick does.
     * {@code driver} is null when {@code url} isn't the page that is open: the elements get no fingerprints then.
     */
    static Found addFound(WebDriver driver, String url, String pageName, Path file, List<ScannedElement> elements,
                          Map<String, String> frames, WritePolicy policy) throws IOException {
        Map<String, String> inFile = new HashMap<>();
        if (Files.exists(file) && !PageFiles.placeholder(file)) {
            PageFiles.read(Files.readString(file, java.nio.charset.StandardCharsets.UTF_8)).elements()
                    .forEach((name, locators) -> locators.forEach(l -> inFile.putIfAbsent(l.trim(), name)));
        }
        List<String> notes = new ArrayList<>();
        List<ScannedElement> fresh = new ArrayList<>();
        int already = 0;
        for (ScannedElement e : elements) {
            String there = inFile.get(e.locators.get(0).trim());
            if (there == null) {
                fresh.add(e);
                continue;
            }
            already++;
            if (!there.equals(e.name)) {
                notes.add("'" + e.name + "' is in the file already, as '" + there + "'");
            }
        }
        List<ScannedElement> written = fresh.isEmpty() ? List.of()
                : write(driver, url, pageName, file, fresh, frames, policy.merging(true), null).elements();
        return new Found(written.size(), already, notes);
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
