package com.accelerator.discovery.crawl;

import com.accelerator.config.ConfigManager;
import com.accelerator.discovery.options.Options;
import com.accelerator.discovery.pagefile.RecordCompare;
import com.accelerator.discovery.pagefile.UiDiff;
import com.accelerator.discovery.scan.DataValues;
import com.accelerator.discovery.scan.ScannedElement;
import com.accelerator.discovery.support.TextFile;
import com.accelerator.discovery.support.Urls;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * What a multi-page run (--crawl, --explore, --urls, --sitemap) found and did with each page, written at the end:
 * <ul>
 *   <li>{@code target/crawl-report.md}: every url with how it was found and its outcome, the pages left over, the
 *       urls left out, and what --explore didn't click;</li>
 *   <li>{@code target/crawl-urls.txt}: the pages scanned, one per line, ready for {@code --urls} next time;</li>
 *   <li>the same list in {@code --save-urls <file>}, to keep with the project (e.g. src/test/resources/pages/urls.txt);</li>
 *   <li>{@code target/crawl-graph.json}: how the pages connect ({@link NavGraph}), for {@code flows} and
 *       {@code coverage};</li>
 *   <li>{@code target/crawl-report.html}: the same as the markdown report, with a screenshot of each page
 *       ({@code target/crawl-shots/}) and where each page leads;</li>
 *   <li>with {@code --diff}: {@code target/ui-diff.md}, what changed on each page since its page file was written.</li>
 * </ul>
 */
public final class CrawlReport {

    /** One page or url. {@code found}: start, list ..., sitemap, link from ..., click on '...' on .... */
    record Entry(String url, String found, String page, String file, String outcome) {
    }

    private final Map<String, Entry> pages = new LinkedHashMap<>();
    private final Map<String, Entry> leftOut = new LinkedHashMap<>();
    private final List<String> notClicked = new ArrayList<>();
    private final List<String> states = new ArrayList<>();
    private final List<String> data = new ArrayList<>();
    private final List<String> rowHints = new ArrayList<>();
    private final List<String> signIn = new ArrayList<>();
    private final Map<String, String> found = new LinkedHashMap<>();
    /** From one url to another (or to a page state, by name), by link, click or visit. */
    private record Edge(String fromUrl, String toUrl, String toName, String label, String how, List<String> locators,
                        Map<String, String> values) {
    }

    private final List<Edge> edges = new ArrayList<>();
    private final Set<String> edgeKeys = new HashSet<>();
    /** Pages that are another state of a url (a wizard step): name -> entry. */
    private final Map<String, Entry> statePages = new LinkedHashMap<>();
    /** url -> screenshot file name in crawl-shots/. */
    private final Map<String, String> shots = java.util.Collections.synchronizedMap(new LinkedHashMap<>());
    /** page name -> what --diff found. */
    private final Map<String, UiDiff.Result> diffs = new LinkedHashMap<>();
    private final Map<String, String> diffFiles = new LinkedHashMap<>();
    private final String started = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"));

    /** Remembers how a url was found (the first way wins). */
    public synchronized void found(String url, String how) {
        found.putIfAbsent(url, how);
    }

    synchronized String howFound(String url) {
        return found.getOrDefault(url, "start");
    }

    public synchronized void page(String url, String page, Path file, String outcome) {
        pages.put(url, new Entry(url, howFound(url), page, file == null ? "" : file.toString().replace('\\', '/'), outcome));
    }

    /**
     * A way from one page to another: {@code how} is link, click or visit; {@code label} the link's text or the
     * clicked element's label (null for a visit). Repeats and links to the same page are ignored.
     */
    public synchronized void edge(String fromUrl, String toUrl, String label, String how) {
        edge(fromUrl, toUrl, label, how, null, null);
    }

    /** As {@link #edge(String, String, String, String)}, with the clicked element's locators and, in a row, the row's values (--watch). */
    public synchronized void edge(String fromUrl, String toUrl, String label, String how, List<String> locators,
                           Map<String, String> values) {
        if (fromUrl == null || toUrl == null || Urls.key(fromUrl).equals(Urls.key(toUrl))) {
            return;
        }
        String l = label == null ? null : label.lines().map(String::trim).filter(x -> !x.isEmpty()).findFirst().orElse(null);
        if (edgeKeys.add(Urls.key(fromUrl) + "|" + Urls.key(toUrl) + "|" + l)) {
            edges.add(new Edge(fromUrl, toUrl, null, l, how, locators, values));
        }
    }

    /** A click on {@code label} at {@code url} that showed another state of the page, written as {@code name}. */
    synchronized void stateEdge(String url, String name, Path file, String label) {
        statePages.putIfAbsent(name, new Entry(url, "click on '" + label + "' on " + url, name,
                file == null ? "" : file.toString().replace('\\', '/'), "another state of " + url));
        if (edgeKeys.add(Urls.key(url) + "|state:" + name)) {
            edges.add(new Edge(url, url, name, label, "click", null, null));
        }
    }

    /** Takes a screenshot of the page now open, for the HTML report. */
    public void shot(org.openqa.selenium.WebDriver driver, String url, String pageName) {
        try {
            Path dir = Path.of(ConfigManager.get("summary.dir", "target"), "crawl-shots");
            Files.createDirectories(dir);
            String name = com.accelerator.repository.ObjectRepository.fileName(pageName) + ".png";
            byte[] png = ((org.openqa.selenium.TakesScreenshot) driver).getScreenshotAs(org.openqa.selenium.OutputType.BYTES);
            Files.write(dir.resolve(name), png);
            shots.put(url, name);
        } catch (IOException | RuntimeException e) {
            // no screenshot: the report shows the page without one
        }
    }

    /** What --diff found on a page. */
    synchronized void diff(String page, Path file, UiDiff.Result result) {
        diffs.put(page, result);
        diffFiles.put(page, file == null ? "" : file.getFileName().toString());
    }

    /** How many elements --diff found missing, over all pages. */
    synchronized int missing() {
        return diffs.values().stream().mapToInt(r -> r.missing().size()).sum();
    }

    synchronized void leftOut(String url, String how, String reason) {
        leftOut.putIfAbsent(url, new Entry(url, how, "", "", reason));
    }

    synchronized void notClicked(String pageUrl, String label) {
        notClicked.add("'" + label + "' on " + pageUrl);
    }

    public synchronized void state(String pageUrl, String label, String what) {
        states.add("'" + label + "' on " + pageUrl + ": " + what);
    }

    /** Something the scanner treated as test data rather than part of the page, for the "Looks like data" list. */
    synchronized void data(Path file, String what) {
        data.add(code(file.getFileName().toString()) + ": " + what);
    }

    /** An element whose text is another one on another record of the page, so that it isn't found by it any more. */
    public void changesPerRecord(Path file, RecordCompare.Change c) {
        data(file, "'" + c.element() + "'" + (c.renamed().equals(c.element()) ? "" : " renamed to '" + c.renamed() + "'")
                + ": its text changes from record to record (" + c.oldText() + " / " + c.newText() + "), so it is no longer found by it");
    }

    /** Entries a page file has once per row ({@code RowEntries#hint}); null for none. */
    public synchronized void rows(String hint) {
        if (hint != null) {
            rowHints.add(hint);
        }
    }

    /** What the watch wrote to sign in with ({@code SignInSetup}). */
    public synchronized void signIn(String line) {
        signIn.add(line);
    }

    /** Elements that became one element per row (${...}). */
    public synchronized void dataFrom(Path file, List<ScannedElement> elements) {
        for (ScannedElement e : elements) {
            if (!e.params.isEmpty()) {
                data(file, "'" + e.name + "' is one element for every row: " + String.join(", ", e.params.entrySet().stream()
                        .map(p -> "${" + p.getKey() + "} (here " + p.getValue() + ")").toList()));
            }
        }
    }

    synchronized List<String> scanned() {
        return new ArrayList<>(pages.keySet());
    }

    /** Writes the report and the url list(s); returns the report's path. */
    public synchronized Path write(Options o, List<String> notVisited) throws IOException {
        Path dir = Path.of(ConfigManager.get("summary.dir", "target"));
        Files.createDirectories(dir);
        Path report = dir.resolve("crawl-report.md");
        replace(report, markdown(o, notVisited));
        NavGraph graph = graph();
        graph.write(dir.resolve("crawl-graph.json"));
        replace(dir.resolve("crawl-report.html"), html(o, graph, notVisited));
        if (!diffs.isEmpty()) {
            replace(dir.resolve("ui-diff.md"), diffMarkdown());
        }
        String list = urlList(o, notVisited);
        replace(dir.resolve("crawl-urls.txt"), list);
        if (o.saveUrls != null) {
            TextFile.makeFolder(o.saveUrls);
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

    synchronized String urlList(Options o, List<String> notVisited) {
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

    synchronized String markdown(Options o, List<String> notVisited) {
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
        if (!rowHints.isEmpty()) {
            sb.append("\n## Entries written once per row\n\n");
            rowHints.forEach(h -> sb.append("- ").append(h).append('\n'));
        }
        if (!signIn.isEmpty()) {
            sb.append("\n## Sign-in\n\n");
            signIn.forEach(s -> sb.append("- ").append(s).append('\n'));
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

    // ------------------------------------------------------------------ graph

    /** The pages scanned (and page states found by clicking) and the edges between them, by page name. */
    public synchronized NavGraph graph() {
        Map<String, String> nameByKey = new LinkedHashMap<>();
        List<NavGraph.Node> nodes = new ArrayList<>();
        for (Entry e : pages.values()) {
            nameByKey.putIfAbsent(Urls.key(e.url()), e.page());
            nodes.add(new NavGraph.Node(e.page(), e.url(), fileName(e.file()), e.outcome(),
                    shots.containsKey(e.url()) ? "crawl-shots/" + shots.get(e.url()) : null));
        }
        for (Entry e : statePages.values()) {
            nodes.add(new NavGraph.Node(e.page(), e.url(), fileName(e.file()), e.outcome(), null));
        }
        List<NavGraph.Link> links = new ArrayList<>();
        for (Edge e : edges) {
            String from = nameByKey.get(Urls.key(e.fromUrl()));
            String to = e.toName() != null ? e.toName() : nameByKey.get(Urls.key(e.toUrl()));
            if (from != null && to != null && !from.equals(to)) {
                links.add(new NavGraph.Link(from, to, e.label(), e.how(), e.locators(), e.values()));
            }
        }
        return new NavGraph(site(), started, nodes, links);
    }

    private static String fileName(String file) {
        return file == null || file.isEmpty() ? "" : Path.of(file).getFileName().toString();
    }

    // ------------------------------------------------------------------ diff

    synchronized String diffMarkdown() {
        StringBuilder sb = new StringBuilder("# UI changes since the page files were written\n\n");
        sb.append("- **Run:** ").append(started).append(", ").append(diffs.size()).append(" page(s) compared, ")
                .append(missing()).append(" element(s) missing\n")
                .append("- **Missing** elements may also only show in a dialog, a tab or after an action.\n")
                .append("- **Found by a fallback**: tests still find them; run `heal` after a test run, or fix the file.\n")
                .append("- **New**: on the page but not in the file; add them with `scan --merge`.\n\n");
        sb.append("| Page | File | Result |\n|---|---|---|\n");
        diffs.forEach((page, r) -> sb.append("| ").append(cell(page)).append(" | ").append(code(diffFiles.get(page)))
                .append(" | ").append(cell(r.summary())).append(" |\n"));
        diffs.forEach((page, r) -> {
            if (r.clean() && r.rowHint() == null) {
                return;
            }
            sb.append("\n## ").append(page).append(" (").append(code(diffFiles.get(page))).append(")\n\n");
            r.missing().forEach(m -> sb.append("- **missing:** ").append(m).append('\n'));
            r.healed().forEach(m -> sb.append("- **found by a fallback:** ").append(m).append('\n'));
            r.added().forEach(m -> sb.append("- **new:** ").append(m).append('\n'));
            if (r.rowHint() != null) {
                sb.append("- **rows:** ").append(r.rowHint()).append('\n');
            }
        });
        return sb.toString();
    }

    // ------------------------------------------------------------------ html

    private static final String CSS = """
            body{font-family:system-ui,-apple-system,"Segoe UI",sans-serif;margin:24px;color:#1f2328;background:#f6f8fa}
            h1{font-size:22px;margin:0 0 4px}h2{font-size:17px;margin:28px 0 10px}
            .meta{color:#59636e;margin-bottom:16px}.meta code{background:#eaeef2;padding:1px 4px;border-radius:4px}
            .grid{display:grid;grid-template-columns:repeat(auto-fill,minmax(300px,1fr));gap:14px}
            .card{background:#fff;border:1px solid #d1d9e0;border-radius:8px;overflow:hidden;display:flex;flex-direction:column}
            .card img{width:100%;height:170px;object-fit:cover;object-position:top;border-bottom:1px solid #d1d9e0;background:#eaeef2}
            .noshot{height:170px;display:flex;align-items:center;justify-content:center;color:#818b98;background:#eaeef2}
            .body{padding:10px 12px;font-size:13px;line-height:1.5}.name{font-weight:600;font-size:15px}
            .path{font-family:ui-monospace,Consolas,monospace;color:#59636e;word-break:break-all}
            .out{color:#1a7f37}.fail{color:#cf222e}.links{margin-top:6px;color:#59636e}
            table{border-collapse:collapse;background:#fff;font-size:13px}td,th{border:1px solid #d1d9e0;padding:4px 8px;text-align:left}
            """;

    String html(Options o, NavGraph graph, List<String> notVisited) {
        String site = site();
        Map<String, List<NavGraph.Link>> out = graph.out();
        StringBuilder sb = new StringBuilder("<!DOCTYPE html><html lang=\"en\"><head><meta charset=\"utf-8\">")
                .append("<title>Crawl report</title><style>").append(CSS).append("</style></head><body>");
        sb.append("<h1>Crawl report</h1><div class=\"meta\">").append(esc(started)).append(" &middot; <code>")
                .append(esc(mode(o))).append("</code> &middot; ").append(graph.pages().size()).append(" page(s), ")
                .append(graph.links().size()).append(" link(s) between them")
                .append(site == null ? "" : " &middot; " + esc(site)).append("</div>");
        sb.append("<div class=\"grid\">");
        for (NavGraph.Node n : graph.pages()) {
            sb.append("<div class=\"card\">");
            if (n.screenshot() != null) {
                sb.append("<a href=\"").append(esc(n.screenshot())).append("\"><img alt=\"").append(esc(n.name()))
                        .append("\" src=\"").append(esc(n.screenshot())).append("\"></a>");
            } else {
                sb.append("<div class=\"noshot\">no screenshot</div>");
            }
            boolean failed = n.outcome() != null && (n.outcome().startsWith("failed") || n.outcome().startsWith("skipped"));
            sb.append("<div class=\"body\"><div class=\"name\">").append(esc(n.name())).append("</div>")
                    .append("<div class=\"path\">").append(esc(shorten(n.url(), site))).append("</div>")
                    .append("<div>found by ").append(esc(shorten(found.getOrDefault(n.url(), "start"), site))).append("</div>")
                    .append("<div class=\"").append(failed ? "fail" : "out").append("\">").append(esc(n.outcome()))
                    .append(n.file().isEmpty() ? "" : " &middot; " + esc(n.file())).append("</div>");
            List<NavGraph.Link> links = out.getOrDefault(n.name(), List.of());
            if (!links.isEmpty()) {
                sb.append("<div class=\"links\">leads to: ").append(String.join(", ", links.stream()
                        .map(l -> esc(l.to()) + (l.label() == null ? "" : " <small>(" + esc(l.how()) + " '" + esc(l.label()) + "')</small>"))
                        .toList())).append("</div>");
            }
            UiDiff.Result d = diffs.get(n.name());
            if (d != null) {
                sb.append("<div class=\"").append(d.missing().isEmpty() ? "out" : "fail").append("\">diff: ")
                        .append(esc(d.summary())).append("</div>");
            }
            sb.append("</div></div>");
        }
        sb.append("</div>");
        if (!leftOut.isEmpty()) {
            sb.append("<h2>Left out</h2><table><tr><th>Url</th><th>Found by</th><th>Why</th></tr>");
            leftOut.values().forEach(e -> sb.append("<tr><td>").append(esc(shorten(e.url(), site))).append("</td><td>")
                    .append(esc(shorten(e.found(), site))).append("</td><td>").append(esc(e.outcome())).append("</td></tr>"));
            sb.append("</table>");
        }
        if (!notVisited.isEmpty()) {
            sb.append("<h2>Found but not visited (--max-pages)</h2><ul>");
            notVisited.forEach(u -> sb.append("<li>").append(esc(shorten(u, site))).append("</li>"));
            sb.append("</ul>");
        }
        if (!notClicked.isEmpty()) {
            sb.append("<h2>Not clicked by --explore</h2><ul>");
            notClicked.forEach(u -> sb.append("<li>").append(esc(shorten(u, site))).append("</li>"));
            sb.append("</ul>");
        }
        return sb.append("</body></html>\n").toString();
    }

    private static String esc(String s) {
        return s == null ? "" : s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    private static String mode(Options o) {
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
