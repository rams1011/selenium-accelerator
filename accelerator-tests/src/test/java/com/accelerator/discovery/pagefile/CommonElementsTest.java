package com.accelerator.discovery.pagefile;

import com.accelerator.discovery.options.ConsoleInput;
import com.accelerator.discovery.support.JavaNames;
import com.accelerator.model.PageFileReader;
import com.accelerator.model.PageModel;
import org.testng.Assert;
import org.testng.annotations.BeforeClass;
import org.testng.annotations.Test;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** generate-page common: what most page files share moves to common.yaml (no browser). */
@Test(singleThreaded = true)
public class CommonElementsTest {

    /** Where the suite keeps fingerprints (LocalSiteSetup): put back, or later tests write into the source tree. */
    private static String suiteStore;

    @BeforeClass
    public void rememberStore() {
        suiteStore = System.getProperty("healing.store");   // not at class load: that is before the suite sets it
    }

    private static void restoreStore() {
        if (suiteStore == null) {
            System.clearProperty("healing.store");
        } else {
            System.setProperty("healing.store", suiteStore);
        }
    }

    /** A page file with these element lines. */
    private static void page(Path dir, String stem, String... lines) throws Exception {
        Files.writeString(dir.resolve(stem + ".yaml"), "schemaVersion: 2\nurl: /" + stem + "\nelements:\n"
                + String.join("\n", lines) + "\n");
    }

    /** Fingerprints of a page: name -> {tag, text, href, x, y}. */
    private static void prints(Path store, String stem, Map<String, Object[]> byName) throws Exception {
        StringBuilder sb = new StringBuilder("{");
        for (Map.Entry<String, Object[]> e : byName.entrySet()) {
            Object[] v = e.getValue();
            sb.append(sb.length() > 1 ? "," : "").append('"').append(e.getKey()).append("\":{\"tag\":\"").append(v[0])
                    .append("\",\"text\":\"").append(v[1]).append("\",\"attrs\":{").append(v[2] == null ? "" : "\"href\":\"" + v[2] + "\"")
                    .append("},\"x\":").append(v[3]).append(",\"y\":").append(v[4]);
            if (v.length > 5) {   // w, h, parent
                sb.append(",\"w\":").append(v[5]).append(",\"h\":").append(v[6]).append(",\"parent\":\"").append(v[7]).append('"');
            }
            sb.append('}');
        }
        Files.createDirectories(store);
        Files.writeString(store.resolve(stem + ".json"), sb.append('}').toString());
    }

    private static String run(String... args) throws Exception {
        PrintStream console = System.out;
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        System.setOut(new PrintStream(bytes, true, StandardCharsets.UTF_8));
        try {
            Assert.assertEquals(CommonElements.run(args), 0, bytes.toString(StandardCharsets.UTF_8));
        } finally {
            System.setOut(console);
        }
        String out = bytes.toString(StandardCharsets.UTF_8);
        console.print(out);
        return out;
    }

    private static PageModel read(Path f) throws Exception {
        return PageFileReader.read("p", Files.readString(f), f.toString());
    }

    @Test
    public void whatEveryPageSharesMovesAndTheRestStays() throws Exception {
        Path root = Files.createTempDirectory("common");
        Path pages = Files.createDirectories(root.resolve("pages"));
        Path store = root.resolve("fingerprints");
        System.setProperty("healing.store", store.toString());
        String update = System.getProperty("healing.store.update");
        System.setProperty("healing.store.update", "true");   // other tests' scans turn it off for the JVM
        try {
            List<String> stems = List.of("s1-a", "s1-b", "s1-c", "s1-d", "s1-e");
            for (int i = 0; i < stems.size(); i++) {
                String s = stems.get(i);
                boolean renamed = s.equals("s1-c");
                List<String> lines = new ArrayList<>(List.of(
                        "  " + (renamed ? "Main PIM" : "PIM link") + ": text=PIM",
                        "  Save button: text=Save",
                        "  Help button: css=header > div > button   # REVIEW: position-based",
                        "  Button 2: css=#app > div > button   # REVIEW: position-based",
                        "  Edit row button: \"xpath=//tr[.//td[normalize-space()='${name}']]//button\"",
                        "  Heading " + i + ": text=Heading " + i));
                if (!s.equals("s1-e")) {
                    lines.add("  Search: css=input[placeholder='Search']");   // 4 of 5, no fingerprints
                }
                page(pages, s, lines.toArray(new String[0]));
                Map<String, Object[]> fp = new LinkedHashMap<>();
                fp.put(renamed ? "Main PIM" : "PIM link", new Object[]{"a", "PIM", "/pim", 10, 100});
                fp.put("Save button", new Object[]{"button", "Save", null, 300, 200 + 60 * i});   // moves around
                fp.put("Help button", new Object[]{"button", "", null, 900, 10});
                fp.put("Button 2", new Object[]{"button", i < 3 ? "Filter" : "Export", null, 500, 150});
                prints(store, s, fp);
            }
            Path a = pages.resolve("s1-a.yaml");
            String before = Files.readString(a);

            String dry = run("--common", pages.toString(), "--dry-run");
            Assert.assertEquals(Files.readString(a), before, "--dry-run writes nothing");
            Assert.assertFalse(Files.exists(pages.resolve("common.yaml")));
            Assert.assertTrue(dry.contains("would be removed"), dry);

            String out = run("--common", pages.toString());
            PageModel common = read(pages.resolve("common.yaml"));
            Assert.assertEquals(common.url(), null, "common.yaml has no url");
            Assert.assertTrue(common.elementNames().containsAll(List.of("PIM link", "Help button", "Search")), common.elementNames().toString());
            for (String stays : List.of("Save button", "Button 2", "Edit row button", "Main PIM")) {
                Assert.assertFalse(common.elementNames().contains(stays), stays + " in " + common.elementNames());
            }
            Assert.assertFalse(read(a).elementNames().contains("PIM link"), read(a).elementNames().toString());
            Assert.assertTrue(read(a).elementNames().containsAll(List.of("Save button", "Button 2", "Edit row button", "Heading 0")));
            Assert.assertTrue(read(pages.resolve("s1-c.yaml")).elementNames().contains("Main PIM"), "a renamed copy is kept");
            Assert.assertTrue(read(pages.resolve("s1-e.yaml")).elementNames().contains("Help button") == false);

            Assert.assertTrue(out.contains("kept 'Main PIM' in s1-c.yaml: the same element as 'PIM link'"), out);
            Assert.assertTrue(out.matches("(?s).*'Save button'.*at a different place on 4 page\\(s\\).*"), out);
            Assert.assertTrue(out.matches("(?s).*'Button 2'.*position-based, and different text or link on 2 page\\(s\\).*"), out);
            Assert.assertTrue(out.contains("(position-based, the same place on every page)"), out);
            Assert.assertTrue(Files.readString(store.resolve("common.json")).contains("\"PIM link\""), "fingerprints copied");
            Assert.assertTrue(Files.readString(pages.resolve("common.yaml")).contains("Help button: css=header > div > button   # REVIEW: position-based"),
                    "the entry is copied as the file has it");

            Assert.assertTrue(run("--common", pages.toString()).contains("Nothing to move"), "a second run moves nothing");
        } finally {
            restoreStore();
            if (update == null) {
                System.clearProperty("healing.store.update");
            } else {
                System.setProperty("healing.store.update", update);
            }
        }
    }

    @Test
    public void anExistingCommonFileIsKeptAndNotDuplicated() throws Exception {
        Path root = Files.createTempDirectory("common-known");
        Path pages = Files.createDirectories(root.resolve("pages"));
        System.setProperty("healing.store", root.resolve("fingerprints").toString());
        try {
            Files.writeString(pages.resolve("common.yaml"), "schemaVersion: 2\nelements:\n  PIM link: text=PIM\n  Admin link: css=a.admin\n");
            for (String s : List.of("s2-a", "s2-b", "s2-c")) {
                page(pages, s, "  PIM link: text=PIM", "  Admin link: text=Admin", "  Own: text=" + s);
            }
            String out = run("--common", pages.toString());
            String common = Files.readString(pages.resolve("common.yaml"));
            Assert.assertEquals(common, "schemaVersion: 2\nelements:\n  PIM link: text=PIM\n  Admin link: css=a.admin\n", "unchanged");
            Assert.assertTrue(out.contains("already in common.yaml"), out);
            Assert.assertTrue(out.contains("common.yaml has 'Admin link' with another locator"), out);
            PageModel b = read(pages.resolve("s2-b.yaml"));
            Assert.assertEquals(b.elementNames(), java.util.Set.of("Admin link", "Own"), b.elementNames().toString());
        } finally {
            restoreStore();
        }
    }

    @Test
    public void pageObjectCallsAndQuotedPageNamesAreListed() throws Exception {
        Path root = Files.createTempDirectory("common-callers");
        Path pages = Files.createDirectories(root.resolve("pages"));
        System.setProperty("healing.store", root.resolve("fingerprints").toString());
        try {
            for (String s : List.of("s3-a", "s3-b", "s3-c")) {
                page(pages, s, "  PIM link: text=PIM");
            }
            CommonElements.Plan plan = CommonElements.find(pages, null);
            String cls = JavaNames.identifier("s3-a", true) + "Page";
            List<String> found = CommonElements.callers(plan, Map.of(
                    Path.of("ATest.java"), "new " + cls + "().clickPimLink();",
                    Path.of("BTest.java"), "page.common().clickPimLink(); // " + cls,
                    Path.of("c.feature"), "When I click \"S3 A > PIM link\""));
            Assert.assertTrue(found.contains("ATest.java calls clickPimLink() on the page: use common().clickPimLink() there"), found.toString());
            Assert.assertTrue(found.stream().noneMatch(f -> f.startsWith("BTest.java")), "common() already: " + found);
            Assert.assertTrue(found.contains("c.feature names \"S3 A > PIM link\": write \"PIM link\" there"), found.toString());
        } finally {
            restoreStore();
        }
    }

    @Test
    public void oneElementWrittenDifferentlyOnSomePagesIsGrouped() throws Exception {
        Path root = Files.createTempDirectory("common-alike");
        Path pages = Files.createDirectories(root.resolve("pages"));
        Path store = root.resolve("fingerprints");
        System.setProperty("healing.store", store.toString());
        try {
            List<String> stems = List.of("s4-a", "s4-b", "s4-c", "s4-d", "s4-e");
            for (int i = 0; i < stems.size(); i++) {
                String s = stems.get(i);
                boolean adminPage = i >= 3;   // a heading says Admin too: the scanner needed the stricter locator
                page(pages, s,
                        "  Admin link: " + (adminPage ? "xpath=//a[normalize-space()='Admin']" : "text=Admin"),
                        "  Vendor link: text=Vendor Inc",
                        "  Sign out: " + (i % 2 == 0 ? "css=#logout" : "css=a.logout"));
                Map<String, Object[]> fp = new LinkedHashMap<>();
                // text=Admin finds the span in the link, the xpath the link around it
                fp.put("Admin link", adminPage ? new Object[]{"a", "Admin", "/admin", 0, 158, 240, 40, "li"}
                        : new Object[]{"span", "Admin", null, 46, 167, 50, 20, "a"});
                fp.put("Vendor link", new Object[]{"a", "Vendor Inc", "https://vendor.example", 40, 600 + 90 * i});   // a footer
                prints(store, s, fp);
            }
            String out = run("--common", pages.toString());
            PageModel common = read(pages.resolve("common.yaml"));
            Assert.assertEquals(common.locators("Admin link").get(0), "xpath=//a[normalize-space()='Admin']",
                    "the locator that finds it on every page: " + out);
            Assert.assertTrue(common.elementNames().contains("Vendor link"), "a footer link lower on longer pages: " + out);
            for (String s : stems) {
                Assert.assertFalse(read(pages.resolve(s + ".yaml")).elementNames().contains("Admin link"), s + ": " + out);
            }
            Assert.assertTrue(out.matches("(?s).*'Sign out'.*written with 2 different locators.*"), out);
            Assert.assertEquals(CommonElements.textOf("xpath=//a[normalize-space()='Admin']"), "Admin");
            Assert.assertEquals(CommonElements.textOf("link=Admin"), "Admin");
            Assert.assertNull(CommonElements.textOf("css=a.admin"));
        } finally {
            restoreStore();
        }
    }

    @Test
    public void howManyPagesMeansShared() {
        Assert.assertEquals(CommonElements.threshold(null, 23), 19);
        Assert.assertEquals(CommonElements.threshold(null, 3), 3);
        Assert.assertEquals(CommonElements.threshold("70%", 10), 7);
        Assert.assertEquals(CommonElements.threshold("5", 10), 5);
        Assert.assertThrows(IllegalArgumentException.class, () -> CommonElements.threshold("most", 10));
    }

    /** At the end of watch and pick: asked once something was written, and moved only on a yes. */
    @Test
    public void theOfferAtTheEndMovesOnlyOnYes() throws Exception {
        Path root = Files.createTempDirectory("common-offer");
        Path pages = Files.createDirectories(root.resolve("pages"));
        System.setProperty("healing.store", root.resolve("fingerprints").toString());
        try {
            for (String s : List.of("o1-a", "o1-b", "o1-c")) {
                page(pages, s, "  PIM link: text=PIM", "  " + s + " field: id=" + s);
            }
            long now = System.currentTimeMillis();
            Path common = pages.resolve("common.yaml");
            Assert.assertEquals(offer(pages, now + 60_000, "y", true), "", "nothing written since: not asked");
            String piped = offer(pages, now - 60_000, "y", false);
            Assert.assertTrue(piped.contains("run generate-page common") && !piped.contains("[y/N]"), piped);
            for (String answer : List.of("n", "", "q")) {
                Assert.assertTrue(offer(pages, now - 60_000, answer, true).contains("Nothing moved"), answer);
            }
            Assert.assertFalse(Files.exists(common));

            String out = offer(pages, now - 60_000, "Y", true);
            Assert.assertTrue(out.contains("'PIM link'") && out.contains("Move it to common.yaml and remove it from 3 page file(s)? [y/N]"), out);
            Assert.assertEquals(read(common).elementNames(), java.util.Set.of("PIM link"));
            Assert.assertEquals(read(pages.resolve("o1-a.yaml")).elementNames(), java.util.Set.of("o1-a field"));
            Assert.assertEquals(offer(pages, now - 60_000, "y", true), "", "nothing left to move");
        } finally {
            restoreStore();
        }
    }

    /** A q typed while the browser still opens isn't lost. */
    @Test
    public void whatIsTypedBeforeAnyoneListensCounts() throws Exception {
        ConsoleInput input = new ConsoleInput(new java.io.ByteArrayInputStream("q\n".getBytes(StandardCharsets.UTF_8)), true);
        Thread.sleep(300);   // read, with nobody listening yet
        List<String> lines = new java.util.concurrent.CopyOnWriteArrayList<>();
        input.onLine(lines::add);
        Assert.assertEquals(lines, List.of("q"));
        Assert.assertFalse(input.yes("After the end of the input?"), "nobody can answer: no");
    }

    /** Offers with this typed as the answer once the question is shown; what was typed before isn't the answer. */
    private static String offer(Path dir, long since, String answer, boolean interactive) throws Exception {
        PrintStream console = System.out;
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        java.io.PipedOutputStream keys = new java.io.PipedOutputStream();
        ConsoleInput input = new ConsoleInput(new java.io.PipedInputStream(keys), interactive);
        java.util.concurrent.CountDownLatch before = new java.util.concurrent.CountDownLatch(1);
        input.onLine(line -> before.countDown());
        keys.write("yes\n".getBytes(StandardCharsets.UTF_8));
        keys.flush();
        Assert.assertTrue(before.await(5, java.util.concurrent.TimeUnit.SECONDS));
        System.setOut(new PrintStream(bytes, true, StandardCharsets.UTF_8));
        try {
            Thread person = new Thread(() -> {
                try {
                    for (int i = 0; i < 100 && !bytes.toString(StandardCharsets.UTF_8).contains("[y/N]"); i++) {
                        Thread.sleep(20);
                    }
                    keys.write((answer + "\n").getBytes(StandardCharsets.UTF_8));
                    keys.close();
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            });
            person.start();
            CommonElements.offer(dir, since, input);
            person.join();
        } finally {
            System.setOut(console);
        }
        return bytes.toString(StandardCharsets.UTF_8);
    }
}
