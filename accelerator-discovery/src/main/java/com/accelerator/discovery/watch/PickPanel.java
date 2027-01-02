package com.accelerator.discovery.watch;

import com.accelerator.config.ConfigManager;
import com.accelerator.config.Resources;
import com.accelerator.discovery.extension.ExtensionWriter;
import com.accelerator.discovery.options.ConsoleInput;
import com.accelerator.discovery.options.Options;
import com.accelerator.discovery.pagefile.Capture;
import com.accelerator.discovery.pagefile.PageFiles;
import com.accelerator.discovery.pagefile.StartPage;
import com.accelerator.discovery.pagefile.WritePolicy;
import com.accelerator.discovery.scan.ScannedElement;
import com.accelerator.discovery.support.Urls;
import com.accelerator.driver.Bidi;
import com.accelerator.healing.Fingerprints;
import com.accelerator.repository.ObjectRepository;
import com.accelerator.support.Text;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.openqa.selenium.By;
import org.openqa.selenium.Dimension;
import org.openqa.selenium.HasCapabilities;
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
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

/**
 * The panel of {@code pick} and {@code watch}: the browser extension's panel at the side of the browser window, put there
 * by a small extension that is added for this session; or, where the browser takes no extension or with
 * {@code generator.panel=window}, in a window beside the browser. The panel is the extension's own (extension/panel.*),
 * and so is the script that picks in the page (extension/page.js); generator/panel-host.js stands in for the extension
 * functions and asks this class, over a server that only this computer reaches, at an address with a secret in it. The
 * list is kept here: closing the panel loses nothing, and what wasn't saved is added to the page files at the end.
 * {@link #run} is {@code pick}; for {@code watch}, {@link Watcher} tells it what was written ({@link #wrote}). Calls that
 * use the driver hold this object's lock, since the panel's questions come on threads of their own.
 */
public final class PickPanel implements AutoCloseable {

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
            window.addEventListener('keydown', e => {
              if (!e.altKey || !e.shiftKey || (e.code !== 'KeyP' && e.code !== 'KeyC')) return;
              if (e.code === 'KeyP' && globalThis.__accPage && globalThis.__accPage.picker()) return;   // pick mode hears it itself
              e.preventDefault();
              e.stopImmediatePropagation();
              window.__accOut.push(JSON.stringify({ id: '', message: { type: 'acc-command', command: e.code === 'KeyP' ? 'pick' : 'capture' } }));
            }, true);
            """;

    /** The window or the browser was closed: the person has finished. */
    static final class Closed extends RuntimeException {
        Closed(String message) {
            super(message);
        }
    }

    /** Told when elements of the page at {@code url} are saved to its file. */
    interface Saved {
        void saved(String url, String text, int added);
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
    /** The application's windows, the newest last. */
    private final Set<String> windows = new LinkedHashSet<>();
    /** The panel's own window; null when it is at the side of the browser's. */
    private String panel;
    /** The extension's folder, null without one. */
    private Path folder;
    /** The panel's requests for events that wait now, and when the last one ended. */
    private final AtomicInteger waiting = new AtomicInteger();
    private volatile long lastAsked;
    private boolean panelThere;
    private String lastUrl;
    private Saved saved = (url, text, added) -> { };

    private PickPanel(WebDriver driver, Options o) throws IOException {
        this.driver = driver;
        this.o = o;
        this.inject = MESSAGES + Resources.builtIn("extension/resolve.js") + "\n" + ExtensionWriter.pageScript();
        this.server = HttpServer.create(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0);
        server.setExecutor(threads);
        server.createContext("/", this::serve);
        server.start();
    }

    private static boolean inside() {
        String where = ConfigManager.get("generator.panel", "side");
        if (!where.equals("side") && !where.equals("window")) {
            throw new IllegalArgumentException("generator.panel is side or window, not " + where);
        }
        return where.equals("side");
    }

    /** Opens the panel; the application's page is opened after it. */
    static PickPanel open(WebDriver driver, Options o) throws IOException {
        if (ConfigManager.gridUrl() != null && !ConfigManager.gridUrl().isBlank()) {
            throw new IllegalArgumentException("The panel needs a browser on this computer, not one on a grid");
        }
        PickPanel p = new PickPanel(driver, o);
        try {
            if (inside()) {
                try {
                    p.openInside();
                    return p;
                } catch (IOException | RuntimeException e) {
                    System.out.println("The panel gets a window of its own, beside the browser: it couldn't open inside it ("
                            + Text.brief(e) + ")");
                    p.deleteFolder();
                }
            }
            p.openWindow();
            return p;
        } catch (RuntimeException e) {
            p.close();
            throw e;
        }
    }

    /** pick on the command line: until a window is closed, q, or Ctrl+C. */
    public static int run(WebDriver driver, Options o, ConsoleInput console) throws IOException {
        AtomicBoolean quit = new AtomicBoolean();
        try (PickPanel p = open(driver, o)) {
            synchronized (p) {   // the panel's questions wait until the page is there
                StartPage.open(driver, o, null);
            }
            System.out.println();
            System.out.println(">>> Click Pick in the panel, then the elements you want. Save to project adds them to " + o.outDir);
            System.out.println(p.whereItIs());
            System.out.println(">>> Finish: close the browser, or type q and Enter here. What isn't saved yet is saved then.");
            console.onLine(line -> {
                switch (line.toLowerCase(Locale.ROOT)) {
                    case "q", "quit", "exit" -> quit.set(true);
                    case "p", "pick" -> p.command("pick");
                    case "c", "capture" -> p.command("capture");
                    default -> System.out.println("  " + KEYS);
                }
            });
            Thread hook = new Thread(() -> {
                p.saveRest();
                p.deleteFolder();
            }, "pick-shutdown");   // Ctrl+C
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

    /** What the console answers to anything it doesn't know. */
    static final String KEYS = "p + Enter: pick elements; c + Enter: capture what is on screen; q + Enter: finish";

    String whereItIs() {
        return panel == null ? ">>> Closed the panel? Click Open panel at the right of the page: the list is still there."
                : ">>> The panel is a window of its own. Closing it finishes too.";
    }

    void onSaved(Saved to) {
        saved = to;
    }

    /** Presses the panel's button {@code pick} or {@code capture}. */
    void command(String button) {
        if (panel == null && !panelAsks()) {
            System.out.println("  the panel is closed: click Open panel at the right of the page first");
            return;
        }
        events.add(Map.of("type", "message", "message", Map.of("type", "acc-command", "command", button)));
    }

    /**
     * Shows elements that were written to the page file {@code name} from the page at {@code url}; none: only that the
     * page has this name. The panel adds them to its list itself, also when it is closed now and opened again later.
     */
    void wrote(String url, String name, List<ScannedElement> elements, Map<String, String> frames, String text) {
        List<Map<String, Object>> list = new ArrayList<>();
        for (ScannedElement e : elements) {
            Map<String, Object> m = new HashMap<>();
            m.put("name", e.name);
            m.put("file", e.name);
            m.put("kind", e.kind);
            m.put("locators", e.locators);
            m.put("strategies", e.strategies);
            m.put("quality", e.quality);
            m.put("params", e.params);
            m.put("rules", e.rules);
            m.put("review", e.review);
            m.put("frame", e.frame);
            list.add(m);
        }
        events.add(Map.of("type", "wrote", "page", Map.of("url", url, "name", name, "elements", list, "frames", frames,
                "text", text == null ? "" : text)));
    }

    @Override
    public void close() {
        server.stop(0);
        threads.shutdownNow();
        deleteFolder();
    }

    /** The names in the panel's list, of every page. */
    synchronized List<String> listed() {
        List<String> names = new ArrayList<>();
        kept.values().forEach(p -> p.path("elements").forEach(e -> names.add(e.path("name").asText())));
        return names;
    }

    String panelWindow() {
        return panel;
    }

    // ------------------------------------------------------------------ the windows

    private String address() {
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/" + secret + "/";
    }

    /**
     * At the side of the browser's window: adds the extension, and clicks its button on a page of ours, since a browser
     * opens a side panel only after a click. The panel then stays while the person goes from page to page.
     */
    private synchronized void openInside() throws IOException {
        String browser = driver instanceof HasCapabilities c ? c.getCapabilities().getBrowserName().toLowerCase(Locale.ROOT) : "";
        if (!browser.contains("chrome") && !browser.contains("edge")) {
            throw new IllegalStateException("only Chrome and Edge can");
        }
        folder = Files.createTempDirectory("pick-panel-extension");
        for (String name : FILES.keySet()) {
            Files.writeString(folder.resolve(name), Resources.builtIn("extension/" + name));
        }
        Files.writeString(folder.resolve("panel.html"), panelPage("<script src=\"connect.js\"></script>\n  "));
        Files.writeString(folder.resolve("connect.js"), "window.accBase = " + JSON.writeValueAsString(address()) + ";");
        Files.writeString(folder.resolve("settings.js"), settings());
        Files.writeString(folder.resolve("host.js"), Resources.builtIn("generator/panel-host.js"));
        Files.writeString(folder.resolve("worker.js"), Resources.builtIn("generator/panel-worker.js"));
        Files.writeString(folder.resolve("open.js"), Resources.builtIn("generator/panel-open.js"));
        Files.writeString(folder.resolve("manifest.json"), JSON.writeValueAsString(Map.of(
                "manifest_version", 3, "name", "Accelerator Picker", "version", "1.0", "minimum_chrome_version", "116",
                "permissions", List.of("sidePanel"), "host_permissions", List.of("http://127.0.0.1/*"),
                "action", Map.of("default_title", "Open the panel"), "background", Map.of("service_worker", "worker.js"),
                "side_panel", Map.of("default_path", "panel.html"),
                "content_scripts", List.of(Map.of("matches", List.of("<all_urls>"), "js", List.of("open.js"))))));
        Bidi.installExtension(driver, folder);
        driver.get(address() + "start.html");
        windows.addAll(driver.getWindowHandles());
        waitFor("its button isn't on the page", () -> Boolean.TRUE.equals(
                js("const b = document.querySelector('acc-side'); return !!b && b.getBoundingClientRect().width > 0")));
        driver.findElement(By.cssSelector("acc-side")).click();
        waitFor("the side panel didn't open", this::panelAsks);
        panelThere = true;
    }

    private static void waitFor(String otherwise, BooleanSupplier done) {
        long until = System.currentTimeMillis() + 15_000;
        while (!done.getAsBoolean()) {
            if (System.currentTimeMillis() > until) {
                throw new IllegalStateException(otherwise);
            }
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
        }
    }

    /** The panel is open: it asks for events all the time. */
    boolean panelAsks() {
        return waiting.get() > 0 || System.currentTimeMillis() - lastAsked < 1500;
    }

    private void deleteFolder() {
        if (folder == null) {
            return;
        }
        try (var files = Files.list(folder)) {
            for (Path f : files.toList()) {
                Files.deleteIfExists(f);
            }
            Files.deleteIfExists(folder);
        } catch (IOException e) {
            // left in the temp folder
        }
        folder = null;
    }

    private static String panelPage(String first) throws IOException {
        return Resources.builtIn("extension/panel.html")
                .replace("<script src=\"settings.js\">", first + "<script src=\"host.js\"></script>\n  <script src=\"settings.js\">");
    }

    /** The extension's settings, and what the project calls the pages it has files for. */
    private String settings() throws IOException {
        Map<String, Object> all = new HashMap<>(ExtensionWriter.settings());
        Map<String, String> pages = new HashMap<>();
        String base = ConfigManager.baseUrl();   // the files' addresses start after it, the browser's after the host
        String before = base == null ? "" : base.replaceFirst("^https?://[^/]+", "").replaceFirst("/$", "");
        PageFiles.byAddress(o.outDir).forEach((url, name) -> pages.putIfAbsent(before + url.replaceFirst("\\?.*$", ""), name));
        all.put("pages", pages);
        return "const ACC_SETTINGS = " + ExtensionWriter.script(all) + ";";
    }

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
        driver.get(address() + "panel.html");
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
            followPanel();
            List<?> now = (List<?>) js("return [location.href, document.readyState, !!globalThis.__accPage,"
                    + " window.__accOut ? window.__accOut.splice(0) : []]");
            String url = String.valueOf(now.get(0));
            for (Object message : (List<?>) now.get(3)) {
                Map<String, Object> event = new HashMap<>(JSON.readValue(String.valueOf(message), Map.class));
                if (event.get("message") instanceof Map<?, ?> m && "acc-command".equals(m.get("type"))) {
                    command(String.valueOf(m.get("command")));
                    continue;
                }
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

    /** The side panel was closed: picking stops, since there is no list to add to. The list itself is kept here. */
    private void followPanel() {
        if (panel != null || panelThere == panelAsks()) {
            return;
        }
        panelThere = !panelThere;
        if (!panelThere) {
            events.removeIf(e -> !"wrote".equals(e.get("type")));   // what was written is listed when it opens again
            js("if (globalThis.__accPage && globalThis.__accPage.picker()) globalThis.__accPage.pick(false)");
        }
    }

    private void followWindows() {
        Set<String> now = driver.getWindowHandles();
        if (panel != null && !now.contains(panel)) {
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
                case "panel.html" -> send(x, "text/html", panelPage(""));
                case "start.html" -> send(x, "text/html", "<!doctype html><title>Accelerator Picker</title><p>Opening the panel…</p>");
                case "host.js" -> send(x, "text/javascript", Resources.builtIn("generator/panel-host.js"));
                case "settings.js" -> send(x, "text/javascript", settings());
                case "events" -> send(x, "application/json", JSON.writeValueAsString(nextEvents()));
                case "call" -> send(x, "application/json", JSON.writeValueAsString(answer(JSON.readTree(x.getRequestBody()))));
                default -> {
                    if (FILES.containsKey(name)) {
                        send(x, FILES.get(name), Resources.builtIn("extension/" + name));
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

    /** The events since the last call; waits for one up to 2 s, so that a closed panel is noticed soon. */
    private List<Map<String, Object>> nextEvents() {
        List<Map<String, Object>> out = new ArrayList<>();
        waiting.incrementAndGet();
        try {
            Map<String, Object> first = events.poll(2, TimeUnit.SECONDS);
            if (first != null) {
                out.add(first);
                events.drainTo(out);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            lastAsked = System.currentTimeMillis();
            waiting.decrementAndGet();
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
            out.put("error", "This page can't be read: " + Text.brief(e));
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
            case "drop" -> {
                return drop(q.path("page").asText(), q.path("element").asText());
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

    /**
     * Saves a page of the panel's list in its page file: elements the file doesn't have are added, those it has
     * ({@code file}: their name in it) get the name and locators they were given in the list. {@code live}: the browser
     * can still be asked. Marks the elements of {@code page} as saved.
     */
    private Map<String, Object> save(JsonNode page, boolean live) throws IOException {
        String url = page.path("url").asText();
        String name = page.path("name").asText().trim();
        if (name.isEmpty()) {
            throw new IllegalArgumentException("The page has no name");
        }
        Path file = o.outDir.resolve(ObjectRepository.fileName(name) + ".yaml");
        boolean isNew = !Files.exists(file);
        List<String> notes = new ArrayList<>();
        List<ObjectNode> fresh = new ArrayList<>();
        int changed = 0;
        for (JsonNode n : page.path("elements")) {
            ObjectNode e = (ObjectNode) n;
            String before = e.path("file").asText(null);
            if (before == null || isNew || !inFile(file).containsKey(before)) {
                fresh.add(e);
            } else if (unsaved(e)) {
                changed += change(file, before, e, notes) ? 1 : 0;
            }
        }
        List<ScannedElement> elements = new ArrayList<>();
        fresh.forEach(e -> elements.add(element(e)));
        Map<String, String> frames = new LinkedHashMap<>();
        page.path("frames").fields().forEachRemaining(f -> frames.put(f.getKey(), f.getValue().asText()));
        // fingerprints are of the elements as they are on the page: only when it is the one in front
        WebDriver open = live && Urls.key(Urls.clean(driver.getCurrentUrl())).equals(Urls.key(Urls.clean(url))) ? driver : null;
        Capture.Found found = Capture.addFound(open, Urls.clean(url), name, file, elements, frames, WritePolicy.of(o));
        notes.addAll(found.notes());
        for (int i = 0; i < fresh.size(); i++) {
            isSaved(fresh.get(i), found.names().get(i));
        }
        List<String> parts = new ArrayList<>();
        if (found.added() > 0) {
            parts.add(found.added() + " added" + (isNew ? " (new file)" : ""));
        }
        if (changed > 0) {
            parts.add(changed + " changed");
        }
        if (parts.isEmpty()) {
            parts.add("nothing new");
        }
        if (found.already() > 0) {
            parts.add(found.already() + " already there");
        }
        String text = String.join(", ", parts);
        String fileName = file.getFileName().toString();
        System.out.println("  " + fileName + ": " + text);
        saved.saved(Urls.clean(url), text + " (" + fileName + ")", found.added());
        List<String> names = new ArrayList<>();
        page.path("elements").forEach(e -> names.add(e.path("file").asText()));
        return Map.of("file", fileName, "added", found.added(), "text", text, "notes", notes, "names", names);
    }

    private static Map<String, List<String>> inFile(Path file) throws IOException {
        return PageFiles.read(Files.readString(file, StandardCharsets.UTF_8)).elements();
    }

    /** It isn't in the page file, or was renamed or given another first locator since. */
    private static boolean unsaved(JsonNode e) {
        return !e.path("file").asText("").equals(e.path("name").asText()) || e.path("changed").asBoolean();
    }

    private static void isSaved(ObjectNode e, String name) {
        e.put("name", name);
        e.put("file", name);
        e.remove("changed");
    }

    /** Gives the file's element {@code before} the name and locators of {@code e}; false when nothing had to change. */
    private static boolean change(Path file, String before, ObjectNode e, List<String> notes) throws IOException {
        Map<String, List<String>> there = inFile(file);
        String wanted = e.path("name").asText();
        boolean taken = there.keySet().stream().anyMatch(n -> n.equalsIgnoreCase(wanted) && !n.equals(before));
        if (taken) {
            notes.add("'" + before + "' keeps its name: " + file.getFileName() + " has another '" + wanted + "'");
        }
        String name = taken ? before : wanted;
        List<String> locators = there.get(before);
        if (e.path("changed").asBoolean()) {
            List<String> chosen = new ArrayList<>();
            e.path("locators").forEach(l -> chosen.add(l.asText()));
            locators.stream().filter(l -> !chosen.contains(l)).forEach(chosen::add);   // one added by hand stays
            locators = chosen;
        }
        boolean differs = !name.equals(before) || !locators.equals(there.get(before));
        if (differs) {
            PageFiles.write(file, PageFiles.replaceBlock(Files.readString(file, StandardCharsets.UTF_8), before, name, locators));
            String stem = file.getFileName().toString().replaceFirst("\\.yaml$", "");
            Map<String, Object> fingerprint = Fingerprints.get(stem, before);
            if (!name.equals(before) && fingerprint != null) {
                Fingerprints.put(stem, name, fingerprint);
                Fingerprints.save();
            }
        }
        isSaved(e, name);
        return differs;
    }

    /** Takes an element out of a page file. */
    private String drop(String pageName, String element) throws IOException {
        Path file = o.outDir.resolve(ObjectRepository.fileName(pageName) + ".yaml");
        if (!Files.exists(file) || !inFile(file).containsKey(element)) {
            return "'" + element + "' isn't in " + file.getFileName() + " any more.";
        }
        PageFiles.write(file, PageFiles.removeElement(Files.readString(file, StandardCharsets.UTF_8), element));
        System.out.println("  " + file.getFileName() + ": '" + element + "' removed");
        return "'" + element + "' is removed from " + file.getFileName() + ".";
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
            boolean rest = false;
            for (JsonNode e : page.path("elements")) {
                rest |= unsaved(e);
            }
            if (!rest) {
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
