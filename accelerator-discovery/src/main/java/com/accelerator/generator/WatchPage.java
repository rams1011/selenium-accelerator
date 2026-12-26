package com.accelerator.generator;

import org.openqa.selenium.JavascriptExecutor;
import org.openqa.selenium.NoAlertPresentException;
import org.openqa.selenium.NoSuchSessionException;
import org.openqa.selenium.NoSuchWindowException;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.WebDriverException;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * The watch's bridge to the browser: which window and address are in front, the browser's own dialogs, the fields on
 * screen, the sign-in form check, and the Capture button with its status next to it (generator/watch.js). Knows
 * nothing about page files; {@link Watcher} decides what to do.
 */
final class WatchPage {

    private final WebDriver driver;
    private final String script;
    private final Set<String> windows = new LinkedHashSet<>();
    /** Capture requests that came over the WebDriver BiDi channel since the last step. */
    private final java.util.concurrent.atomic.AtomicInteger captures = new java.util.concurrent.atomic.AtomicInteger();
    /** Released by a capture request: the next step starts at once instead of after the pause. */
    private final java.util.concurrent.Semaphore wake = new java.util.concurrent.Semaphore(0);
    /** The page was shown as busy (input blocked) since {@link #startStep()}. */
    private boolean busyShown;

    WatchPage(WebDriver driver) throws IOException {
        this.driver = driver;
        this.script = Recorder.withScanHelpers(resource("generator/watch.js").replace("/*PICK*/", resource("generator/pick.js")));
        windows.addAll(driver.getWindowHandles());
        // with BiDi the Capture button is in every page before it shows, and a click reaches the generator at once
        com.accelerator.driver.Bidi.preload(driver, script, m -> {
            if ("capture".equals(m)) {
                captures.incrementAndGet();
                wake.release();
            } else if (m instanceof String text && text.startsWith("pick:")) {
                Pick p = Pick.parse(text.substring("pick:".length()));
                if (p != null) {
                    picks.add(p);
                    wake.release();
                }
            } else if (m instanceof String text && text.startsWith("click:")) {
                Click c = Click.parse(text.substring("click:".length()));
                if (c != null) {
                    lastClick.set(c);
                }
            } else if (m instanceof String text && text.startsWith("user:")) {
                typedUser.set(text.substring("user:".length()));
            }
        });
    }

    /**
     * An element the person clicked: its name and locators as the page scanner gives them, the page it was on, and
     * when the generator learnt of it (its own clock: the browser's may differ on a remote grid).
     */
    record Click(String name, String kind, List<String> locators, java.util.Map<String, String> values, String url, long seen) {

        private static final com.fasterxml.jackson.databind.ObjectMapper JSON = new com.fasterxml.jackson.databind.ObjectMapper();

        /** When it happened by the browser's clock (watch.js's Date.now()), or 0. */
        static long time(String json) {
            try {
                return JSON.readTree(json).path("time").asLong(0);
            } catch (IOException | RuntimeException e) {
                return 0;
            }
        }

        /** The click from watch.js's JSON, seen now, or null if it can't be read. */
        static Click parse(String json) {
            return parse(json, 0);
        }

        /** As {@link #parse(String)}, for a click that happened {@code agoMs} before now (by the browser's clock). */
        static Click parse(String json, long agoMs) {
            try {
                com.fasterxml.jackson.databind.JsonNode n = JSON.readTree(json);
                List<String> locators = new ArrayList<>();
                n.path("locators").forEach(l -> locators.add(l.asText()));
                if (locators.isEmpty()) {
                    return null;
                }
                java.util.Map<String, String> values = new java.util.LinkedHashMap<>();
                n.path("values").fields().forEachRemaining(v -> values.put(v.getKey(), v.getValue().asText()));
                return new Click(n.path("name").asText(""), n.path("kind").asText(""), List.copyOf(locators), values,
                        Urls.clean(n.path("url").asText("")), System.currentTimeMillis() - Math.max(0, agoMs));
            } catch (IOException | RuntimeException e) {
                return null;
            }
        }
    }

    /** Elements the person picked (the Pick button): the page they were on and each pick's number and name. */
    record Pick(String url, List<Capture.PickItem> items) {

        private static final com.fasterxml.jackson.databind.ObjectMapper JSON = new com.fasterxml.jackson.databind.ObjectMapper();

        /** The pick from watch.js's JSON ({url, items: [{n, all, label}]}), or null if it can't be read or is empty. */
        static Pick parse(String json) {
            try {
                com.fasterxml.jackson.databind.JsonNode n = JSON.readTree(json);
                List<Capture.PickItem> items = new ArrayList<>();
                n.path("items").forEach(i -> {
                    String number = i.path("n").asText("");
                    if (!number.isEmpty()) {
                        items.add(new Capture.PickItem(number, i.path("all").asBoolean(false), i.path("label").asText("")));
                    }
                });
                return items.isEmpty() ? null : new Pick(Urls.clean(n.path("url").asText("")), List.copyOf(items));
            } catch (IOException | RuntimeException e) {
                return null;
            }
        }
    }

    /** Picks that came over the BiDi channel, until {@link #takePicks()} takes them. */
    private final java.util.concurrent.ConcurrentLinkedQueue<Pick> picks = new java.util.concurrent.ConcurrentLinkedQueue<>();

    /** The picks sent since the last call: from the BiDi channel, else from the page's queue. */
    List<Pick> takePicks() {
        List<Pick> out = new ArrayList<>();
        for (Pick p; (p = picks.poll()) != null; ) {
            out.add(p);
        }
        try {
            Object r = js("return window.__accWatchTakePicks ? window.__accWatchTakePicks() : [];");
            if (r instanceof List<?> queued) {
                for (Object json : queued) {
                    Pick p = Pick.parse(String.valueOf(json));
                    if (p != null) {
                        out.add(p);
                    }
                }
            }
        } catch (WebDriverException e) {
            // loading, or an alert is open: anything queued was on a page that has gone
        }
        return out;
    }

    /** Takes the pick marks (data-acc-pick, data-acc-pick-all, data-acc-pick-name) off the page. */
    void clearPickMarks() {
        try {
            js("document.querySelectorAll('[data-acc-pick], [data-acc-pick-all], [data-acc-pick-name]').forEach(e => {"
                    + " e.removeAttribute('data-acc-pick'); e.removeAttribute('data-acc-pick-all');"
                    + " e.removeAttribute('data-acc-pick-name'); });");
        } catch (WebDriverException ignored) {
            // the page has gone: so have the marks
        }
    }

    /** Starts pick mode in the page, as the Pick button does (the console's p). */
    void startPicking() {
        try {
            js("if (!window.__accWatchPick) { " + script + " } window.__accWatchPick();");
        } catch (WebDriverException e) {
            System.out.println("  pick: the page isn't ready (" + Cli.brief(e) + "); try again when it has loaded");
        }
    }

    /** The last click the BiDi channel brought, until {@link #takeClick()} takes it. */
    private final java.util.concurrent.atomic.AtomicReference<Click> lastClick = new java.util.concurrent.atomic.AtomicReference<>();

    /**
     * The last element clicked since the previous call, or null: from the BiDi channel, else from the page's
     * sessionStorage (where it survives the page load the click started).
     */
    Click takeClick() {
        Click viaChannel = lastClick.getAndSet(null);
        Click stored = null;
        try {
            // with the browser's time now: how long ago it happened, whatever the two clocks say
            Object r = js("const c = window.__accWatchClick ? window.__accWatchClick() : null;"
                    + " return c ? [c, Date.now()] : null;");
            if (r instanceof List<?> pair && pair.size() == 2 && pair.get(1) instanceof Number now) {
                String json = String.valueOf(pair.get(0));
                long time = Click.time(json);
                stored = Click.parse(json, time > 0 ? now.longValue() - time : 0);
            }
        } catch (WebDriverException e) {
            // loading, or an alert is open: the click stays in sessionStorage for the next look
        }
        return viaChannel != null ? viaChannel : stored;   // the same click both ways: the channel's came first
    }

    /** The user name typed in a sign-in form, from the BiDi channel, until {@link #takeUser()} takes it. */
    private final java.util.concurrent.atomic.AtomicReference<String> typedUser = new java.util.concurrent.atomic.AtomicReference<>();

    /** The user name typed in the sign-in form when it was sent, since the last call; null for none. */
    String takeUser() {
        String viaChannel = typedUser.getAndSet(null);
        try {
            Object kept = js("return window.__accWatchUser ? window.__accWatchUser() : null;");
            return viaChannel != null ? viaChannel : kept == null ? null : String.valueOf(kept);
        } catch (WebDriverException e) {
            return viaChannel;   // loading: it stays in sessionStorage for the next look
        }
    }

    /** Waits up to {@code ms} between steps; a capture or pick request ends the wait at once. */
    void pause(long ms) throws InterruptedException {
        if (wake.tryAcquire(ms, java.util.concurrent.TimeUnit.MILLISECONDS)) {
            wake.drainPermits();
        }
    }

    /** Ends the current {@link #pause} at once. */
    void wake() {
        wake.release();
    }

    /** A new step: nothing shown as busy yet. */
    void startStep() {
        busyShown = false;
    }

    /** The Capture button blocked the page ("capture requested…") when {@code blocked}. */
    void blocked(boolean blocked) {
        busyShown |= blocked;
    }

    /** Ends a step: a page blocked while the step scanned it takes clicks and typing again. */
    void endStep() {
        if (busyShown) {
            idle();
        }
    }

    /** The browser was closed: the watch is over. */
    static final class BrowserClosed extends RuntimeException {
        BrowserClosed(Throwable cause) {
            super("The browser was closed", cause);
        }
    }

    /** The text of the browser dialog that is open, or null when there is none. */
    String openDialog() {
        try {
            return String.valueOf(driver.switchTo().alert().getText());
        } catch (NoAlertPresentException e) {
            return null;
        } catch (WebDriverException e) {
            return null;   // no window to ask, or the page is navigating: the step finds out
        }
    }

    /**
     * What a person would call "a new form": the visible fields (by tag, id, name and type, numbers ignored so rows of
     * a list don't count), the buttons and headings inside visible forms and dialogs, and message areas once they show
     * text (an alert, status or toast after a save: by role and class, not by what they say).
     */
    private static final String FIELDS = """
            const vis = e => { const r = e.getBoundingClientRect();
              return r.width > 0 && r.height > 0 && getComputedStyle(e).visibility !== 'hidden'; };
            const norm = s => (s || '').trim().replace(/\\s+/g, ' ').replace(/\\d+/g, '#').slice(0, 60);
            const out = new Set();
            for (const e of document.querySelectorAll('input:not([type=hidden]), select, textarea')) {
              if (vis(e)) out.add('f:' + e.tagName + '|' + norm(e.id) + '|' + norm(e.name) + '|' + (e.type || ''));
            }
            for (const c of document.querySelectorAll('form, dialog, [role=dialog], [role=alertdialog], [aria-modal=true]')) {
              if (!vis(c)) continue;
              for (const b of c.querySelectorAll('button, h1, h2, h3, h4, legend')) {
                if (vis(b)) out.add('t:' + b.tagName + '|' + norm(b.innerText));
              }
            }
            const msgs = '[role=status], [role=alert], [aria-live], .alert, .toast, .notification, .flash, .error, .success';
            for (const m of document.querySelectorAll(msgs)) {
              if (vis(m) && norm(m.innerText) && !m.parentElement.closest(msgs)) {
                out.add('m:' + m.tagName + '|' + (m.getAttribute('role') || '') + '|'
                  + [...m.classList].filter(c => !/\\d/.test(c)).sort().join('.'));
              }
            }
            return [...out];
            """;

    /** One visible password field and at most two other fields: a sign-in form, not a sign-up or settings page. */
    private static final String SIGN_IN = """
            const vis = e => { const r = e.getBoundingClientRect();
              return r.width > 0 && r.height > 0 && getComputedStyle(e).visibility !== 'hidden'; };
            const pw = [...document.querySelectorAll('input[type=password]')].filter(vis);
            if (pw.length !== 1) return false;
            const box = pw[0].form || document;
            const fields = [...box.querySelectorAll('input:not([type=hidden]):not([type=checkbox]):not([type=radio])'
              + ':not([type=submit]):not([type=button]), select, textarea')].filter(vis);
            return fields.length <= 3;
            """;

    boolean signInShown() {
        try {
            return Boolean.TRUE.equals(js(SIGN_IN));
        } catch (WebDriverException e) {
            return false;
        }
    }

    List<String> fields() {
        try {
            @SuppressWarnings("unchecked")
            List<String> f = (List<String>) js(FIELDS);
            return f == null ? List.of() : f;
        } catch (WebDriverException e) {
            return List.of();
        }
    }

    /** The url of the window in front; follows new tabs, and the remaining one when a tab is closed. */
    String currentUrl() {
        try {
            Set<String> now = driver.getWindowHandles();
            if (now.isEmpty()) {
                throw new BrowserClosed(null);
            }
            List<String> opened = new ArrayList<>(now);
            opened.removeAll(windows);
            windows.retainAll(now);
            windows.addAll(now);
            if (!opened.isEmpty()) {
                driver.switchTo().window(opened.get(opened.size() - 1));
            }
            try {
                return Urls.clean(driver.getCurrentUrl());
            } catch (NoSuchWindowException e) {
                driver.switchTo().window(new ArrayList<>(now).get(now.size() - 1));
                return Urls.clean(driver.getCurrentUrl());
            }
        } catch (BrowserClosed e) {
            throw e;
        } catch (NoSuchWindowException e) {
            throw new BrowserClosed(e);
        } catch (WebDriverException e) {
            if (browserGone(e)) {
                throw new BrowserClosed(e);
            }
            return "";   // a dialog opened, or a page is loading: look again next time
        }
    }

    /**
     * The browser or its driver is gone, as opposed to a page that is busy. Decided by the kind of error and the first
     * line of its message only: Chrome adds "(Session info: chrome=...)" to nearly every message, so a search of the
     * whole message for "session" took a dialog or a loading page for a closed browser.
     */
    static boolean browserGone(WebDriverException e) {
        if (e instanceof NoSuchSessionException) {
            return true;
        }
        for (Throwable c = e.getCause(); c != null; c = c.getCause()) {
            if (c instanceof java.net.ConnectException) {
                return true;
            }
        }
        String first = Cli.brief(e).toLowerCase(Locale.ROOT);
        return first.contains("not reachable") || first.contains("disconnected") || first.contains("connection refused")
                || first.contains("target window already closed") || first.contains("invalid session id");
    }

    /** Adds the Capture button where missing and collects its requests. */
    boolean takeCaptureRequests() {
        boolean asked = captures.getAndSet(0) > 0;
        try {
            Object n = js("if (!window.__accWatch) { return -1; } return window.__accWatchTake();");
            if (n instanceof Number num && num.intValue() < 0) {
                js(script);
                return asked;
            }
            return asked || n instanceof Number num && num.intValue() > 0;
        } catch (WebDriverException e) {
            return asked;   // loading, or an alert is open
        }
    }

    Object js(String code, Object... args) {
        return ((JavascriptExecutor) driver).executeScript(code, args);
    }

    /** Shows what the generator is doing next to the Capture button (busy, done, info or warn). */
    void idle() {
        try {
            js("if (window.__accWatchIdle) window.__accWatchIdle();");
        } catch (WebDriverException ignored) {
            // the page is loading or an alert is open: a new page starts unblocked
        }
    }

    /** Shows a message next to the Capture button; while one is "busy", the page takes no clicks or typing. */
    void status(String text, String kind) {
        busyShown |= "busy".equals(kind);
        try {
            js("if (!window.__accWatchStatus) { " + script + " } window.__accWatchStatus(arguments[0], arguments[1]);", text, kind);
        } catch (WebDriverException ignored) {
            // the page is loading or an alert is open: the console has the message
        }
    }

    /** The last message shown on the page next to the Capture button. */
    String lastStatus() {
        Object t = js("return window.__accWatchLast || null;");
        return t == null ? null : String.valueOf(t);
    }

    private static String resource(String name) throws IOException {
        try (InputStream in = Watcher.class.getClassLoader().getResourceAsStream(name)) {
            if (in == null) {
                throw new IllegalStateException(name + " missing from the accelerator jar");
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
