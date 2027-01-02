package com.accelerator.discovery.options;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * A crawl you can repeat and review: {@code crawl.yaml} in the project folder (or {@code --config <file>}), read by
 * --crawl, --explore, --urls and --sitemap runs. Options given on the command line win over the file.
 * <pre>
 *   start: [/home, /orders]          # pages to start from, crawled in order (the first is --url)
 *   maxPages: 50                     # --max-pages
 *   maxDepth: 3                      # --max-depth: links away from a start page (1 = the pages it links to)
 *   maxMinutes: 20                   # --max-minutes: stop after this long, with the report written
 *   delayMs: 500                     # --delay: pause before each page, to be gentle with shared environments
 *   workers: 3                       # --workers: browsers visiting pages at once
 *   allow: ["^/app/"]                # only urls (after base.url) matching one of these regular expressions
 *   block: ["/admin/", "\\?print="]  # never these, on top of sign-out, delete and download urls
 *   risky: [publish, book]           # never clicked by --explore, on top of the built-in words (delete, pay ...)
 *   follow: nav                      # --follow
 *   scope: main                      # --scope
 *   include: [fields, buttons]       # --include
 *   crawl: true                      # --crawl
 *   explore: true                    # --explore
 *   exploreClicks: 25                # --explore-clicks
 * </pre>
 * An unknown key is an error, so a typo doesn't silently turn a limit off.
 */
final class CrawlConfig {

    static final Path DEFAULT = Path.of("crawl.yaml");

    private static final Set<String> KEYS = new TreeSet<>(List.of("start", "maxPages", "maxDepth", "maxMinutes", "delayMs", "workers",
            "allow", "block", "risky", "follow", "scope", "include", "crawl", "explore", "exploreClicks"));

    private CrawlConfig() {
    }

    /**
     * Sets the options {@code file} has and the command line didn't give ({@code given}: the options used, e.g.
     * "--max-pages"). Throws IllegalArgumentException naming the file and key when something can't be read.
     */
    static void apply(Path file, Options o, Set<String> given) throws IOException {
        JsonNode root = new ObjectMapper(new YAMLFactory()).readTree(Files.readString(file));
        if (root == null || root.isMissingNode() || root.isNull()) {
            return;   // empty file
        }
        if (!root.isObject()) {
            throw new IllegalArgumentException(file + ": a crawl config is a map of settings, e.g. maxPages: 50");
        }
        root.fieldNames().forEachRemaining(k -> {
            if (!KEYS.contains(k)) {
                throw new IllegalArgumentException(file + ": unknown key '" + k + "'; a crawl config has " + KEYS);
            }
        });
        List<String> start = strings(root, "start", file);
        if (!start.isEmpty() && !given.contains("--url")) {
            o.url = start.get(0);
            o.startUrls.addAll(start.subList(1, start.size()));
        } else {
            o.startUrls.addAll(start);
        }
        if (root.has("maxPages") && !given.contains("--max-pages")) {
            o.maxPages = positive(root, "maxPages", file);
            o.maxPagesSet = true;
        }
        if (root.has("maxDepth") && !given.contains("--max-depth")) {
            o.maxDepth = positive(root, "maxDepth", file);
        }
        if (root.has("maxMinutes") && !given.contains("--max-minutes")) {
            o.maxMinutes = positive(root, "maxMinutes", file);
        }
        if (root.has("delayMs") && !given.contains("--delay")) {
            o.delayMs = whole(root, "delayMs", file);
        }
        if (root.has("workers") && !given.contains("--workers")) {
            o.workers = positive(root, "workers", file);
        }
        if (!given.contains("--allow")) {
            o.allow.addAll(patterns(root, "allow", file));
        }
        o.block.addAll(patterns(root, "block", file));
        List<String> risky = strings(root, "risky", file);
        if (!risky.isEmpty()) {
            String words = String.join("|", risky);
            regex(words, "risky", file);
            o.risky = o.risky == null ? words : o.risky + "|" + words;
        }
        if (root.has("follow") && !given.contains("--follow")) {
            o.follow = text(root, "follow", file);
        }
        if (root.has("scope") && !given.contains("--scope")) {
            o.scope = text(root, "scope", file);
        }
        if (root.has("include") && !given.contains("--include")) {
            o.include = strings(root, "include", file);
        }
        if (root.has("crawl") && !given.contains("--crawl")) {
            o.crawl = bool(root, "crawl", file);
        }
        if (root.has("explore") && !given.contains("--explore")) {
            o.explore = bool(root, "explore", file);
        }
        if (root.has("exploreClicks") && !given.contains("--explore-clicks")) {
            o.exploreClicks = positive(root, "exploreClicks", file);
        }
    }

    private static List<String> strings(JsonNode root, String key, Path file) {
        JsonNode v = root.get(key);
        List<String> out = new ArrayList<>();
        if (v == null || v.isNull()) {
            return out;
        }
        if (v.isValueNode()) {
            out.add(v.asText());
            return out;
        }
        if (!v.isArray()) {
            throw new IllegalArgumentException(file + ": " + key + " must be text or a list of text");
        }
        for (JsonNode item : v) {
            if (!item.isValueNode() || item.isNull()) {
                throw new IllegalArgumentException(file + ": " + key + " must be text or a list of text");
            }
            out.add(item.asText());
        }
        return out;
    }

    private static List<Pattern> patterns(JsonNode root, String key, Path file) {
        List<Pattern> out = new ArrayList<>();
        for (String s : strings(root, key, file)) {
            out.add(regex(s, key, file));
        }
        return out;
    }

    private static Pattern regex(String s, String key, Path file) {
        try {
            return Pattern.compile(s);
        } catch (PatternSyntaxException e) {
            throw new IllegalArgumentException(file + ": " + key + " has an invalid regular expression: " + s);
        }
    }

    private static String text(JsonNode root, String key, Path file) {
        JsonNode v = root.get(key);
        if (!v.isTextual() || v.asText().isBlank()) {
            throw new IllegalArgumentException(file + ": " + key + " must be text");
        }
        return v.asText();
    }

    private static boolean bool(JsonNode root, String key, Path file) {
        JsonNode v = root.get(key);
        if (!v.isBoolean()) {
            throw new IllegalArgumentException(file + ": " + key + " must be true or false");
        }
        return v.asBoolean();
    }

    private static int whole(JsonNode root, String key, Path file) {
        JsonNode v = root.get(key);
        if (!v.isInt() || v.asInt() < 0) {
            throw new IllegalArgumentException(file + ": " + key + " must be a whole number");
        }
        return v.asInt();
    }

    private static int positive(JsonNode root, String key, Path file) {
        int n = whole(root, key, file);
        if (n == 0) {
            throw new IllegalArgumentException(file + ": " + key + " must be 1 or more");
        }
        return n;
    }
}
