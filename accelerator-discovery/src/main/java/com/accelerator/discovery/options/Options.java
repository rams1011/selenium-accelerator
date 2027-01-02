package com.accelerator.discovery.options;

import com.accelerator.discovery.support.Urls;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * What the person asked for on the command line. Set by {@link #parse} only and not changed afterwards: a mode that
 * needs a different scope or write policy makes a {@code ScanRequest} or {@code WritePolicy} of its own.
 */
public final class Options {
    public String url;
    public String name;
    public boolean interactive;
    public boolean merge;
    public boolean force;
    public boolean print;
    public boolean help;
    public boolean crawl;
    /** --watch: a page file for every page you open in a visible browser (see {@code Watcher}). */
    public boolean watch;
    /** --no-auto-capture: with --watch, only Capture adds forms and dialogs opened on the same page. */
    public boolean noAutoCapture;
    /** --watch-first-scan all|none: with --watch, scan a page the first time it opens (all), or wait for Pick/Capture. */
    public String watchFirstScan = "all";
    /** --pick [address]: a visible browser where only the elements you pick are added (see {@code PickPanel}). */
    public boolean pick;
    /** --no-frames: leave the content of iframes out of the scan. */
    public boolean noFrames;
    /** --no-shadow: leave the content of shadow roots (web components) out of the scan. */
    public boolean noShadow;
    /** --diff: compare each page with its page file and report what changed; nothing is written. */
    public boolean diff;
    /** --tidy-rows: the page file, or the folder of them, whose entries per row become one element per control. */
    public Path tidyRows;
    /** --dry-run: with --tidy-rows, only say what would change. */
    public boolean dryRun;
    /** --no-shots: no screenshot of each page for the HTML crawl report. */
    public boolean noShots;
    /** --explore: click navigation that isn't a link, and merge tabs and dialogs into the page files. */
    public boolean explore;
    public int exploreClicks = 25;
    /** --explore-skip: more words (a regular expression) whose elements are never clicked. */
    String exploreSkip;
    public int maxPages = 10;
    boolean maxPagesSet;
    /** --max-depth: how many links away from a start page a crawl goes (1 = the pages it links to). */
    public int maxDepth = Integer.MAX_VALUE;
    /** --max-minutes: stop a multi-page run after this long (0 = no limit). */
    public int maxMinutes;
    /** --delay: milliseconds to wait before opening each page after the first. */
    public int delayMs;
    /** --workers: browsers visiting pages at the same time in a multi-page run (default 1). */
    public int workers = 1;
    /** --allow and crawl.yaml allow: when any, only urls (after base.url) matching one of them are visited. */
    final List<java.util.regex.Pattern> allow = new ArrayList<>();
    /** crawl.yaml block: urls never visited, on top of {@link Urls#SKIP}. */
    final List<java.util.regex.Pattern> block = new ArrayList<>();
    /** crawl.yaml risky: more words (a regular expression) never clicked by --explore. */
    String risky;
    /** crawl.yaml start, after the first (which is --url): more pages to start from. */
    public final List<String> startUrls = new ArrayList<>();
    /** --config: the crawl config file read (null if none). */
    public Path config;
    /** --urls: a file of urls to scan. */
    public Path urlsFile;
    /** --save-urls: also write the pages scanned to this file (input for --urls next time). */
    public Path saveUrls;
    /** --sitemap: the sitemap url or path; "" = /sitemap.xml; null = not used. */
    public String sitemap;
    /** --crawl: where links are collected (css); null = the whole page. */
    public String follow;
    public String scope;
    public String waitFor;
    public List<String> include = List.of("fields", "buttons", "links", "tables", "headings", "messages");
    public int max = 150;
    public Path outDir = Path.of("src", "test", "resources", "pages");
    public final Map<String, String> systemProperties = new LinkedHashMap<>();
    /** {"click", locator} or {"select", locator, option text}; run in order before the scan. */
    public final List<String[]> actions = new ArrayList<>();

    public static Options parse(String[] args) {
        Options o = new Options();
        java.util.Set<String> given = new java.util.HashSet<>();
        Path configFile = null;
        for (int i = 0; i < args.length; i++) {
            String a = args[i];
            given.add(a);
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
                case "--pick" -> {
                    o.pick = true;
                    o.watch = true;
                }
                case "--no-auto-capture" -> o.noAutoCapture = true;
                case "--watch-first-scan" -> {
                    o.watchFirstScan = value(args, ++i, a).toLowerCase(java.util.Locale.ROOT);
                    if (!o.watchFirstScan.equals("all") && !o.watchFirstScan.equals("none")) {
                        throw new IllegalArgumentException("--watch-first-scan is all or none, not '" + o.watchFirstScan + "'");
                    }
                }
                case "--no-frames" -> o.noFrames = true;
                case "--no-shadow" -> o.noShadow = true;
                case "--diff" -> o.diff = true;
                case "--no-shots" -> o.noShots = true;
                case "--tidy-rows" -> o.tidyRows = Path.of(value(args, ++i, a));
                case "--dry-run" -> o.dryRun = true;
                case "--max-pages" -> {
                    o.maxPages = Integer.parseInt(value(args, ++i, a));
                    o.maxPagesSet = true;
                }
                case "--explore" -> o.explore = true;
                case "--max-depth" -> o.maxDepth = positive(value(args, ++i, a), a);
                case "--max-minutes" -> o.maxMinutes = positive(value(args, ++i, a), a);
                case "--delay" -> o.delayMs = Integer.parseInt(value(args, ++i, a));
                case "--workers" -> o.workers = positive(value(args, ++i, a), a);
                case "--allow" -> o.allow.add(java.util.regex.Pattern.compile(value(args, ++i, a)));
                case "--config" -> configFile = Path.of(value(args, ++i, a));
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
                default -> {
                    if (!o.pick || o.url != null || a.startsWith("-")) {
                        throw new IllegalArgumentException("Unknown option: " + a);
                    }
                    o.url = a.startsWith("/") || a.contains("://") ? a : "/" + a;   // pick /employees
                }
            }
        }
        if (!o.help) {
            // crawl.yaml: read by multi-page runs when it is there, or whenever --config names a file
            boolean multi = o.crawl || o.explore || o.urlsFile != null || o.sitemap != null;
            if (configFile == null && multi && java.nio.file.Files.isRegularFile(CrawlConfig.DEFAULT)) {
                configFile = CrawlConfig.DEFAULT;
            }
            if (configFile != null) {
                if (!java.nio.file.Files.isRegularFile(configFile)) {
                    throw new IllegalArgumentException("--config: no file " + configFile.toAbsolutePath());
                }
                try {
                    CrawlConfig.apply(configFile, o, given);
                } catch (java.io.IOException e) {
                    throw new IllegalArgumentException(configFile + ": " + e.getMessage());
                }
                o.config = configFile;
            }
            boolean list = o.urlsFile != null || o.sitemap != null || !o.startUrls.isEmpty();
            if (o.tidyRows != null) {
                if (multi || o.watch || o.diff || o.merge || o.force || o.print) {
                    throw new IllegalArgumentException("--tidy-rows is used on its own (with --dry-run, --url, --interactive,"
                            + " --click or --select)");
                }
                Path asGiven = o.tidyRows;
                if (!java.nio.file.Files.exists(asGiven)) {
                    o.tidyRows = o.outDir.resolve(asGiven);   // just the file's name, as the hints give it
                }
                if (!java.nio.file.Files.exists(o.tidyRows)) {
                    throw new IllegalArgumentException("--tidy-rows: no file " + asGiven);
                }
                return o;
            }
            if (o.dryRun) {
                throw new IllegalArgumentException("--dry-run is for --tidy-rows");
            }
            if (o.pick) {
                for (String unused : List.of("--name", "--scope", "--include", "--max", "--print", "--force", "--save-urls", "--max-pages",
                        "--no-auto-capture", "--watch-first-scan")) {
                    if (given.contains(unused)) {
                        throw new IllegalArgumentException(unused + " isn't for pick"
                                + (unused.equals("--name") ? ": change the page's name in the panel" : ""));
                    }
                }
            }
            if (o.pick && o.url == null) {
                o.url = "/";
            }
            if (o.url == null && !list) {
                throw new IllegalArgumentException("--url is required (or --urls <file> / --sitemap)");
            }
            if (o.urlsFile != null && !java.nio.file.Files.isRegularFile(o.urlsFile)) {
                throw new IllegalArgumentException("--urls: no file " + o.urlsFile.toAbsolutePath());
            }
            if (o.watch && (o.crawl || o.explore || list || o.interactive)) {
                throw new IllegalArgumentException((o.pick ? "pick" : "--watch") + " is used on its own: you do the navigating"
                        + " (not with --crawl, --explore, --urls, --sitemap or --interactive)");
            }
            if (o.name == null && !o.crawl && !o.explore && !o.watch && !list) {
                throw new IllegalArgumentException("--name is required (the page name used in steps)");
            }
            if (o.workers > 1 && (o.explore || o.watch || o.interactive)) {
                throw new IllegalArgumentException("--workers is for --crawl, --urls, --sitemap and --diff: not with"
                        + " --explore, --watch or --interactive, which click through one browser");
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

    /** What the page's own message says to do on a page that isn't scanned (--watch-first-scan none). */
    public static final String HOW_TO_ADD = "Page generator: Pick or Capture in the panel adds elements of this ";

    /** What the console and the report say of such a page. */
    public static final String NOT_SCANNED = "not scanned (--watch-first-scan=none)";

    /**
     * Why {@code url} is not visited, or null if it may be: a sign-out, delete or download url, one blocked in
     * crawl.yaml, or one outside its allow list. Matched against the url after base.url.
     */
    public String leftOut(String url) {
        if (Urls.SKIP.matcher(url).find()) {
            return "sign-out, delete or download";
        }
        String rel = Urls.relative(url);
        if (block.stream().anyMatch(p -> p.matcher(rel).find())) {
            return "blocked (" + (config == null ? "config" : config.getFileName()) + ")";
        }
        if (!allow.isEmpty() && allow.stream().noneMatch(p -> p.matcher(rel).find())) {
            return "not in the allow list";
        }
        return null;
    }

    /** Words never clicked by --explore besides the built-in ones: --explore-skip and crawl.yaml risky. */
    public String extraRisky() {
        if (exploreSkip == null) {
            return risky;
        }
        return risky == null ? exploreSkip : exploreSkip + "|" + risky;
    }

    private static int positive(String v, String option) {
        int n = Integer.parseInt(v);
        if (n < 1) {
            throw new IllegalArgumentException(option + " must be 1 or more");
        }
        return n;
    }

    /** The value at {@code i}, which belongs to the option before it. */
    public static String value(String[] args, int i) {
        return value(args, i, args[i - 1]);
    }

    public static String value(String[] args, int i, String option) {
        if (i >= args.length || args[i].startsWith("--")) {
            throw new IllegalArgumentException(option + " needs a value");
        }
        return args[i];
    }
}
