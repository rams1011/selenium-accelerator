package com.accelerator.discovery.crawl;

import com.sun.net.httpserver.HttpServer;
import org.testng.Assert;
import org.testng.annotations.Test;

import java.io.ByteArrayOutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.zip.GZIPOutputStream;

public class UrlSourcesTest {

    @Test
    public void urlFilesFromDifferentTools() throws Exception {
        Path file = Files.createTempFile("urls", ".txt");
        Files.writeString(file, """
                # from a crawler
                https://qa.acme.example/orders
                /reports?month=3

                GET https://qa.acme.example/settings HTTP/1.1
                {"timestamp":"2026-12-01","request":{"method":"GET","endpoint":"https://qa.acme.example/profile"}}
                https://qa.acme.example/orders
                """);
        Assert.assertEquals(UrlSources.fromFile(file, "https://qa.acme.example/"), List.of(
                "https://qa.acme.example/orders",
                "https://qa.acme.example/reports?month=3",
                "https://qa.acme.example/settings",
                "https://qa.acme.example/profile"));
    }

    @Test
    public void sitemapsIndexesAndGzip() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        String base = "http://127.0.0.1:" + server.getAddress().getPort();
        server.createContext("/sitemap.xml", ex -> reply(ex, ("<sitemapindex xmlns=\"http://www.sitemaps.org/schemas/sitemap/0.9\">"
                + "<sitemap><loc>" + base + "/a.xml</loc></sitemap><sitemap><loc>" + base + "/b.xml.gz</loc></sitemap>"
                + "</sitemapindex>").getBytes(StandardCharsets.UTF_8)));
        server.createContext("/a.xml", ex -> reply(ex, ("<urlset xmlns=\"http://www.sitemaps.org/schemas/sitemap/0.9\">"
                + "<url><loc> " + base + "/one </loc><lastmod>2026-11-01</lastmod></url><url><loc>" + base + "/two</loc></url>"
                + "</urlset>").getBytes(StandardCharsets.UTF_8)));
        server.createContext("/b.xml.gz", ex -> reply(ex, gzip("<urlset xmlns=\"http://www.sitemaps.org/schemas/sitemap/0.9\">"
                + "<url><loc>" + base + "/three</loc></url></urlset>")));
        server.createContext("/evil.xml", ex -> reply(ex, ("<?xml version=\"1.0\"?><!DOCTYPE x [<!ENTITY e SYSTEM \"file:///etc/passwd\">]>"
                + "<urlset><url><loc>&e;</loc></url></urlset>").getBytes(StandardCharsets.UTF_8)));
        server.start();
        try {
            Assert.assertEquals(UrlSources.fromSitemap(base + "/sitemap.xml"),
                    List.of(base + "/one", base + "/two", base + "/three"));
            Assert.expectThrows(IllegalArgumentException.class, () -> UrlSources.fromSitemap(base + "/evil.xml"));
            Assert.expectThrows(IllegalArgumentException.class, () -> UrlSources.fromSitemap(base + "/missing.xml"));
        } finally {
            server.stop(0);
        }
    }

    private static void reply(com.sun.net.httpserver.HttpExchange ex, byte[] body) throws java.io.IOException {
        ex.sendResponseHeaders(200, body.length);
        ex.getResponseBody().write(body);
        ex.close();
    }

    private static byte[] gzip(String s) {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try (GZIPOutputStream g = new GZIPOutputStream(out)) {
                g.write(s.getBytes(StandardCharsets.UTF_8));
            }
            return out.toByteArray();
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
