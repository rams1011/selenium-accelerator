package com.accelerator.generator;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * What the person asked for on the command line. Set by {@link #parse} only and not changed afterwards: a mode that
 * needs a different scope or write policy makes a {@link ScanRequest} or {@link WritePolicy} of its own.
 */
final class Options {
    String url;
    String name;
    boolean interactive;
    boolean merge;
    boolean force;
    boolean print;
    boolean help;
    boolean crawl;
    /** --watch: a page file for every page you open in a visible browser (see {@link Watcher}). */
    boolean watch;
    /** --no-auto-capture: with --watch, only Capture adds forms and dialogs opened on the same page. */
    boolean noAutoCapture;
    /** --explore: click navigation that isn't a link, and merge tabs and dialogs into the page files. */
    boolean explore;
    int exploreClicks = 25;
    /** --explore-skip: more words (a regular expression) whose elements are never clicked. */
    String exploreSkip;
    int maxPages = 10;
    boolean maxPagesSet;
    /** --urls: a file of urls to scan. */
    Path urlsFile;
    /** --save-urls: also write the pages scanned to this file (input for --urls next time). */
    Path saveUrls;
    /** --sitemap: the sitemap url or path; "" = /sitemap.xml; null = not used. */
    String sitemap;
    /** --crawl: where links are collected (css); null = the whole page. */
    String follow;
    String scope;
    String waitFor;
    List<String> include = List.of("fields", "buttons", "links", "tables", "headings", "messages");
    int max = 150;
    Path outDir = Path.of("src", "test", "resources", "pages");
    final Map<String, String> systemProperties = new LinkedHashMap<>();
    /** {"click", locator} or {"select", locator, option text}; run in order before the scan. */
    final List<String[]> actions = new ArrayList<>();

    static Options parse(String[] args) {
        Options o = new Options();
        for (int i = 0; i < args.length; i++) {
            String a = args[i];
            if (a.startsWith("-D") && a.contains("=")) {
                int eq = a.indexOf('=');
                o.systemProperties.put(a.substring(2, eq), a.substring(eq + 1));
                continue;
            }
            switch (a) {
                case "--help", "-h" -> o.help = true;
                case "--interactive" -> o.interactive = true;
                case "--merge" -> o.merge = true;
                case "--force" -> o.force = true;
                case "--print" -> o.print = true;
                case "--crawl" -> o.crawl = true;
                case "--watch" -> o.watch = true;
                case "--no-auto-capture" -> o.noAutoCapture = true;
                case "--max-pages" -> {
                    o.maxPages = Integer.parseInt(value(args, ++i, a));
                    o.maxPagesSet = true;
                }
                case "--explore" -> o.explore = true;
                case "--explore-clicks" -> o.exploreClicks = Integer.parseInt(value(args, ++i, a));
                case "--explore-skip" -> o.exploreSkip = value(args, ++i, a);
                case "--urls" -> o.urlsFile = Path.of(value(args, ++i, a));
                case "--save-urls" -> o.saveUrls = Path.of(value(args, ++i, a));
                case "--sitemap" -> o.sitemap = i + 1 < args.length && !args[i + 1].startsWith("-") ? args[++i] : "";
                case "--follow" -> o.follow = value(args, ++i, a);
                case "--url" -> o.url = value(args, ++i, a);
                case "--name" -> o.name = value(args, ++i, a);
                case "--scope" -> o.scope = value(args, ++i, a);
                case "--wait-for" -> o.waitFor = value(args, ++i, a);
                case "--click" -> o.actions.add(new String[]{"click", value(args, ++i, a)});
                case "--select" -> {
                    String locator = value(args, ++i, a);
                    o.actions.add(new String[]{"select", locator, value(args, ++i, a)});
                }
                case "--out" -> o.outDir = Path.of(value(args, ++i, a));
                case "--max" -> o.max = Integer.parseInt(value(args, ++i, a));
                case "--include" -> o.include = Arrays.stream(value(args, ++i, a).split(","))
                        .map(String::trim).filter(s -> !s.isEmpty()).toList();
                default -> throw new IllegalArgumentException("Unknown option: " + a);
            }
        }
        if (!o.help) {
            boolean list = o.urlsFile != null || o.sitemap != null;
            if (o.url == null && !list) {
                throw new IllegalArgumentException("--url is required (or --urls <file> / --sitemap)");
            }
            if (o.urlsFile != null && !java.nio.file.Files.isRegularFile(o.urlsFile)) {
                throw new IllegalArgumentException("--urls: no file " + o.urlsFile.toAbsolutePath());
            }
            if (o.watch && (o.crawl || o.explore || list || o.interactive)) {
                throw new IllegalArgumentException("--watch is used on its own: you do the navigating"
                        + " (not with --crawl, --explore, --urls, --sitemap or --interactive)");
            }
            if (o.name == null && !o.crawl && !o.explore && !o.watch && !list) {
                throw new IllegalArgumentException("--name is required (the page name used in steps)");
            }
            if (o.merge && o.force) {
                throw new IllegalArgumentException("Use either --merge or --force, not both");
            }
            if (!o.maxPagesSet && (o.watch || list && !o.crawl && !o.explore)) {
                o.maxPages = Integer.MAX_VALUE;   // a list, or a watch, goes on unless --max-pages says otherwise
            }
        }
        return o;
    }

    private static String value(String[] args, int i, String option) {
        if (i >= args.length || args[i].startsWith("--")) {
            throw new IllegalArgumentException(option + " needs a value");
        }
        return args[i];
    }
}
