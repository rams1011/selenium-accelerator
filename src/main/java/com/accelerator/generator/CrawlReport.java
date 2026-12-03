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

    List<String> scanned() {
        return new ArrayList<>(pages.keySet());
    }

    /** Writes the report and the url list(s); returns the report's path. */
    Path write(PageGenerator.Options o, List<String> notVisited) throws IOException {
        Path dir = Path.of(ConfigManager.get("summary.dir", "target"));
        Files.createDirectories(dir);
        Path report = dir.resolve("crawl-report.md");
        Files.writeString(report, markdown(o, notVisited), StandardCharsets.UTF_8);
        String list = urlList(o, notVisited);
        Files.writeString(dir.resolve("crawl-urls.txt"), list, StandardCharsets.UTF_8);
        if (o.saveUrls != null) {
            if (o.saveUrls.toAbsolutePath().getParent() != null) {
                Files.createDirectories(o.saveUrls.toAbsolutePath().getParent());
            }
            Files.writeString(o.saveUrls, list, StandardCharsets.UTF_8);
        }
        return report;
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
        StringBuilder sb = new StringBuilder("# Page generator crawl report\n\n");
        sb.append(started).append(" - ").append(mode(o)).append(", ").append(pages.size()).append(" page(s) scanned")
                .append(o.maxPages == Integer.MAX_VALUE ? "" : " (--max-pages " + o.maxPages + ")").append(".\n");
        sb.append("Scan the same pages again: `.\\generate-page.ps1 --urls target/crawl-urls.txt --merge`")
                .append(o.saveUrls == null ? "" : " (also saved to `" + o.saveUrls.toString().replace('\\', '/') + "`)").append(".\n\n");
        sb.append("## Pages\n\n| Url | Found by | Page | File | Outcome |\n|---|---|---|---|---|\n");
        pages.values().forEach(e -> sb.append("| ").append(e.url()).append(" | ").append(e.found()).append(" | ")
                .append(e.page()).append(" | ").append(e.file()).append(" | ").append(e.outcome()).append(" |\n"));
        if (!states.isEmpty()) {
            sb.append("\n## Tabs, dialogs and sections found by clicking\n\n");
            states.forEach(s -> sb.append("- ").append(s).append('\n'));
        }
        if (!notVisited.isEmpty()) {
            sb.append("\n## Found but not visited (--max-pages)\n\n");
            notVisited.forEach(u -> sb.append("- ").append(u).append(" (").append(howFound(u)).append(")\n"));
        }
        if (!leftOut.isEmpty()) {
            sb.append("\n## Left out\n\n| Url | Found by | Why |\n|---|---|---|\n");
            leftOut.values().forEach(e -> sb.append("| ").append(e.url()).append(" | ").append(e.found()).append(" | ")
                    .append(e.outcome()).append(" |\n"));
        }
        if (!notClicked.isEmpty()) {
            sb.append("\n## Not clicked by --explore (could change data or sign out)\n\n");
            notClicked.forEach(s -> sb.append("- ").append(s).append('\n'));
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
        if (o.urlsFile != null) {
            m.add("--urls " + o.urlsFile.toString().replace('\\', '/'));
        }
        if (o.sitemap != null) {
            m.add("--sitemap");
        }
        return String.join(" ", m);
    }
}
