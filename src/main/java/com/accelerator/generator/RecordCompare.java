package com.accelerator.generator;

import com.accelerator.bdd.repository.LocatorParser;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.WebDriverException;
import org.openqa.selenium.WebElement;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Two records of the same page ({@code /people/501} and {@code /people/502}) tell what is data: an element found by
 * its text on the first record ({@code text=Archana Gupta}) that is in the same place on the second record with
 * other text is not part of the page. Its text locators are removed, it is renamed ("Page heading" for an h1,
 * "Archana Gupta link" becomes "Record link") and the two texts are data for the rest of the run.
 * Elements that are simply not on the second record (a section only some records have) are left alone.
 */
final class RecordCompare {

    private static final ObjectMapper YAML = new ObjectMapper(new YAMLFactory());
    private static final Pattern TEXT = Pattern.compile("^text=(.+)$|normalize-space\\(\\)\\s*=\\s*'([^']+)'");

    /** What was changed: element name -> what happened. */
    record Change(String element, String renamed, String oldText, String newText) {
    }

    private RecordCompare() {
    }

    /** Compares the page file with the record open in the browser and fixes the page file. Returns the changes. */
    @SuppressWarnings("unchecked")
    static List<Change> check(WebDriver driver, Path file) throws IOException {
        if (!Files.exists(file)) {
            return List.of();
        }
        Map<String, Object> root = YAML.readValue(Files.readString(file, StandardCharsets.UTF_8), Map.class);
        if (root == null || !(root.get("elements") instanceof Map<?, ?> raw)) {
            return List.of();
        }
        Map<String, List<String>> elements = new LinkedHashMap<>();
        ((Map<String, Object>) raw).forEach((k, v) -> elements.put(k, v instanceof List<?> l
                ? new ArrayList<>(l.stream().map(String::valueOf).toList()) : new ArrayList<>(List.of(String.valueOf(v)))));
        Set<String> names = new HashSet<>();
        elements.keySet().forEach(n -> names.add(n.toLowerCase(Locale.ROOT)));

        List<Change> changes = new ArrayList<>();
        String content = Files.readString(file, StandardCharsets.UTF_8);
        for (Map.Entry<String, List<String>> e : elements.entrySet()) {
            List<String> locators = e.getValue();
            String oldText = text(locators.get(0));
            if (oldText == null || locators.get(0).contains("${") || count(driver, locators.get(0)) > 0) {
                continue;
            }
            WebElement there = null;
            for (String loc : locators.subList(1, locators.size())) {
                if (text(loc) == null && !loc.contains("${")) {
                    List<WebElement> found = find(driver, loc);
                    if (found.size() == 1) {
                        there = found.get(0);
                        break;
                    }
                }
            }
            if (there == null) {
                continue;   // not on this record at all: nothing to learn
            }
            String newText;
            String tag;
            try {
                newText = there.getText().replaceAll("\\s+", " ").trim();
                tag = there.getTagName().toLowerCase(Locale.ROOT);
            } catch (WebDriverException ex) {
                continue;
            }
            if (newText.isEmpty() || newText.equalsIgnoreCase(oldText)) {
                continue;
            }
            DataValues.learn(oldText);
            DataValues.learn(newText);
            String name = e.getKey();
            String renamed = tag.equals("h1") ? "Page heading"
                    : name.contains(oldText) ? name.replace(oldText, "Record").replaceAll("\\s+", " ").trim() : name;
            if (!renamed.equalsIgnoreCase(name)) {
                names.remove(name.toLowerCase(Locale.ROOT));
                String base = renamed;
                for (int i = 2; names.contains(renamed.toLowerCase(Locale.ROOT)); i++) {
                    renamed = base + " " + i;
                }
                names.add(renamed.toLowerCase(Locale.ROOT));
            }
            List<String> kept = locators.stream().filter(l -> text(l) == null || !l.contains(oldText)).toList();
            content = replaceBlock(content, name, renamed, kept);
            changes.add(new Change(name, renamed, oldText, newText));
        }
        if (!changes.isEmpty()) {
            Files.writeString(file, content, StandardCharsets.UTF_8);
        }
        return changes;
    }

    /** The exact text a locator looks for (text=..., or normalize-space()='...'), or null. */
    static String text(String locator) {
        Matcher m = TEXT.matcher(locator.trim());
        if (!m.find()) {
            return null;
        }
        return (m.group(1) != null ? m.group(1) : m.group(2)).trim();
    }

    private static int count(WebDriver driver, String locator) {
        return find(driver, locator).size();
    }

    private static List<WebElement> find(WebDriver driver, String locator) {
        try {
            return driver.findElements(LocatorParser.parse(locator));
        } catch (RuntimeException e) {
            return List.of();
        }
    }

    /**
     * Replaces one element's block (its name line and its "- locator" lines) in the page file, keeping everything
     * else, comments included.
     */
    static String replaceBlock(String content, String name, String newName, List<String> locators) {
        String[] lines = content.split("\n", -1);
        StringBuilder out = new StringBuilder();
        boolean skipping = false;
        boolean done = false;
        String quoted = PageGenerator.scalar(name);
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            String trimmed = line.stripTrailing();
            boolean elementLine = line.startsWith("  ") && !line.startsWith("   ") && !line.startsWith("  -") && !line.startsWith("  #");
            if (skipping) {
                if (line.startsWith("    -") || line.startsWith("    #")) {
                    continue;
                }
                skipping = false;
            }
            if (!done && elementLine && (trimmed.startsWith("  " + quoted + ":") || trimmed.startsWith("  " + name + ":"))) {
                String comment = line.contains("   # ") && !line.contains("REVIEW") ? line.substring(line.indexOf("   # ")) : "";
                if (locators.size() == 1) {
                    out.append("  ").append(PageGenerator.scalar(newName)).append(": ")
                            .append(PageGenerator.scalar(locators.get(0))).append(comment);
                } else {
                    out.append("  ").append(PageGenerator.scalar(newName)).append(':').append(comment);
                    for (String loc : locators) {
                        out.append('\n').append("    - ").append(PageGenerator.scalar(loc));
                    }
                }
                if (i < lines.length - 1) {
                    out.append('\n');
                }
                skipping = true;
                done = true;
                continue;
            }
            out.append(line);
            if (i < lines.length - 1) {
                out.append('\n');
            }
        }
        return out.toString();
    }
}
