package com.accelerator.driver;

import com.accelerator.config.ConfigManager;
import com.accelerator.secrets.SecretMasker;
import org.openqa.selenium.MutableCapabilities;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.bidi.HasBiDi;
import org.openqa.selenium.bidi.log.BaseLogEntry;
import org.openqa.selenium.bidi.log.LogLevel;
import org.openqa.selenium.bidi.log.StackFrame;
import org.openqa.selenium.bidi.module.LogInspector;
import org.openqa.selenium.bidi.module.Network;
import org.openqa.selenium.bidi.module.Script;
import org.openqa.selenium.bidi.network.BaseParameters;
import org.openqa.selenium.bidi.network.RequestData;
import org.openqa.selenium.bidi.script.ChannelValue;
import org.openqa.selenium.bidi.script.LocalValue;
import org.openqa.selenium.bidi.script.RemoteValue;
import org.openqa.selenium.remote.Augmenter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * WebDriver BiDi: the browser tells the framework what happens instead of being asked every half second. Chrome,
 * Edge and Firefox, locally and on a Grid; Safari (and any browser that doesn't offer it) keeps the older ways.
 * <ul>
 *   <li>Scripts the accelerator puts in pages (the page tracker, the recorder, the watch's Capture button) are
 *       preload scripts: in every page and frame before the page's own scripts, Firefox included. Without BiDi:
 *       the Chrome DevTools Protocol on Chrome and Edge, or added when first needed.</li>
 *   <li>Page errors (uncaught exceptions, console.error) and failed requests come from the browser's log and
 *       network events and are kept here, so they survive navigating to another site and include requests that
 *       aren't fetch/XHR (a form post, a page load) for {@link BrowserErrors}. Unhandled promise rejections and
 *       failed images, scripts and stylesheets still come from the page tracker.</li>
 *   <li>{@code waitFor: api} watches the browser's own network events ({@link #requestMark}, {@link #requestDone}).</li>
 *   <li>The recorder and watch scripts report to Java over a channel ({@link #preload(WebDriver, String, Consumer)}).</li>
 * </ul>
 * {@code browser.bidi=false} turns all of it off (the {@code webSocketUrl} capability isn't asked for).
 */
public final class Bidi {

    private static final Logger LOG = LoggerFactory.getLogger(Bidi.class);
    private static final Map<WebDriver, Session> SESSIONS = new ConcurrentHashMap<>();
    /** Requests for page resources: a failed image or stylesheet is the tracker's "resource" error, not "http". */
    private static final Set<String> RESOURCES = Set.of("image", "script", "style", "font", "audio", "video", "track",
            "manifest", "object", "embed", "paintworklet", "audioworklet", "xslt");
    private static final int KEEP = 500;

    /** What a browser's BiDi connection collected. */
    private static final class Session {
        final WebDriver bidi;
        final Script script;
        final List<AutoCloseable> modules = new ArrayList<>();
        final List<BrowserErrors.Error> errors = new ArrayList<>();
        /**
         * Requests by id, oldest first. Selenium hands events to listeners on several threads, so a request's end
         * can arrive before its start: whichever comes first makes the entry, and times are the browser's own.
         */
        final Map<String, Request> requests = new java.util.LinkedHashMap<>();

        Session(WebDriver bidi) {
            this.bidi = bidi;
            this.script = new Script(bidi);
            modules.add(script);
        }
    }

    private static final class Request {
        final String method;
        final String url;
        /** When it was sent (browser clock, ms); until the start event comes, when it ended. */
        long start;
        boolean done;

        Request(String method, String url, long start) {
            this.method = method;
            this.url = url;
            this.start = start;
        }
    }

    private Bidi() {
    }

    /** {@code browser.bidi} (default true). */
    public static boolean wanted() {
        return ConfigManager.getBoolean("browser.bidi", true);
    }

    /** Asks for a BiDi connection when the browser has one. */
    static void request(MutableCapabilities options, Browser kind) {
        if (wanted() && kind != Browser.SAFARI) {
            options.setCapability("webSocketUrl", true);
        }
    }

    /**
     * Adds an unpacked extension to a local Chrome or Edge, for this session only.
     *
     * @throws IllegalStateException when the browser has no BiDi connection or refuses the extension
     */
    public static void installExtension(WebDriver driver, java.nio.file.Path folder) {
        Session s = SESSIONS.get(driver);
        if (s == null) {
            throw new IllegalStateException("no WebDriver BiDi connection");
        }
        try {
            ((HasBiDi) s.bidi).maybeGetBiDi().orElseThrow().send(new org.openqa.selenium.bidi.Command<>("webExtension.install",
                    Map.of("extensionData", Map.of("type", "path", "path", folder.toAbsolutePath().toString())), Map.class));
        } catch (RuntimeException e) {
            throw new IllegalStateException("the browser refused the extension: "
                    + String.valueOf(e.getMessage()).lines().findFirst().orElse(""), e);
        }
    }

    /** Called by DriverFactory: listens to the browser's log and network events when BiDi is there. */
    static void start(WebDriver driver) {
        if (!wanted()) {
            return;
        }
        try {
            WebDriver d = driver instanceof HasBiDi ? driver : new Augmenter().augment(driver);
            if (!(d instanceof HasBiDi h) || h.maybeGetBiDi().isEmpty()) {
                LOG.debug("No BiDi connection: polling and DevTools are used");
                return;
            }
            Session s = new Session(d);
            listen(s);
            SESSIONS.put(driver, s);
            LOG.debug("BiDi events on");
        } catch (RuntimeException e) {
            LOG.debug("BiDi not used ({})", e.getMessage());
        }
    }

    /** True when this browser's BiDi connection is in use. */
    public static boolean active(WebDriver driver) {
        return driver != null && SESSIONS.containsKey(driver);
    }

    /**
     * Runs {@code source} (statements) in every new page and frame before the page's own scripts.
     *
     * @return false when there is no BiDi connection (or the browser refused it)
     */
    public static boolean preload(WebDriver driver, String source) {
        Session s = SESSIONS.get(driver);
        if (s == null) {
            return false;
        }
        try {
            s.script.addPreloadScript("() => {\n" + source + "\n}");
            return true;
        } catch (RuntimeException e) {
            LOG.debug("Preload script refused: {}", e.getMessage());
            return false;
        }
    }

    /**
     * As {@link #preload(WebDriver, String)}, with a channel back to Java: {@code source} can call
     * {@code __accSend(value)} (a string, number or JSON-like object), and {@code onMessage} gets the value.
     * The script is also run in the current page with the same channel.
     *
     * @return false when there is no BiDi connection: the caller polls instead
     */
    public static boolean preload(WebDriver driver, String source, Consumer<Object> onMessage) {
        Session s = SESSIONS.get(driver);
        if (s == null) {
            return false;
        }
        String channel = "acc-" + UUID.randomUUID();
        String function = "(__accSend) => {\n" + source + "\n}";
        try {
            s.script.onMessage(m -> {
                if (channel.equals(m.getChannel())) {
                    onMessage.accept(value(m.getData()));
                }
            });
            s.script.addPreloadScript(function, List.of(new ChannelValue(channel)));
        } catch (RuntimeException e) {
            LOG.debug("Preload script with a channel refused: {}", e.getMessage());
            return false;
        }
        try {
            List<LocalValue> args = List.of(new ChannelValue(channel));
            s.script.callFunctionInBrowsingContext(driver.getWindowHandle(), function, false,
                    Optional.of(args), Optional.empty(), Optional.empty());
        } catch (RuntimeException e) {
            LOG.debug("Script not run in the current page ({}); it runs from the next one", e.getMessage());
        }
        return true;
    }

    /** A mark to pass to {@link #requestDone}, the browser's clock: requests sent from now on count. */
    public static long requestMark(WebDriver driver) {
        Object now = ((org.openqa.selenium.JavascriptExecutor) driver).executeScript("return Date.now();");
        return now instanceof Number n ? n.longValue() : 0;
    }

    /** True once a request sent after the mark, whose url contains {@code part} (and method), has finished. */
    public static boolean requestDone(WebDriver driver, long mark, String part, String method) {
        Session s = SESSIONS.get(driver);
        if (s == null) {
            return false;
        }
        synchronized (s) {
            return s.requests.values().stream().anyMatch(r -> r.start >= mark && r.done && r.url.contains(part)
                    && (method == null || method.isEmpty() || r.method.equalsIgnoreCase(method)));
        }
    }

    /** The errors the browser reported over BiDi (none without BiDi). */
    static List<BrowserErrors.Error> errors(WebDriver driver) {
        Session s = SESSIONS.get(driver);
        if (s == null) {
            return List.of();
        }
        synchronized (s) {
            return List.copyOf(s.errors);
        }
    }

    /** Called when the browser closes. */
    static void release(WebDriver driver) {
        Session s = SESSIONS.remove(driver);
        if (s != null) {
            for (AutoCloseable m : s.modules) {
                try {
                    m.close();
                } catch (Exception ignored) {
                    // the browser may already be gone
                }
            }
        }
    }

    private static void listen(Session s) {
        LogInspector log = new LogInspector(s.bidi);
        s.modules.add(log);
        log.onJavaScriptException(e -> {
            // unhandled promise rejections are the tracker's (it marks them handled): the browser reports them
            // like any exception, so their kind would be lost
            String text = String.valueOf(e.getText());
            add(s, text.contains("(in promise)") ? "rejection" : "exception", text + stack(e), where(e));
        });
        log.onConsoleEntry(e -> {
            if (e.getLevel() == LogLevel.ERROR) {
                add(s, "console", String.valueOf(e.getText()), where(e));
            }
        });

        Network net = new Network(s.bidi);
        s.modules.add(net);
        int httpFrom = ConfigManager.getInt("browser.errors.http.from", 500);
        List<String> ignore = Arrays.stream(ConfigManager.get("wait.ignore.urls", "").split(","))
                .map(String::trim).filter(x -> !x.isEmpty()).toList();
        net.onBeforeRequestSent(e -> {
            RequestData r = e.getRequest();
            if (r != null) {
                synchronized (s) {
                    Request req = request(s, e);
                    req.start = Math.min(req.start, e.getTimestamp());   // a redirect keeps its first start
                }
            }
        });
        net.onResponseCompleted(e -> {
            int status = e.getResponseData() == null ? 0 : e.getResponseData().getStatus();
            if (status >= 300 && status < 400) {
                return;   // a redirect: the request goes on
            }
            done(s, e);
            if (status >= httpFrom && counts(e, ignore)) {
                add(s, "http", e.getRequest().getMethod() + " " + e.getRequest().getUrl() + " -> " + status, null);
            }
        });
        net.onFetchError(e -> {
            done(s, e);
            String why = String.valueOf(e.getErrorText());
            if (counts(e, ignore) && !why.contains("ERR_ABORTED") && !why.contains("NS_BINDING_ABORTED")) {
                add(s, "http", e.getRequest().getMethod() + " " + e.getRequest().getUrl() + " -> network error (" + why + ")", null);
            }
        });
    }

    /** A request whose failure is an "http" error: not a page resource, not ignored, not the browser's own. */
    private static boolean counts(BaseParameters e, List<String> ignore) {
        RequestData r = e.getRequest();
        if (r == null) {
            return false;
        }
        String url = String.valueOf(r.getUrl());
        String dest = r.getDestination() == null ? "" : r.getDestination();
        return !RESOURCES.contains(dest) && !url.endsWith("/favicon.ico") && ignore.stream().noneMatch(url::contains);
    }

    private static void done(Session s, BaseParameters e) {
        if (e.getRequest() != null) {
            synchronized (s) {
                request(s, e).done = true;
            }
        }
    }

    /** The request an event is about, made by its first event. */
    private static Request request(Session s, BaseParameters e) {
        synchronized (s) {
            RequestData r = e.getRequest();
            Request req = s.requests.get(r.getRequestId());
            if (req == null) {
                req = new Request(String.valueOf(r.getMethod()), String.valueOf(r.getUrl()), e.getTimestamp());
                s.requests.put(r.getRequestId(), req);
                if (s.requests.size() > KEEP) {
                    s.requests.remove(s.requests.keySet().iterator().next());
                }
            }
            return req;
        }
    }

    private static void add(Session s, String type, String message, String source) {
        BrowserErrors.Error err = new BrowserErrors.Error(type, SecretMasker.mask(message.length() > 1000
                ? message.substring(0, 1000) : message), source == null ? "" : SecretMasker.mask(source));
        synchronized (s) {
            s.errors.add(err);
            if (s.errors.size() > 200) {
                s.errors.remove(0);
            }
        }
    }

    private static String stack(BaseLogEntry e) {
        if (e.getStackTrace() == null || e.getStackTrace().getCallFrames() == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        e.getStackTrace().getCallFrames().stream().limit(10).forEach(f -> sb.append("\n    at ")
                .append(f.getFunctionName() == null || f.getFunctionName().isEmpty() ? "<anonymous>" : f.getFunctionName())
                .append(" (").append(f.getUrl()).append(':').append(f.getLineNumber() + 1).append(')'));
        return sb.toString();
    }

    /** The script and line the entry came from. */
    private static String where(BaseLogEntry e) {
        if (e.getStackTrace() != null && e.getStackTrace().getCallFrames() != null && !e.getStackTrace().getCallFrames().isEmpty()) {
            StackFrame f = e.getStackTrace().getCallFrames().get(0);
            return f.getUrl() + ":" + (f.getLineNumber() + 1);
        }
        return "";
    }

    /** A channel message's value as plain Java: strings, numbers, booleans, lists and maps. */
    @SuppressWarnings("unchecked")
    static Object value(RemoteValue v) {
        if (v == null) {
            return null;
        }
        Object raw = v.getValue().orElse(null);
        switch (v.getType()) {
            case "array" -> {
                List<Object> out = new ArrayList<>();
                if (raw instanceof List<?> list) {
                    list.forEach(o -> out.add(o instanceof RemoteValue r ? value(r) : o));
                }
                return out;
            }
            case "object" -> {
                Map<String, Object> out = new java.util.LinkedHashMap<>();
                if (raw instanceof Map<?, ?> map) {
                    map.forEach((k, o) -> out.put(String.valueOf(k instanceof RemoteValue r ? value(r) : k),
                            o instanceof RemoteValue r ? value(r) : o));
                } else if (raw instanceof List<?> pairs) {
                    for (Object p : pairs) {
                        if (p instanceof List<?> kv && kv.size() == 2) {
                            Object k = kv.get(0) instanceof RemoteValue r ? value(r) : kv.get(0);
                            out.put(String.valueOf(k), kv.get(1) instanceof RemoteValue r ? value(r) : kv.get(1));
                        }
                    }
                }
                return out;
            }
            default -> {
                return raw;
            }
        }
    }
}
