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
        this.script = resource("generator/watch.js");
        windows.addAll(driver.getWindowHandles());
        // with BiDi the Capture button is in every page before it shows, and a click reaches the generator at once
        com.accelerator.driver.Bidi.preload(driver, script, m -> {
            if ("capture".equals(m)) {
                captures.incrementAndGet();
                wake.release();
            }
        });
    }

    /** Waits up to {@code ms} between steps; a capture request ends the wait at once. */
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
