package com.accelerator.generator;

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
                if (file.getFileName().toString().equals("Options.java")) {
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
}
