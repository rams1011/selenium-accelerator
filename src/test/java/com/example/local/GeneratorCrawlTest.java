package com.example.local;

import org.testng.Assert;
import org.testng.annotations.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

/** --crawl against the local site: one page file per page reached from the home page. */
@Test(singleThreaded = true)   // runs change system properties (summary.dir) that the report test reads
public class GeneratorCrawlTest {

    /** -D options of a generator run stay set in this JVM: keep reports of later tests in target/. */
    @org.testng.annotations.AfterMethod(alwaysRun = true)
    public void restoreReportFolder() {
        System.clearProperty("summary.dir");
    }

    @Test
    public void crawlReportAndSavedUrls() throws Exception {
        Path out = Files.createTempDirectory("crawl");
        Path reports = Files.createTempDirectory("reports");
        Path saved = reports.resolve("kept/urls.txt");
        int exit = (int) invoke("--url", "/home.html", "--name", "Home", "--crawl", "--max-pages", "1",
                "--save-urls", saved.toString(), "--out", out.toString(),
                "-Dhealing.store.update=false", "-Dsummary.dir=" + reports);
        Assert.assertEquals(exit, 0);

        String report = Files.readString(reports.resolve("crawl-report.md"));
        Assert.assertTrue(report.contains("/home.html | start | Home |"), report);
        Assert.assertTrue(report.contains("| written: "), report);
        Assert.assertTrue(report.contains("## Found but not visited (--max-pages)"), report);
        Assert.assertTrue(report.contains("/items.html (link on "), "how the leftover page was found: " + report);
        Assert.assertTrue(report.contains("/files/report.csv | link on ") && report.contains("sign-out, delete or download"), report);

        String list = Files.readString(saved);
        Assert.assertEquals(list, Files.readString(reports.resolve("crawl-urls.txt")), "--save-urls has the same list");
        Assert.assertTrue(list.lines().anyMatch(l -> l.endsWith("/home.html") && !l.startsWith("#")), list);
        Assert.assertTrue(list.lines().anyMatch(l -> l.startsWith("# ") && l.endsWith("/items.html")), "leftovers as comments: " + list);

        // The saved list is input for the next run: the same pages, merged
        int again = (int) invoke("--urls", saved.toString(), "--merge", "--out", out.toString(),
                "-Dhealing.store.update=false", "-Dsummary.dir=" + reports);
        Assert.assertEquals(again, 0);
        String second = Files.readString(reports.resolve("crawl-report.md"));
        Assert.assertTrue(second.contains("| list urls.txt | Home |") && second.contains("merged: nothing new"), second);
    }

    @Test
    public void crawlWritesAPageFilePerPage() throws Exception {
        Path out = Files.createTempDirectory("crawl");
        int exit = (int) invoke("--url", "/home.html", "--name", "Home", "--crawl", "--max-pages", "3",
                "--out", out.toString(), "-Dhealing.store.update=false");
        Assert.assertEquals(exit, 0);
        List<String> files = files(out);
        Assert.assertTrue(files.contains("home.yaml"), files.toString());
        Assert.assertTrue(files.contains("items.yaml"), "the Items link was followed: " + files);
        Assert.assertFalse(files.stream().anyMatch(f -> f.contains("report")), "downloads are not followed: " + files);
        String items = Files.readString(out.resolve("items.yaml"));
        Assert.assertTrue(items.contains("url: /items.html"), items);
        Assert.assertTrue(items.startsWith("# yaml-language-server: $schema="), "schema line for IDE autocomplete");
    }

    @Test
    public void scopeLimitsTheScanNotTheLinks() throws Exception {
        Path out = Files.createTempDirectory("crawl");
        // Every page has an h1 but no links in it: the Items link outside it is still followed
        invoke("--url", "/home.html", "--name", "Home", "--crawl", "--scope", "h1", "--max-pages", "3",
                "--out", out.toString(), "-Dhealing.store.update=false");
        Assert.assertTrue(files(out).contains("items.yaml"), files(out).toString());
        Assert.assertFalse(Files.readString(out.resolve("home.yaml")).contains("Items"), "the scan stayed inside --scope");
    }

    @Test
    public void pagesWithoutTheScopeAreSkippedNotFatal() throws Exception {
        Path out = Files.createTempDirectory("crawl");
        // Only home.html has #who: Items is visited but skipped, and the crawl finishes normally
        int exit = (int) invoke("--url", "/home.html", "--name", "Home", "--crawl", "--scope", "#who", "--max-pages", "3",
                "--out", out.toString(), "-Dhealing.store.update=false");
        Assert.assertEquals(exit, 0);
        Assert.assertEquals(files(out), List.of("home.yaml"));
    }

    @Test
    public void followLimitsTheLinks() throws Exception {
        Path out = Files.createTempDirectory("crawl");
        // Only the download link is inside #download, and downloads aren't followed: one page only
        invoke("--url", "/home.html", "--name", "Home", "--crawl", "--follow", "#download", "--max-pages", "3",
                "--out", out.toString(), "-Dhealing.store.update=false");
        Assert.assertEquals(files(out), List.of("home.yaml"));
    }

    @Test
    public void urlListFromAnotherTool() throws Exception {
        Path out = Files.createTempDirectory("crawl");
        Path list = Files.createTempFile("urls", ".txt");
        Files.writeString(list, """
                # e.g. exported from OWASP ZAP or Katana
                /widgets.html
                /shadow.html
                /widgets.html?tab=2
                https://elsewhere.example/page
                /files/report.csv
                """);
        int exit = (int) invoke("--urls", list.toString(), "--out", out.toString(), "-Dhealing.store.update=false");
        Assert.assertEquals(exit, 0);
        // No --url: the first listed page is opened first. Duplicates, other sites and downloads are left out.
        Assert.assertEquals(files(out), List.of("shadow.yaml", "widgets.yaml"));
    }

    @Test
    public void sitemapWithSignInPage() throws Exception {
        Path out = Files.createTempDirectory("crawl");
        // --url is the page where sign-in actions would run; it is scanned too, then the sitemap's pages
        int exit = (int) invoke("--url", "/home.html", "--name", "Home", "--sitemap", "--out", out.toString(),
                "-Dhealing.store.update=false");
        Assert.assertEquals(exit, 0);
        Assert.assertEquals(files(out), List.of("home.yaml", "shadow.yaml", "widgets.yaml"));
    }

    @Test
    public void listedPagesAreNotFollowedWithoutCrawl() throws Exception {
        Path out = Files.createTempDirectory("crawl");
        Path list = Files.createTempFile("urls", ".txt");
        Files.writeString(list, "/home.html\n");
        invoke("--urls", list.toString(), "--out", out.toString(), "-Dhealing.store.update=false");
        Assert.assertEquals(files(out), List.of("home.yaml"), "the Items link on home is not followed");
        Path out2 = Files.createTempDirectory("crawl");
        invoke("--urls", list.toString(), "--crawl", "--out", out2.toString(), "-Dhealing.store.update=false");
        Assert.assertTrue(files(out2).contains("items.yaml"), "with --crawl it is: " + files(out2));
    }

    @Test
    public void exploreFindsPagesAndStatesWithoutLinks() throws Exception {
        Path out = Files.createTempDirectory("explore");
        int dangerBefore = LocalSite.DANGEROUS_CLICKS.get();
        int notesBefore = LocalSite.NOTE_POSTS.get();
        int exit = (int) invoke("--url", "/app/home", "--name", "App Home", "--explore", "--max-pages", "6",
                "--out", out.toString(), "-Dhealing.store.update=false");
        Assert.assertEquals(exit, 0);

        // Pages reached only through buttons and client-side routes; order 18 is the same page as order 17
        Assert.assertEquals(files(out), List.of("app-home.yaml", "app-orders-details.yaml", "app-orders.yaml", "app-reports.yaml"));
        String home = Files.readString(out.resolve("app-home.yaml"));
        Assert.assertTrue(home.contains("Time zone"), "the Preferences tab's fields were added: " + home);
        Assert.assertTrue(home.contains("Search help"), "the Help dialog's field was added: " + home);
        Assert.assertEquals(LocalSite.DANGEROUS_CLICKS.get(), dangerBefore, "Delete account and Sign out were never clicked");
        Assert.assertEquals(LocalSite.NOTE_POSTS.get(), notesBefore, "the form was never submitted");
    }

    @Test
    public void exploreKeepsToTheMaxPages() throws Exception {
        Path out = Files.createTempDirectory("explore");
        invoke("--url", "/app/home", "--name", "App Home", "--explore", "--max-pages", "1",
                "--out", out.toString(), "-Dhealing.store.update=false");
        Assert.assertEquals(files(out), List.of("app-home.yaml"));
    }

    private static List<String> files(Path dir) throws Exception {
        try (Stream<Path> s = Files.list(dir)) {
            return s.map(p -> p.getFileName().toString()).sorted().toList();
        }
    }

    /** PageGenerator.run is package-private: call it the way generate-page.ps1 would, without System.exit. */
    private static Object invoke(String... args) throws Exception {
        var run = Class.forName("com.accelerator.generator.PageGenerator").getDeclaredMethod("run", String[].class);
        run.setAccessible(true);
        return run.invoke(null, (Object) args);
    }
}
