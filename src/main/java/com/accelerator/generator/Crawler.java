package com.accelerator.generator;

import com.accelerator.bdd.repository.ObjectRepository;
import com.accelerator.core.Waits;
import org.openqa.selenium.JavascriptExecutor;
import org.openqa.selenium.WebDriver;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * {@code --crawl}: writes page files for a whole site section. Starts on the current page, follows links on the
 * same site breadth-first, and scans each new page. Pages that differ only by an id ("/orders/17", "/orders/18")
 * count once. Links that sign out, delete or download are not followed.
 */
final class Crawler {

    private static final Pattern ID = Pattern.compile("\\d+|[0-9a-fA-F-]{16,}|[A-Z]{2,}-\\d[\\d-]*");
    private static final Pattern SKIP = Pattern.compile(
            "(?i)(log-?out|sign-?out|logoff|delete|remove|destroy|unsubscribe|\\.(pdf|zip|csv|xlsx?|docx?|png|jpe?g|gif|svg)$)");
    private static final String LINKS = """
            const root = arguments[0] ? document.querySelector(arguments[0]) : document;
            return root ? [...root.querySelectorAll('a[href]')].map(a => a.href) : null;
            """;

    private Crawler() {
    }

    static void crawl(WebDriver driver, PageGenerator.Options o) throws IOException {
        String origin = origin(driver.getCurrentUrl());
        Deque<String> queue = new ArrayDeque<>(List.of(driver.getCurrentUrl()));
        Set<String> seen = new HashSet<>(Set.of(key(driver.getCurrentUrl())));
        List<String> written = new ArrayList<>();
        int pages = 0;
        while (!queue.isEmpty() && pages < o.maxPages) {
            String url = queue.poll();
            if (!url.equals(driver.getCurrentUrl())) {
                System.out.println();
                System.out.println("Opening " + url);
                driver.get(url);
                Waits.pageReady();
                PageGenerator.waitUntilStable(driver);
            }
            pages++;
            String name = pages == 1 && o.name != null ? o.name : pageName(url);
            System.out.printf("%n[%d/%d] %s -> %s%n", pages, o.maxPages, url, name);
            Path file = o.outDir.resolve(ObjectRepository.fileName(name) + ".yaml");
            if (Files.exists(file) && !o.merge && !o.force && !o.print) {
                System.out.println("Skipped '" + name + "': " + file + " exists (use --merge or --force)");
            } else {
                try {
                    PageGenerator.writePage(driver, o, name, file);
                    written.add(name);
                } catch (IllegalArgumentException e) {
                    if (!String.valueOf(e.getMessage()).startsWith("Scope element not found")) {
                        throw e;
                    }
                    // One page without the --scope container shouldn't end the whole crawl.
                    System.out.println("Skipped '" + name + "': it has no " + o.scope
                            + " (--scope); its links are still followed");
                }
            }
            @SuppressWarnings("unchecked")
            // Links come from --follow (default: the whole page, so menus outside --scope are followed too)
            List<String> links = (List<String>) ((JavascriptExecutor) driver).executeScript(LINKS, o.follow);
            if (links == null) {
                System.out.println("  No element matches --follow \"" + o.follow + "\" on this page: no links followed from it");
                links = List.of();
            }
            for (String link : links) {
                String clean = link.replaceAll("#.*$", "");
                if (clean.startsWith(origin) && !SKIP.matcher(clean).find() && seen.add(key(clean))) {
                    queue.add(clean);
                }
            }
        }
        System.out.println();
        System.out.printf("Crawled %d page(s), wrote %d page file(s): %s%n", pages, written.size(), written);
        if (!queue.isEmpty()) {
            System.out.printf("%d more page(s) found but not visited (--max-pages %d)%n", queue.size(), o.maxPages);
        }
    }

    /** "/trips/new" -> "Trips New", "/orders/17" -> "Orders Details", "/" -> "Home". */
    static String pageName(String url) {
        String path = URI.create(url).getPath();
        List<String> parts = Arrays.stream(path.split("/")).filter(s -> !s.isBlank())
                .map(s -> s.replaceAll("\\.(html?|aspx?|php|jsp)$", ""))
                .map(s -> ID.matcher(s).matches() ? "details" : s)
                .filter(s -> !s.equalsIgnoreCase("index"))
                .toList();
        if (parts.isEmpty()) {
            return "Home";
        }
        return parts.stream().flatMap(p -> Arrays.stream(p.split("[-_\\s]+")))
                .filter(w -> !w.isEmpty())
                .map(w -> Character.toUpperCase(w.charAt(0)) + w.substring(1).toLowerCase(Locale.ROOT))
                .collect(Collectors.joining(" "));
    }

    /** Pages that differ only by ids or the query string are the same page. */
    static String key(String url) {
        URI u = URI.create(url.replaceAll("#.*$", ""));
        return Arrays.stream(u.getPath().split("/")).map(s -> ID.matcher(s).matches() ? "{id}" : s)
                .collect(Collectors.joining("/"));
    }

    private static String origin(String url) {
        URI u = URI.create(url);
        return u.getScheme() + "://" + u.getRawAuthority();
    }
}
