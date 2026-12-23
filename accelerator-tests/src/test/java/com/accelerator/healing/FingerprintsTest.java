package com.accelerator.healing;

import org.testng.Assert;
import org.testng.annotations.AfterMethod;
import org.testng.annotations.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** When a test run rewrites a page's fingerprint file. Runs single-threaded: it changes healing.store. */
public class FingerprintsTest {

    private String savedStore;

    @AfterMethod(alwaysRun = true)
    public void restore() {
        Fingerprints.clear();
        if (savedStore == null) {
            System.clearProperty("healing.store");
        } else {
            System.setProperty("healing.store", savedStore);
        }
    }

    private Path store() throws Exception {
        savedStore = System.getProperty("healing.store");
        Path dir = Files.createTempDirectory("fingerprints");
        System.setProperty("healing.store", dir.toString());
        Fingerprints.clear();
        return dir;
    }

    /** A fingerprint as the browser returns it: whole numbers are Longs. */
    private static Map<String, Object> fromBrowser(long x, long y, String text) {
        Map<String, Object> fp = new HashMap<>();
        fp.put("tag", "button");
        fp.put("text", text);
        fp.put("index", 0L);
        fp.put("classes", List.of("btn"));
        fp.put("attrs", Map.of("tabindex", 1L));
        fp.put("x", x);
        fp.put("y", y);
        fp.put("w", 80L);
        fp.put("h", 36L);
        return fp;
    }

    @Test
    public void numbersReadFromTheFileEqualTheBrowsersLongs() {
        Map<String, Object> file = new HashMap<>(fromBrowser(10, 20, "Go"));
        file.put("index", 0);
        file.put("attrs", Map.of("tabindex", 1));
        Assert.assertTrue(Fingerprints.same(file, fromBrowser(12, 25, "Go")));
        Assert.assertFalse(Fingerprints.same(file, fromBrowser(10, 20, "Stop")), "the text changed");
        Assert.assertFalse(Fingerprints.same(file, fromBrowser(10, 80, "Go")), "moved 60 px");
    }

    @Test
    public void aRunThatOnlyNudgesElementsLeavesTheFileAlone() throws Exception {
        Path dir = store();
        Fingerprints.put("login", "Go button", fromBrowser(799, 401, "Go"));
        Fingerprints.save();
        Path file = dir.resolve("login.json");
        String written = Files.readString(file);

        Fingerprints.clear();   // the next run reads the file back: its numbers are Integers now
        Fingerprints.put("login", "Go button", fromBrowser(790, 420, "Go"));
        Fingerprints.save();
        Assert.assertEquals(Files.readString(file), written, "a 9/19 px shift is not a change");

        Fingerprints.put("login", "Go button", fromBrowser(790, 420, "Sign in"));
        Fingerprints.save();
        Assert.assertTrue(Files.readString(file).contains("Sign in"), "a changed text is written");
    }
}
