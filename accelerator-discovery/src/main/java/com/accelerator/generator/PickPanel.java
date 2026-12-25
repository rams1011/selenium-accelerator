package com.accelerator.generator;

import com.accelerator.config.ConfigManager;
import com.accelerator.repository.ObjectRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.openqa.selenium.Dimension;
import org.openqa.selenium.JavascriptException;
import org.openqa.selenium.JavascriptExecutor;
import org.openqa.selenium.NoSuchWindowException;
import org.openqa.selenium.Point;
import org.openqa.selenium.UnhandledAlertException;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.WebDriverException;
import org.openqa.selenium.WebElement;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * {@code pick --panel}: the browser extension's panel in a window beside the browser. The panel is the extension's own
 * (extension/panel.*), and so is the script that picks in the page (extension/page.js); generator/panel-host.js stands
 * in for the extension functions and asks this class, over a server that only this computer reaches, at an address
 * with a secret in it. The list is kept here, so what wasn't saved is added to the page files at the end.
 */
final class PickPanel implements AutoCloseable {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final int WIDTH = 430;
    /** The panel's own files, by name -> content type. */
    private static final Map<String, String> FILES = Map.of("panel.css", "text/css", "panel.js", "text/javascript",
            "resolve.js", "text/javascript", "model.js", "text/javascript", "export-yaml.js", "text/javascript",
            "export-java.js", "text/javascript", "export-zip.js", "text/javascript");
    /** page.js's messages to the panel, collected in the page until {@link #step()} takes them. */
    private static final String MESSAGES = """
            const waiting = new Map();
            window.__accOut = [];
            window.__accAnswer = (id, value) => { const f = waiting.get(id); waiting.delete(id); if (f) f(value); };
            const chrome = { runtime: { sendMessage: message => new Promise(ok => {
              const id = message.pick && message.type === 'acc-picked' ? message.pick : '';
              if (id) waiting.set(id, ok); else ok();
              window.__accOut.push(JSON.stringify({ id, message }));
            }) } };
            """;

    /** The window or the browser was closed: the person has finished. */
    static final class Closed extends RuntimeException {
        Closed(String message) {
            super(message);
        }
    }

    private final WebDriver driver;
    private final Options o;
    private final String inject;
    private final HttpServer server;
    private final ExecutorService threads = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "pick-panel");
        t.setDaemon(true);
        return t;
    });
    private final String secret = UUID.randomUUID().toString().replace("-", "");
    private final LinkedBlockingQueue<Map<String, Object>> events = new LinkedBlockingQueue<>();
    /** The panel's list: page key -> { url, name, elements, frames, at }. */
    private final Map<String, JsonNode> kept = new LinkedHashMap<>();
    /** Page key -> its elements when they were last saved. */
    private final Map<String, JsonNode> saved = new HashMap<>();
    /** The application's windows, the newest last. */
    private final Set<String> windows = new LinkedHashSet<>();
    private String panel;
    private String lastUrl;

    private PickPanel(WebDriver driver, Options o) throws IOException {
        this.driver = driver;
        this.o = o;
        this.inject = MESSAGES + ExtensionWriter.resource("extension/resolve.js") + "\n" + ExtensionWriter.pageScript();
        this.server = HttpServer.create(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0);
        server.setExecutor(threads);
        server.createContext("/", this::serve);
        server.start();
    }

    /** Opens the panel beside the browser, which shows the application already. */
    static PickPanel open(WebDriver driver, Options o) throws IOException {
        if (ConfigManager.gridUrl() != null && !ConfigManager.gridUrl().isBlank()) {
            throw new IllegalArgumentException("--panel needs a browser on this computer, not one on a grid");
        }
        PickPanel p = new PickPanel(driver, o);
        try {
            p.openWindow();
            return p;
        } catch (RuntimeException e) {
            p.close();
            throw e;
        }
    }

    /** pick --panel on the command line: until a window is closed, q, or Ctrl+C. */
    static int run(WebDriver driver, Options o, ConsoleInput console) throws IOException {
        AtomicBoolean quit = new AtomicBoolean();
        try (PickPanel p = open(driver, o)) {
            System.out.println();
            System.out.println(">>> Click Pick in the panel, then the elements you want. Save to project adds them to " + o.outDir);
            System.out.println(">>> Finish: close the browser or the panel, or type q and Enter here. What isn't saved yet is saved then.");
            console.onLine(line -> {
                if (List.of("q", "quit", "exit").contains(line.toLowerCase(java.util.Locale.ROOT))) {
                    quit.set(true);
                } else {
                    System.out.println("  q + Enter: finish");
                }
            });
            Thread hook = new Thread(p::saveRest, "pick-shutdown");   // Ctrl+C
            Runtime.getRuntime().addShutdownHook(hook);
            try {
                while (!quit.get()) {
                    p.step();
                    Thread.sleep(150);
                }
            } catch (Closed e) {
                System.out.println(e.getMessage());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                try {
                    Runtime.getRuntime().removeShutdownHook(hook);
                    p.saveRest();
                } catch (IllegalStateException ignored) {
                    // the JVM is stopping: the hook saves
                }
            }
        }
        return 0;
    }

    @Override
    public void close() {
        server.stop(0);
        threads.shutdownNow();
    }

    String panelWindow() {
        return panel;
    }

    // ------------------------------------------------------------------ the windows

    /** A window of its own on the right, the application's on the left of it. The application never sees its address. */
    private synchronized void openWindow() {
        windows.addAll(driver.getWindowHandles());
        String app = driver.getWindowHandle();
        List<?> screen = (List<?>) js("return [screen.availLeft || 0, screen.availTop || 0, screen.availWidth, screen.availHeight]");
        int left = number(screen.get(0));
        int top = number(screen.get(1));
        int width = number(screen.get(2));
        int height = number(screen.get(3));
        js("window.open('about:blank', '_blank', 'popup,noopener,width=" + WIDTH + ",height=" + height + "')");
        long until = System.currentTimeMillis() + 10_000;
        while (panel == null) {
            panel = driver.getWindowHandles().stream().filter(h -> !windows.contains(h)).findFirst().orElse(null);
            if (panel == null && System.currentTimeMillis() > until) {
                throw new IllegalStateException("The browser didn't open the panel's window");
            }
        }
        int appWidth = Math.max(500, width - WIDTH);
        place(left, top, appWidth, height);
        driver.switchTo().window(panel);
        place(left + appWidth, top, WIDTH, height);
        driver.get("http://127.0.0.1:" + server.getAddress().getPort() + "/" + secret + "/panel.html");
        driver.switchTo().window(app);
    }

    private void place(int x, int y, int width, int height) {
        driver.manage().window().setPosition(new Point(x, y));
        driver.manage().window().setSize(new Dimension(width, height));
    }

    private static int number(Object n) {
        return ((Number) n).intValue();
    }

    /** One look at the browser: follows its windows, and tells the panel of a new page and of what was picked. */
    synchronized void step() {
        try {
            followWindows();
            List<?> now = (List<?>) js("return [location.href, document.readyState, !!globalThis.__accPage,"
                    + " window.__accOut ? window.__accOut.splice(0) : []]");
            String url = String.valueOf(now.get(0));
            for (Object message : (List<?>) now.get(3)) {
                Map<String, Object> event = new HashMap<>(JSON.readValue(String.valueOf(message), Map.class));
                event.put("type", "message");
                events.add(event);
            }
            // a page without our script is a new one, even at the same address
            if ("complete".equals(now.get(1)) && (!url.equals(lastUrl) || !Boolean.TRUE.equals(now.get(2)) && !told)) {
                lastUrl = url;
                told = true;
                events.add(Map.of("type", "page"));
            }
            if (Boolean.TRUE.equals(now.get(2))) {
                told = false;
            }
        } catch (UnhandledAlertException e) {
            // the person is answering the browser's own dialog
        } catch (Closed e) {
            throw e;
        } catch (WebDriverException e) {
            if (WatchPage.browserGone(e)) {
                throw new Closed("The browser was closed.");
            }
            // loading: look again next time
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The panel was told of a page that doesn't have our script yet. */
    private boolean told;

    private void followWindows() {
        Set<String> now = driver.getWindowHandles();
        if (!now.contains(panel)) {
            throw new Closed("The panel was closed.");
        }
        windows.retainAll(now);
        List<String> opened = now.stream().filter(h -> !h.equals(panel) && !windows.contains(h)).toList();
        windows.addAll(opened);
        if (windows.isEmpty()) {
            throw new Closed("The browser was closed.");
        }
        String newest = new ArrayList<>(windows).get(windows.size() - 1);
        if (!opened.isEmpty()) {
            driver.switchTo().window(newest);
            return;
        }
        try {
            driver.getWindowHandle();
        } catch (NoSuchWindowException e) {
            driver.switchTo().window(newest);
        }
    }

    private Object js(String script, Object... args) {
        return ((JavascriptExecutor) driver).executeScript(script, args);
    }

    // ------------------------------------------------------------------ what the panel asks

    private void serve(HttpExchange x) throws IOException {
        try (x) {
            String path = x.getRequestURI().getPath();
            String host = "127.0.0.1:" + server.getAddress().getPort();
            // the secret keeps out other programs and pages; the host, a site whose name points at this computer
            if (!host.equals(x.getRequestHeaders().getFirst("Host")) || !path.startsWith("/" + secret + "/")) {
                x.sendResponseHeaders(404, -1);
                return;
            }
            String name = path.substring(secret.length() + 2);
            switch (name) {
                case "panel.html" -> send(x, "text/html", ExtensionWriter.resource("extension/panel.html")
                        .replace("<script src=\"settings.js\">", "<script src=\"host.js\"></script>\n  <script src=\"settings.js\">"));
                case "host.js" -> send(x, "text/javascript", ExtensionWriter.resource("generator/panel-host.js"));
                case "settings.js" -> send(x, "text/javascript", "const ACC_SETTINGS = " + ExtensionWriter.script(ExtensionWriter.settings()) + ";");
                case "events" -> send(x, "application/json", JSON.writeValueAsString(nextEvents()));
                case "call" -> send(x, "application/json", JSON.writeValueAsString(answer(JSON.readTree(x.getRequestBody()))));
                default -> {
                    if (FILES.containsKey(name)) {
                        send(x, FILES.get(name), ExtensionWriter.resource("extension/" + name));
                    } else {
                        x.sendResponseHeaders(404, -1);
                    }
                }
            }
        }
    }

    private static void send(HttpExchange x, String type, String text) throws IOException {
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        x.getResponseHeaders().set("Content-Type", type + "; charset=utf-8");
        x.getResponseHeaders().set("Cache-Control", "no-store");
        x.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
        x.getResponseHeaders().set("Content-Security-Policy", "default-src 'self'; frame-ancestors 'none'; base-uri 'none'");
        x.sendResponseHeaders(200, bytes.length);
        x.getResponseBody().write(bytes);
    }

    /** The events since the last call; waits for one up to 20 s. */
    private List<Map<String, Object>> nextEvents() {
        List<Map<String, Object>> out = new ArrayList<>();
        try {
            Map<String, Object> first = events.poll(20, TimeUnit.SECONDS);
            if (first != null) {
                out.add(first);
                events.drainTo(out);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return out;
    }

    private Map<String, Object> answer(JsonNode q) {
        Map<String, Object> out = new HashMap<>();
        try {
            out.put("result", ask(q));
        } catch (UnhandledAlertException e) {
            out.put("error", "The browser shows a dialog: answer it, then try again.");
        } catch (JavascriptException e) {
            out.put("error", "This page can't be read: " + Cli.brief(e));
        } catch (WebDriverException e) {
            out.put("error", "The page didn't answer. Try again when it has loaded.");
        } catch (IOException | RuntimeException e) {
            out.put("error", String.valueOf(e.getMessage()));
        }
        return out;
    }

    private synchronized Object ask(JsonNode q) throws IOException {
        switch (q.path("op").asText()) {
            case "kept" -> {
                return kept;
            }
            case "keep" -> {
                q.path("items").fields().forEachRemaining(e -> kept.put(e.getKey(), e.getValue()));
                return null;
            }
            case "forget" -> {
                q.path("keys").forEach(k -> kept.remove(k.asText()));
                return null;
            }
            case "run" -> {
                return inPage(q.path("name").asText(), JSON.convertValue(q.path("args"), List.class), q.path("frames").asBoolean());
            }
            case "answer" -> {
                js("if (window.__accAnswer) window.__accAnswer(arguments[0], arguments[1])", q.path("id").asText(),
                        JSON.convertValue(q.path("value"), Object.class));
                return null;
            }
            case "save" -> {
                List<Map<String, Object>> done = new ArrayList<>();
                for (JsonNode page : q.path("pages")) {
                    done.add(save(page, true));
                }
                return done;
            }
            default -> throw new IllegalArgumentException("Unknown request");
        }
    }

    /** Runs a function of page.js in the page, and with {@code frames} in its frames too: [{frameId, result}]. */
    private List<Map<String, Object>> inPage(String name, List<?> args, boolean frames) {
        List<Map<String, Object>> out = new ArrayList<>();
        out.add(answerOf(0, name, args));
        if (!frames) {
            return out;
        }
        @SuppressWarnings("unchecked")
        List<WebElement> all = (List<WebElement>) js("return [...document.querySelectorAll('iframe, frame')]");
        try {
            for (int i = 0; i < all.size(); i++) {
                try {
                    driver.switchTo().frame(all.get(i));
                    out.add(answerOf(i + 1, name, args));
                } catch (WebDriverException e) {
                    // a frame that has gone, or that shows no page: the panel says it wasn't read
                } finally {
                    driver.switchTo().defaultContent();
                }
            }
        } finally {
            driver.switchTo().defaultContent();
        }
        return out;
    }

    private Map<String, Object> answerOf(int frame, String name, List<?> args) {
        String call = "const [name, args] = arguments; return (async () => globalThis.__accPage ? [await globalThis.__accPage[name](...args)] : null)()";
        Object r = js(call, name, args);
        if (r == null) {
            js(inject);
            r = js(call, name, args);
        }
        Map<String, Object> out = new HashMap<>();
        out.put("frameId", frame);
        out.put("result", ((List<?>) r).get(0));
        return out;
    }

    // ------------------------------------------------------------------ the page files

    /** Adds a page of the panel's list to its page file; {@code live}: the browser can still be asked. */
    private Map<String, Object> save(JsonNode page, boolean live) throws IOException {
        String url = page.path("url").asText();
        String name = page.path("name").asText().trim();
        if (name.isEmpty()) {
            throw new IllegalArgumentException("The page has no name");
        }
        Path file = o.outDir.resolve(ObjectRepository.fileName(name) + ".yaml");
        List<ScannedElement> elements = new ArrayList<>();
        page.path("elements").forEach(e -> elements.add(element(e)));
        Map<String, String> frames = new LinkedHashMap<>();
        page.path("frames").fields().forEachRemaining(f -> frames.put(f.getKey(), f.getValue().asText()));
        // fingerprints are of the elements as they are on the page: only when it is the one in front
        WebDriver open = live && Urls.key(Urls.clean(driver.getCurrentUrl())).equals(Urls.key(Urls.clean(url))) ? driver : null;
        boolean isNew = !Files.exists(file);
        Capture.Found found = Capture.addFound(open, Urls.clean(url), name, file, elements, frames, WritePolicy.of(o));
        saved.put(keyOf(page), page.path("elements"));
        String text = (found.added() == 0 && found.already() > 0 ? "nothing new" : found.added() + " added")
                + (isNew && found.added() > 0 ? " (new file)" : "") + (found.already() > 0 ? ", " + found.already() + " already there" : "");
        System.out.println("  " + file.getFileName() + ": " + text);
        return Map.of("file", file.getFileName().toString(), "added", found.added(), "text", text, "notes", found.notes());
    }

    private static String keyOf(JsonNode page) {
        return page.path("url").asText() + " " + page.path("name").asText();
    }

    private static ScannedElement element(JsonNode e) {
        List<String> locators = new ArrayList<>();
        e.path("locators").forEach(l -> locators.add(l.asText()));
        Map<String, String> params = new LinkedHashMap<>();
        e.path("params").fields().forEachRemaining(p -> params.put(p.getKey(), p.getValue().asText()));
        ScannedElement out = new ScannedElement(e.path("name").asText(), e.path("kind").asText(), locators, e.path("quality").asText(), params);
        e.path("rules").fields().forEachRemaining(r -> out.rules.put(r.getKey(), JSON.convertValue(r.getValue(), Object.class)));
        out.frame = e.path("frame").asText(null);
        out.review = e.path("review").asText(null);
        out.pick = e.path("pick").asText(null);
        out.slot = !params.isEmpty();
        return out;
    }

    /** At the end: what is in the list and not in the page files yet. */
    synchronized void saveRest() {
        for (JsonNode page : List.copyOf(kept.values())) {
            if (page.path("elements").isEmpty() || page.path("elements").equals(saved.get(keyOf(page)))) {
                continue;
            }
            try {
                save(page, false);
            } catch (IOException | RuntimeException e) {
                System.out.println("  '" + page.path("name").asText() + "' could not be saved: " + e.getMessage());
            }
        }
    }
}
