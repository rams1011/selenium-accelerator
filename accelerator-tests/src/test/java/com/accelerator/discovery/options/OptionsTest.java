package com.accelerator.discovery.options;

import org.testng.Assert;
import org.testng.annotations.Test;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/** The command line is read once: nothing changes the options afterwards. */
public class OptionsTest {

    private static final Path SOURCES = Path.of("..", "accelerator-discovery", "src", "main", "java", "com", "accelerator", "generator");

    @Test
    public void onlyTheParserSetsOptions() throws IOException {
        List<String> fields = new ArrayList<>();
        for (Field f : Options.class.getDeclaredFields()) {
            if (!Modifier.isStatic(f.getModifiers())) {
                fields.add(f.getName());
            }
        }
        Pattern assignment = Pattern.compile("\\bo\\.(" + String.join("|", fields) + ")\\s*(=(?!=)|\\+=|-=|\\+\\+)");
        List<String> found = new ArrayList<>();
        try (Stream<Path> files = Files.list(SOURCES)) {
            for (Path file : files.filter(p -> p.toString().endsWith(".java")).toList()) {
                // CrawlConfig is part of the parsing: Options.parse applies crawl.yaml before it returns
                if (List.of("Options.java", "CrawlConfig.java").contains(file.getFileName().toString())) {
                    continue;
                }
                List<String> lines = Files.readAllLines(file);
                for (int i = 0; i < lines.size(); i++) {
                    if (assignment.matcher(lines.get(i)).find()) {
                        found.add(file.getFileName() + ":" + (i + 1) + ": " + lines.get(i).trim());
                    }
                }
            }
        }
        Assert.assertEquals(found, List.of(), "options changed outside Options.parse");
    }

    @Test
    public void aListOrAWatchHasNoPageLimitUnlessOneIsGiven() {
        Assert.assertEquals(Options.parse(new String[]{"--url", "/", "--watch"}).maxPages, Integer.MAX_VALUE);
        Assert.assertEquals(Options.parse(new String[]{"--url", "/", "--watch", "--max-pages", "3"}).maxPages, 3);
        Assert.assertEquals(Options.parse(new String[]{"--url", "/", "--crawl"}).maxPages, 10);
        Assert.assertEquals(Options.parse(new String[]{"--sitemap", "--crawl"}).maxPages, 10);
    }

    @Test
    public void wrongCombinationsAreRejected() {
        Assert.expectThrows(IllegalArgumentException.class, () -> Options.parse(new String[]{"--url", "/", "--name", "A", "--merge", "--force"}));
        Assert.expectThrows(IllegalArgumentException.class, () -> Options.parse(new String[]{"--url", "/", "--watch", "--crawl"}));
        Assert.expectThrows(IllegalArgumentException.class, () -> Options.parse(new String[]{"--url", "/"}));
        Assert.expectThrows(IllegalArgumentException.class, () -> Options.parse(new String[]{"--url", "/", "--name", "A", "--bogus"}));
    }

    @Test
    public void aCrawlConfigSetsWhatTheCommandLineDoesNot() throws IOException {
        Path config = Files.createTempFile("crawl", ".yaml");
        Files.writeString(config, """
                start: [/home.html, /items.html]
                maxPages: 40
                maxDepth: 2
                maxMinutes: 5
                delayMs: 250
                allow: ["^/(home|items)"]
                block: ["[?]print="]
                risky: [publish, book]
                follow: nav
                explore: true
                """);
        Options o = Options.parse(new String[]{"--crawl", "--config", config.toString(), "--max-pages", "3"});
        Assert.assertEquals(o.url, "/home.html", "the first start page");
        Assert.assertEquals(o.startUrls, List.of("/items.html"));
        Assert.assertEquals(o.maxPages, 3, "the command line wins");
        Assert.assertEquals(o.maxDepth, 2);
        Assert.assertEquals(o.maxMinutes, 5);
        Assert.assertEquals(o.delayMs, 250);
        Assert.assertEquals(o.follow, "nav");
        Assert.assertTrue(o.explore);
        Assert.assertEquals(o.extraRisky(), "publish|book");
        Assert.assertNull(o.leftOut("/items.html"));
        Assert.assertEquals(o.leftOut("/items.html?print=1"), "blocked (" + config.getFileName() + ")");
        Assert.assertEquals(o.leftOut("/admin"), "not in the allow list");
        Assert.assertEquals(o.leftOut("/home.html/logout"), "sign-out, delete or download");
    }

    @Test
    public void aCrawlConfigWithATypoIsAnError() throws IOException {
        Path config = Files.createTempFile("crawl", ".yaml");
        Files.writeString(config, "maxPage: 40\n");
        IllegalArgumentException e = Assert.expectThrows(IllegalArgumentException.class,
                () -> Options.parse(new String[]{"--url", "/", "--crawl", "--config", config.toString()}));
        Assert.assertTrue(e.getMessage().contains("unknown key 'maxPage'"), e.getMessage());
        Files.writeString(config, "block: [\"(\"]\n");
        e = Assert.expectThrows(IllegalArgumentException.class,
                () -> Options.parse(new String[]{"--url", "/", "--crawl", "--config", config.toString()}));
        Assert.assertTrue(e.getMessage().contains("invalid regular expression"), e.getMessage());
        Assert.expectThrows(IllegalArgumentException.class,
                () -> Options.parse(new String[]{"--url", "/", "--crawl", "--config", "no-such-crawl.yaml"}));
    }
}
