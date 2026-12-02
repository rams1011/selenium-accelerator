package com.example.local;

import org.testng.Assert;
import org.testng.annotations.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

/** --crawl against the local site: one page file per page reached from the home page. */
public class GeneratorCrawlTest {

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
