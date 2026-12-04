package com.accelerator.generator;

import com.accelerator.config.ConfigManager;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * What a multi-page run (--crawl, --explore, --urls, --sitemap) found and did with each page, written at the end:
 * <ul>
 *   <li>{@code target/crawl-report.md}: every url with how it was found and its outcome, the pages left over, the
 *       urls left out, and what --explore didn't click;</li>
 *   <li>{@code target/crawl-urls.txt}: the pages scanned, one per line, ready for {@code --urls} next time;</li>
 *   <li>the same list in {@code --save-urls <file>}, to keep with the project (e.g. src/test/resources/pages/urls.txt).</li>
 * </ul>
 */
final class CrawlReport {

    /** One page or url. {@code found}: start, list ..., sitemap, link from ..., click on '...' on .... */
    record Entry(String url, String found, String page, String file, String outcome) {
    }

    private final Map<String, Entry> pages = new LinkedHashMap<>();
    private final Map<String, Entry> leftOut = new LinkedHashMap<>();
    private final List<String> notClicked = new ArrayList<>();
    private final List<String> states = new ArrayList<>();
    private final List<String> data = new ArrayList<>();
    private final Map<String, String> found = new LinkedHashMap<>();
    private final String started = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"));

    /** Remembers how a url was found (the first way wins). */
    void found(String url, String how) {
        found.putIfAbsent(url, how);
    }

    String howFound(String url) {
        return found.getOrDefault(url, "start");
    }

    void page(String url, String page, Path file, String outcome) {
        pages.put(url, new Entry(url, howFound(url), page, file == null ? "" : file.toString().replace('\\', '/'), outcome));
    }

    void leftOut(String url, String how, String reason) {
        leftOut.putIfAbsent(url, new Entry(url, how, "", "", reason));
    }

    void notClicked(String pageUrl, String label) {
        notClicked.add("'" + label + "' on " + pageUrl);
    }

    void state(String pageUrl, String label, String what) {
        states.add("'" + label + "' on " + pageUrl + ": " + what);
    }

    /** Something the scanner treated as test data rather than part of the page, for the "Looks like data" list. */
    void data(Path file, String what) {
        data.add(code(file.getFileName().toString()) + ": " + what);
    }

    /** Elements that became one element per row (${...}). */
    void dataFrom(Path file, List<PageGenerator.Element> elements) {
        for (PageGenerator.Element e : elements) {
            if (!e.params.isEmpty()) {
                data(file, "'" + e.name + "' is one element for every row: " + String.join(", ", e.params.entrySet().stream()
                        .map(p -> "${" + p.getKey() + "} (here " + p.getValue() + ")").toList()));
            }
        }
    }

    List<String> scanned() {
        return new ArrayList<>(pages.keySet());
    }

    /** Writes the report and the url list(s); returns the report's path. */
    Path write(PageGenerator.Options o, List<String> notVisited) throws IOException {
        Path dir = Path.of(ConfigManager.get("summary.dir", "target"));
        Files.createDirectories(dir);
        Path report = dir.resolve("crawl-report.md");
        replace(report, markdown(o, notVisited));
        String list = urlList(o, notVisited);
        replace(dir.resolve("crawl-urls.txt"), list);
        if (o.saveUrls != null) {
            if (o.saveUrls.toAbsolutePath().getParent() != null) {
                Files.createDirectories(o.saveUrls.toAbsolutePath().getParent());
            }
            replace(o.saveUrls, list);
        }
        return report;
    }

    /** Writes next to the file, then swaps it in: an open viewer never sees an empty or half-written file. */
    private static void replace(Path file, String content) throws IOException {
        Path dir = file.toAbsolutePath().getParent();
        Path temp = Files.createTempFile(dir, file.getFileName().toString(), ".tmp");
        try {
            Files.writeString(temp, content, StandardCharsets.UTF_8);
            try {
                Files.move(temp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                        java.nio.file.StandardCopyOption.ATOMIC_MOVE);
            } catch (java.nio.file.AtomicMoveNotSupportedException e) {
                Files.move(temp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    /** scheme://host[:port] of the first page scanned: urls on that site are shown as paths (/trips). */
    private String site() {
        String first = pages.isEmpty() ? (leftOut.isEmpty() ? null : leftOut.keySet().iterator().next())
                : pages.keySet().iterator().next();
        if (first == null) {
            return null;
        }
        try {
            java.net.URI u = java.net.URI.create(first);
            return u.getScheme() == null || u.getRawAuthority() == null ? null : u.getScheme() + "://" + u.getRawAuthority();
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** Every url of the site inside the text becomes its path: "link on https://x/trips" -> "link on /trips". */
    private static String shorten(String text, String site) {
        if (site == null || text == null) {
            return text;
        }
        String s = text.replace(site + "/", "/");
        return s.replaceAll(java.util.regex.Pattern.quote(site) + "(?![\\w.-])", "/");
    }

    /** A table cell: paths in code style (no auto-linking, no wrapping inside), | escaped. */
    private static String cell(String text) {
        return text == null ? "" : text.replace("|", "\\|");
    }

    private static String code(String text) {
        return text == null || text.isEmpty() ? "" : "`" + text.replace("|", "\\|") + "`";
    }

    String urlList(PageGenerator.Options o, List<String> notVisited) {
        StringBuilder sb = new StringBuilder();
        sb.append("# Pages scanned by the page generator on ").append(started).append(" (").append(mode(o)).append(").\n");
        sb.append("# Scan the same pages again, adding new elements:  .\\generate-page.ps1 --urls <this file> --merge\n");
        pages.values().forEach(e -> sb.append(e.url()).append('\n'));
        if (!notVisited.isEmpty()) {
            sb.append("# Found but not visited (--max-pages); remove the # to include them:\n");
            notVisited.forEach(u -> sb.append("# ").append(u).append('\n'));
        }
        return sb.toString();
    }

    String markdown(PageGenerator.Options o, List<String> notVisited) {
        String site = site();
        StringBuilder sb = new StringBuilder("# Page generator crawl report\n\n");
        sb.append("- **Run:** ").append(started).append(", ").append(code(mode(o))).append(", ").append(pages.size())
                .append(" page(s) scanned").append(o.maxPages == Integer.MAX_VALUE ? "" : " (--max-pages " + o.maxPages + ")").append('\n');
        if (site != null) {
            sb.append("- **Site:** ").append(site).append(" (paths below are on this site)\n");
        }
        sb.append("- **Page files:** ").append(code(o.outDir.toString().replace('\\', '/'))).append('\n');
        sb.append("- **Scan the same pages again:** `.\\generate-page.ps1 --urls target/crawl-urls.txt --merge`")
                .append(o.saveUrls == null ? "" : " (also saved to " + code(o.saveUrls.toString().replace('\\', '/')) + ")").append("\n\n");
        sb.append("## Pages\n\n| Page | Path | Found by | Outcome | File |\n|---|---|---|---|---|\n");
        pages.values().forEach(e -> sb.append("| ").append(cell(e.page())).append(" | ").append(code(shorten(e.url(), site)))
                .append(" | ").append(cell(shorten(e.found(), site))).append(" | ").append(cell(e.outcome())).append(" | ")
                .append(code(e.file().isEmpty() ? "" : Path.of(e.file()).getFileName().toString())).append(" |\n"));
        if (!states.isEmpty()) {
            sb.append("\n## Tabs, dialogs and sections found by clicking\n\n");
            states.forEach(s -> sb.append("- ").append(shorten(s, site)).append('\n'));
        }
        if (!data.isEmpty()) {
            sb.append("\n## Looks like data\n\n")
                    .append("Text of one record (names, request numbers, amounts, dates) is kept out of element names and locators. ")
                    .append("Check these, and list your own test data in `generator.data.values` or ")
                    .append(code(DataValues.DEFAULT_FILE)).append(".\n\n");
            data.forEach(d -> sb.append("- ").append(shorten(d, site)).append('\n'));
        }
        if (!notVisited.isEmpty()) {
            sb.append("\n## Found but not visited (--max-pages)\n\n");
            notVisited.forEach(u -> sb.append("- ").append(code(shorten(u, site))).append(" (").append(shorten(howFound(u), site)).append(")\n"));
        }
        if (!leftOut.isEmpty()) {
            sb.append("\n## Left out\n\n| Url | Found by | Why |\n|---|---|---|\n");
            leftOut.values().forEach(e -> sb.append("| ").append(code(shorten(e.url(), site))).append(" | ")
                    .append(cell(shorten(e.found(), site))).append(" | ").append(cell(e.outcome())).append(" |\n"));
        }
        if (!notClicked.isEmpty()) {
            sb.append("\n## Not clicked by --explore (could change data or sign out)\n\n");
            notClicked.forEach(s -> sb.append("- ").append(shorten(s, site)).append('\n'));
        }
        return sb.toString();
    }

    private static String mode(PageGenerator.Options o) {
        List<String> m = new ArrayList<>();
        if (o.crawl) {
            m.add("--crawl");
        }
        if (o.explore) {
            m.add("--explore");
        }
        if (o.watch) {
            m.add("--watch");
        }
        if (o.urlsFile != null) {
            m.add("--urls " + o.urlsFile.toString().replace('\\', '/'));
        }
        if (o.sitemap != null) {
            m.add("--sitemap");
        }
        return String.join(" ", m);
    }
}
