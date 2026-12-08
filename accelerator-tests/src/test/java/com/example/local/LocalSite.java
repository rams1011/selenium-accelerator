package com.example.local;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * A tiny web application for the framework's own browser tests, so they need no outside site:
 * pages from src/test/resources/site, a sign-in that sets a session cookie, an API and a file download.
 */
public final class LocalSite {

    public static final String USER = "ada";
    public static final String PASSWORD = "Local-Pass-42";

    private static HttpServer server;
    private static final Map<String, String> SESSIONS = new ConcurrentHashMap<>();
    /** Number of successful sign-ins through the form, to check that sessions are reused. */
    public static final AtomicInteger SIGN_INS = new AtomicInteger();
    /** Clicks on the app's "Delete account" and "Sign out": --explore must never make them. */
    public static final AtomicInteger DANGEROUS_CLICKS = new AtomicInteger();
    /** Form submissions in the app: --explore must never submit a form. */
    public static final AtomicInteger NOTE_POSTS = new AtomicInteger();
    /**
     * Set by a test of several browsers: the first /members/ page is answered only once a second one is asked for,
     * so one browser can't visit every page before the next has started. Null: no waiting.
     */
    public static volatile CountDownLatch membersTogether;

    private LocalSite() {
    }

    public static synchronized String start() throws IOException {
        if (server == null) {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.setExecutor(Executors.newFixedThreadPool(8));
            server.createContext("/", LocalSite::handle);
            server.start();
        }
        return url();
    }

    public static String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    public static synchronized void stop() {
        if (server != null) {
            server.stop(0);
            server = null;
        }
    }

    private static void handle(HttpExchange ex) throws IOException {
        String path = ex.getRequestURI().getPath();
        try {
            switch (path) {
                case "/login" -> login(ex);
                case "/api/me" -> me(ex);
                case "/api/items" -> send(ex, 200, "application/json",
                        "[{\"name\":\"Real item 1\"},{\"name\":\"Real item 2\"}]");
                case "/api/slow" -> {
                    try {
                        Thread.sleep(1500);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                    send(ex, 200, "application/json", "[1,2,3]");
                }
                case "/api/poll" -> {
                    // long polling: the server answers only when it has news (here: after a while), and the page asks again
                    try {
                        Thread.sleep(5000);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                    send(ex, 200, "application/json", "{\"news\":[]}");
                }
                case "/api/broken" -> send(ex, 500, "application/json", "{\"error\":\"boom\"}");
                case "/sitemap.xml" -> send(ex, 200, "application/xml",
                        "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                                + "<sitemapindex xmlns=\"http://www.sitemaps.org/schemas/sitemap/0.9\">"
                                + "<sitemap><loc>" + url() + "/sitemap-pages.xml</loc></sitemap></sitemapindex>");
                case "/sitemap-pages.xml" -> send(ex, 200, "application/xml",
                        "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                                + "<urlset xmlns=\"http://www.sitemaps.org/schemas/sitemap/0.9\">"
                                + "<url><loc>" + url() + "/widgets.html</loc></url>"
                                + "<url><loc>" + url() + "/shadow.html</loc></url>"
                                + "<url><loc>https://elsewhere.example/about</loc></url></urlset>");
                case "/files/report.csv" -> {
                    ex.getResponseHeaders().add("Content-Disposition", "attachment; filename=\"report-2026.csv\"");
                    send(ex, 200, "text/csv", "id,name\n1,Ada\n2,Grace\n");
                }
                case "/api/danger" -> {
                    DANGEROUS_CLICKS.incrementAndGet();
                    send(ex, 200, "application/json", "{}");
                }
                case "/api/notes" -> {
                    NOTE_POSTS.incrementAndGet();
                    send(ex, 200, "application/json", "{}");
                }
                default -> {
                    if (path.startsWith("/members/")) {
                        CountDownLatch together = membersTogether;
                        if (together != null) {
                            together.countDown();
                            try {
                                // a second Chrome can take half a minute and more to start on a busy machine;
                                // if none comes, the test fails on its own ("the second browser visited pages")
                                together.await(150, TimeUnit.SECONDS);
                            } catch (InterruptedException e) {
                                Thread.currentThread().interrupt();
                            }
                        }
                        // only for browsers that have been to members.html (its cookie): the others go to the login page
                        String cookie = String.valueOf(ex.getRequestHeaders().getFirst("Cookie"));
                        if (!cookie.contains("member=yes")) {
                            ex.getResponseHeaders().add("Location", "/login.html");
                            ex.sendResponseHeaders(302, -1);
                            return;
                        }
                        page(ex, "/items.html");
                        return;
                    }
                    page(ex, path.equals("/") ? "/home.html" : path.startsWith("/app") ? "/app.html" : path);
                }
            }
        } finally {
            ex.close();
        }
    }

    private static void login(HttpExchange ex) throws IOException {
        Map<String, String> form = form(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
        if (USER.equals(form.get("username")) && PASSWORD.equals(form.get("password"))) {
            String token = UUID.randomUUID().toString();
            SESSIONS.put(token, USER);
            SIGN_INS.incrementAndGet();
            ex.getResponseHeaders().add("Set-Cookie", "session=" + token + "; Path=/; HttpOnly");
            ex.getResponseHeaders().add("Location", "/home.html");
            ex.sendResponseHeaders(302, -1);
        } else {
            ex.getResponseHeaders().add("Location", "/login.html?error=1");
            ex.sendResponseHeaders(302, -1);
        }
    }

    private static void me(HttpExchange ex) throws IOException {
        String cookie = ex.getRequestHeaders().getFirst("Cookie");
        String user = null;
        if (cookie != null) {
            for (String part : cookie.split(";")) {
                String[] kv = part.trim().split("=", 2);
                if (kv.length == 2 && kv[0].equals("session")) {
                    user = SESSIONS.get(kv[1]);
                }
            }
        }
        if (user == null) {
            send(ex, 401, "application/json", "{\"error\":\"not signed in\"}");
        } else {
            send(ex, 200, "application/json", "{\"user\":\"" + user + "\"}");
        }
    }

    private static void page(HttpExchange ex, String path) throws IOException {
        try (InputStream in = LocalSite.class.getClassLoader().getResourceAsStream("site" + path)) {
            if (in == null || path.contains("..")) {
                send(ex, 404, "text/plain", "not found");
                return;
            }
            send(ex, 200, path.endsWith(".html") ? "text/html; charset=utf-8" : "text/plain", new String(in.readAllBytes(), StandardCharsets.UTF_8));
        }
    }

    private static void send(HttpExchange ex, int status, String type, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().add("Content-Type", type);
        ex.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
        if (bytes.length > 0) {
            ex.getResponseBody().write(bytes);
        }
    }

    private static Map<String, String> form(String body) {
        Map<String, String> out = new HashMap<>();
        for (String pair : body.split("&")) {
            String[] kv = pair.split("=", 2);
            if (kv.length == 2) {
                out.put(URLDecoder.decode(kv[0], StandardCharsets.UTF_8), URLDecoder.decode(kv[1], StandardCharsets.UTF_8));
            }
        }
        return out;
    }
}
