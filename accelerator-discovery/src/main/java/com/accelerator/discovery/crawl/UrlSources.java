package com.accelerator.discovery.crawl;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;

/**
 * Where the page generator gets a list of pages from, besides following links: a file of urls (from any crawler,
 * e.g. OWASP ZAP's AJAX Spider, Katana or Crawlee) or the site's sitemap.
 */
public final class UrlSources {

    /** The first url or absolute path on a line: plain lists, "GET https://...", Katana JSON lines, CSV. */
    private static final Pattern URL = Pattern.compile("(https?://[^\\s\"',<>]+|(?<![\\w.])/[^\\s\"',<>]*)");
    private static final int MAX_SITEMAPS = 50;

    private UrlSources() {
    }

    /**
     * Urls from a file, one per line, in order and without duplicates. Blank lines and lines starting with # are
     * skipped; paths ("/orders") are added to {@code baseUrl}.
     */
    public static List<String> fromFile(Path file, String baseUrl) throws IOException {
        Set<String> out = new LinkedHashSet<>();
        for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
            String l = line.strip();
            if (l.isEmpty() || l.startsWith("#")) {
                continue;
            }
            Matcher m = URL.matcher(l);
            if (m.find()) {
                out.add(absolute(m.group(1), baseUrl));
            }
        }
        return new ArrayList<>(out);
    }

    /** Page urls from a sitemap or sitemap index ({@code .xml} or {@code .xml.gz}), following nested sitemaps. */
    public static List<String> fromSitemap(String sitemapUrl) throws IOException {
        Set<String> pages = new LinkedHashSet<>();
        List<String> todo = new ArrayList<>(List.of(sitemapUrl));
        Set<String> read = new LinkedHashSet<>();
        HttpClient http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL)
                .connectTimeout(Duration.ofSeconds(15)).build();
        while (!todo.isEmpty() && read.size() < MAX_SITEMAPS) {
            String url = todo.remove(0);
            if (!read.add(url)) {
                continue;
            }
            Document doc = parse(fetch(http, url), url);
            String root = doc.getDocumentElement().getLocalName();
            NodeList locs = doc.getElementsByTagNameNS("*", "loc");
            for (int i = 0; i < locs.getLength(); i++) {
                String loc = locs.item(i).getTextContent().strip();
                if (loc.isEmpty()) {
                    continue;
                }
                Element parent = (Element) locs.item(i).getParentNode();
                if ("sitemapindex".equals(root) || "sitemap".equals(parent.getLocalName())) {
                    todo.add(loc);
                } else {
                    pages.add(loc);
                }
            }
        }
        if (!todo.isEmpty()) {
            System.out.printf("Read %d sitemaps; %d more were not read%n", read.size(), todo.size());
        }
        return new ArrayList<>(pages);
    }

    private static byte[] fetch(HttpClient http, String url) throws IOException {
        try {
            HttpResponse<byte[]> r = http.send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(30))
                    .header("Accept", "application/xml, text/xml, */*").GET().build(), HttpResponse.BodyHandlers.ofByteArray());
            if (r.statusCode() >= 300) {
                throw new IllegalArgumentException("Sitemap " + url + " returned " + r.statusCode());
            }
            byte[] body = r.body();
            boolean gzip = body.length > 2 && (body[0] & 0xff) == 0x1f && (body[1] & 0xff) == 0x8b;
            if (gzip) {
                try (InputStream in = new GZIPInputStream(new ByteArrayInputStream(body))) {
                    return in.readAllBytes();
                }
            }
            return body;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted reading " + url, e);
        }
    }

    private static Document parse(byte[] xml, String url) {
        try {
            DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
            f.setNamespaceAware(true);
            // a sitemap comes from the network: no DTDs or external entities
            f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            f.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            f.setExpandEntityReferences(false);
            return f.newDocumentBuilder().parse(new ByteArrayInputStream(xml));
        } catch (Exception e) {
            throw new IllegalArgumentException("Not a sitemap: " + url + " (" + e.getMessage() + ")", e);
        }
    }

    static String absolute(String url, String baseUrl) {
        if (url.startsWith("http://") || url.startsWith("https://")) {
            return url;
        }
        String base = baseUrl == null ? "" : baseUrl.replaceAll("/+$", "");
        return base + (url.startsWith("/") ? url : "/" + url);
    }
}
