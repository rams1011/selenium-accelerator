package com.accelerator.generator;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * How the pages of a site connect, as a crawl, explore or watch found them: {@code target/crawl-graph.json}.
 * <pre>
 *   {"site": "https://app.example.com", "created": "2026-12-06 20:15",
 *    "pages": [{"name": "Home", "url": "https://app.example.com/home", "file": "home.yaml", ...}],
 *    "links": [{"from": "Home", "to": "Trips", "label": "Trips", "how": "link"}]}
 * </pre>
 * {@code how}: {@code link} (a link followed by --crawl), {@code click} (--explore clicked it, or you clicked it
 * during --watch: then the link also has the element's {@code locators}), {@code visit} (--watch: you went from one
 * page to the next without a click it saw, e.g. a typed address). Read by {@code flows} and {@code coverage}.
 *
 * @param site    scheme://host of the pages
 * @param created when the run started
 * @param pages   the pages scanned, the start page first
 * @param links   from one page to another, by page name
 */
public record NavGraph(String site, String created, List<Node> pages, List<Link> links) {

    private static final ObjectMapper JSON = new ObjectMapper()
            .enable(SerializationFeature.INDENT_OUTPUT)
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);

    /**
     * @param name       the page name
     * @param url        where it was found
     * @param file       its page file's name (login.yaml); "" if none was written
     * @param outcome    what the run did with it
     * @param screenshot its screenshot, relative to the report's folder; null if none
     */
    public record Node(String name, String url, String file, String outcome, String screenshot) {
    }

    /**
     * @param label    the link's text or the clicked element's label; null for a visit
     * @param locators the clicked element's locators, best first, as --watch recorded them; null otherwise
     * @param values   for a click in a row: what the locators' ${...} placeholders were (name = Freelance); null otherwise
     */
    public record Link(String from, String to, String label, String how,
                       @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
                       List<String> locators,
                       @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
                       Map<String, String> values) {

        public Link {
            values = values == null || values.isEmpty() ? null
                    : java.util.Collections.unmodifiableMap(new LinkedHashMap<>(values));
            locators = locators == null ? null : List.copyOf(locators);
        }

        /** A link without recorded locators (crawl, explore, or a visit). */
        public Link(String from, String to, String label, String how) {
            this(from, to, label, how, null, null);
        }

        /** A click outside a row. */
        public Link(String from, String to, String label, String how, List<String> locators) {
            this(from, to, label, how, locators, null);
        }
    }

    public NavGraph {
        pages = pages == null ? List.of() : List.copyOf(pages);
        links = links == null ? List.of() : List.copyOf(links);
    }

    public Optional<Node> page(String name) {
        return pages.stream().filter(p -> p.name().equals(name)).findFirst();
    }

    /** The links out of each page, in the order found. */
    public Map<String, List<Link>> out() {
        Map<String, List<Link>> out = new LinkedHashMap<>();
        pages.forEach(p -> out.put(p.name(), new ArrayList<>()));
        links.forEach(l -> out.computeIfAbsent(l.from(), k -> new ArrayList<>()).add(l));
        return out;
    }

    public void write(Path file) throws IOException {
        if (file.toAbsolutePath().getParent() != null) {
            Files.createDirectories(file.toAbsolutePath().getParent());
        }
        JSON.writeValue(file.toFile(), this);
    }

    public static NavGraph read(Path file) throws IOException {
        if (!Files.isRegularFile(file)) {
            throw new IOException("No navigation graph at " + file.toAbsolutePath()
                    + ": run a crawl (crawl, explore or watch) first, or give --graph <file>");
        }
        return JSON.readValue(file.toFile(), NavGraph.class);
    }
}
