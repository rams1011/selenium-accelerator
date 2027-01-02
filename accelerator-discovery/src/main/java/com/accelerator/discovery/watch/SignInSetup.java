package com.accelerator.discovery.watch;

import com.accelerator.config.ConfigManager;
import com.accelerator.discovery.crawl.CrawlReport;
import com.accelerator.discovery.options.Options;
import com.accelerator.discovery.pagefile.Capture;
import com.accelerator.discovery.pagefile.CommonElements;
import com.accelerator.discovery.pagefile.PageFiles;
import com.accelerator.discovery.pagefile.WritePolicy;
import com.accelerator.discovery.scan.DataValues;
import com.accelerator.discovery.scan.ScanRequest;
import com.accelerator.discovery.scan.ScannedElement;
import com.accelerator.discovery.scan.Scanner;
import com.accelerator.element.Waits;
import com.accelerator.locator.LocatorParser;
import com.accelerator.model.ElementModel;
import com.accelerator.model.PageFileReader;
import com.accelerator.model.PageModel;
import com.accelerator.support.Text;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.WebDriverException;
import org.openqa.selenium.WebElement;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Writes the project's {@code auth.*} settings from the sign-in the watch saw, so {@code Auth.signInAs} works without
 * writing them by hand:
 * <ol>
 *   <li>while the form is shown: which elements of login.yaml are the user name, the password and the button;</li>
 *   <li>when it is sent: the user name typed (watch.js sends that field only; the password is never read);</li>
 *   <li>once the form has gone: an element that is only shown when signed in, for {@code auth.signed.in}: the
 *       sign-out button, else the user's menu, else a menu link. None of its locators may match the sign-in form,
 *       as {@link com.accelerator.auth.FormSignIn} demands.</li>
 * </ol>
 * The signed-in user's name, where the page shows it, is data: it is kept out of element names and locators.
 */
final class SignInSetup {

    /** What the sign-in form looked like, to check locators against: visible elements only, and nothing typed. */
    private static final String FORM_COPY = """
            const root = document.documentElement, copy = root.cloneNode(true);
            const all = [...root.querySelectorAll('*')], same = [...copy.querySelectorAll('*')];
            const shown = e => { const r = e.getBoundingClientRect();
              return r.width > 0 && r.height > 0 && getComputedStyle(e).visibility !== 'hidden'; };
            all.forEach((e, i) => {
              const c = same[i];
              if (e.matches('script, style, link, iframe, input[type=hidden], acc-watch, acc-side, acc-picker, acc-pointer')
                  || !shown(e) && !all.some(d => d !== e && e.contains(d) && shown(d))) { c.remove(); return; }
              if (e.matches('input:not([type=submit]):not([type=button]), textarea')) { c.removeAttribute('value'); c.textContent = ''; }
            });
            return copy.outerHTML;
            """;

    private static final String OPEN_COPY = """
            const f = document.createElement('iframe');
            f.style.display = 'none';
            document.documentElement.appendChild(f);
            const parsed = new DOMParser().parseFromString(arguments[0], 'text/html');
            const d = f.contentDocument;
            d.replaceChild(d.adoptNode(parsed.documentElement), d.documentElement);
            return f;
            """;

    /** A one-time code is asked for: the sign-in isn't over yet. */
    private static final String CODE_ASKED = """
            return [...document.querySelectorAll('input')].some(e => { const r = e.getBoundingClientRect();
              return r.width > 0 && r.height > 0 && (e.autocomplete === 'one-time-code'
                || /(^|[^a-z])(otp|totp|mfa|2fa|passcode)|(verification|one.?time|auth\\w*).?code/i.test(e.id + ' ' + e.name)); });
            """;

    /**
     * What tells that somebody is signed in, best first: sign-out controls, the user's menu in the header, the first
     * menu link. Returns the names the user's menu shows, however they are capitalised. With arguments[0] they are
     * marked with data-acc-pick (their number) instead, and it returns those that have no label but who is signed in:
     * [number, text, text ...].
     */
    private static final String SIGNED_IN = """
            const vis = e => { const r = e.getBoundingClientRect();
              return r.width > 0 && r.height > 0 && getComputedStyle(e).visibility !== 'hidden'; };
            const norm = s => (s || '').replace(/\\s+/g, ' ').trim();
            const said = e => [e.innerText, e.value, ...['aria-label', 'title', 'alt'].map(a => e.getAttribute(a))]
              .filter(s => typeof s === 'string').flatMap(s => s.split('\\n')).map(norm).filter(Boolean);
            const CONTROL = 'a, button, summary, input[type=submit], input[type=button], [role=button], [role=link], [role=menuitem]';
            const TOP = 'header, nav, aside, [role=banner], [role=navigation], [class*=header i], [class*=topbar i],'
              + ' [class*=navbar i], [class*=sidebar i]';
            const LABEL = /\\b(user|account|profile|avatar|settings?|menu|my|sign|log|out|in|help|home|preferences|notifications?|open|toggle|change|edit|view|admin|administrator|manager)\\b/i;
            const out = [], names = [], menus = [];
            const add = e => { if (e && !out.includes(e)) out.push(e); };
            const controls = [...document.querySelectorAll(CONTROL)].filter(vis);
            controls.filter(e => said(e).some(s => s.length <= 30 && /\\b(sign|log)[\\s-]?(out|off)\\b/i.test(s))
              || /\\b(log|sign)[-_]?(out|off)\\b/i.test(e.getAttribute('href') || '')).forEach(add);
            const words = e => [e.id, e.getAttribute('class'), e.getAttribute('aria-label'), e.getAttribute('title'), e.getAttribute('alt'),
              e.getAttribute('data-testid')].join(' ').replace(/([a-z])([A-Z])/g, '$1 $2').toLowerCase().split(/[^a-z]+/);
            const ofUser = w => /^(user|account|profile|avatar|persona)/.test(w) && !/^(users|accounts|profiles)$/.test(w) || w === 'me';
            for (const top of document.querySelectorAll(TOP)) {
              for (const e of top.querySelectorAll('*')) {
                if (!vis(e) || !words(e).some(ofUser) || e.querySelectorAll('*').length > 40) continue;
                const menu = e.closest(CONTROL) || [...e.querySelectorAll(CONTROL)].find(vis) || e;
                add(menu);
                if (menu === e || menu.contains(e) || words(menu).some(ofUser)) menus.push(menu);
                // "dana reed": only where the class says that it is a name, as a menu's entries can be in small letters too
                const name = words(e).some(w => /^(user|full|display)?name$/.test(w))
                  ? /^\\p{L}[\\p{L}\\p{M}'’.-]*( \\p{L}[\\p{L}\\p{M}'’.-]*){1,3}$/u : /^\\p{Lu}[\\p{L}'’.-]*( \\p{Lu}[\\p{L}'’.-]*){1,3}$/u;
                for (const s of said(e)) {
                  const n = s.replace(/^(welcome|hello|hi)\\b[\\s,]*/i, '').replace(/[!.,]+$/, '');
                  if (name.test(n) && !names.includes(n) && !LABEL.test(n)) names.push(n);
                }
              }
            }
            add(controls.find(e => e.matches('a[href]') && e.closest('nav, aside, [role=navigation]') && norm(e.innerText)));
            if (!arguments[0]) return names;
            document.querySelectorAll('[data-acc-pick]').forEach(e => e.removeAttribute('data-acc-pick'));
            out.slice(0, 6).forEach((e, i) => e.setAttribute('data-acc-pick', String(i + 1)));
            const person = e => said(e).some(s => names.some(n => s.includes(n))) || !said(e).some(s => LABEL.test(s));
            return out.slice(0, 6).flatMap((e, i) => menus.includes(e) && person(e) ? [[String(i + 1), ...said(e)]] : []);
            """;

    private final WebDriver driver;
    private final Options o;
    private final WatchPage browser;
    private final CrawlReport report;
    /** The settings file; null: nothing is written (turned off, --print, or it has auth.* settings already). */
    private final Path file;
    /** What the console says of the sign-in form when nothing is written for the person. */
    private final String whyNot;

    /** auth.username, auth.password, auth.submit -> the element's name in login.yaml, as far as known. */
    private final Map<String, String> fields = new LinkedHashMap<>();
    private String formCopy;
    /** login.yaml as it was when the fields were last looked up in it. */
    private String lookedIn;
    private boolean moreFields;
    private boolean codeAsked;
    private String user;
    /** The form has gone, and the user name typed in it is known. */
    private boolean signedIn;
    private boolean done;
    /** Pages looked at for the signed-in element. */
    private final Set<String> tried = new HashSet<>();

    SignInSetup(WebDriver driver, Options o, WatchPage browser, CrawlReport report) {
        this.driver = driver;
        this.o = o;
        this.browser = browser;
        this.report = report;
        Path to = SignInSettings.file();
        boolean there = to != null && SignInSettings.present(to);
        boolean project = to != null && to.toAbsolutePath().getParent() != null && Files.isDirectory(to.toAbsolutePath().getParent());
        this.file = o.print || there || !project ? null : to;
        this.whyNot = there ? "tests sign in with the auth.* settings in " + to
                : "tests sign in with Auth.signInAs(\"<user>\"): set auth.page=Login and auth.username,"
                + " auth.password, auth.submit to the names in login.yaml";
    }

    /** What to tell the person when the sign-in form is first seen. */
    String hint() {
        return file == null ? whyNot : "sign in, and the auth.* settings are written to " + file + " for you";
    }

    /** The form is shown: remembers what it looks like and which elements of {@code login} its fields are. */
    void formShown(Path login) {
        String typed = browser.takeUser();
        if (file == null || done) {
            return;
        }
        if (typed != null) {
            user = typed;
        }
        signedIn = false;
        try {
            if (formCopy == null) {
                formCopy = String.valueOf(browser.js(FORM_COPY));
            }
            String text = Files.exists(login) ? Files.readString(login, StandardCharsets.UTF_8) : null;
            if (text == null || text.equals(lookedIn)) {
                return;
            }
            if (browser.js("return window.__accWatchSignIn ? window.__accWatchSignIn() : null;") instanceof Map<?, ?> form) {
                PageModel page = PageFileReader.read("Login", text, login.toString());
                name("auth.username", form.get("user"), page);
                name("auth.password", form.get("password"), page);
                name("auth.submit", form.get("submit"), page);
                moreFields = Boolean.TRUE.equals(form.get("more"));
                lookedIn = text;
            }
        } catch (IOException | RuntimeException e) {
            // loading, or the file is being edited: the next step looks again
        }
    }

    private void name(String setting, Object field, PageModel page) {
        if (!(field instanceof WebElement wanted)) {
            return;
        }
        for (Map.Entry<String, ElementModel> e : page.elements().entrySet()) {
            if (e.getValue().frame() == null && e.getValue().locators().stream().anyMatch(l -> finds(l, wanted))) {
                fields.put(setting, e.getKey());
                return;
            }
        }
    }

    private boolean finds(String locator, WebElement wanted) {
        try {
            List<WebElement> found = locator.contains("${") ? List.of() : driver.findElements(LocatorParser.parse(locator));
            return found.size() == 1 && found.get(0).equals(wanted);
        } catch (RuntimeException e) {
            return false;
        }
    }

    /**
     * No sign-in form is shown (any more). Before a page is scanned ({@code scanNext}): learns the user's name, so the
     * scan keeps it out. False when the form is back, or the page is still changing: nothing should be scanned yet.
     */
    boolean beforePage(boolean scanNext) {
        String typed = browser.takeUser();
        if (file == null || done) {
            return true;
        }
        if (typed != null) {
            user = typed;
        }
        if (user == null || formCopy == null) {
            return true;
        }
        if (!signedIn) {
            Waits.pageReady();
            Scanner.waitUntilStable(driver);
            if (browser.signInShown()) {
                return false;   // the password was refused: the form is back
            }
            signedIn = true;
            tried.clear();
            if (user.matches(".*[\\d@._\\\\].*")) {
                DataValues.learn(user);   // an account name; not a plain word such as "Admin", which a menu may show too
            }
        }
        if (!scanNext) {
            return true;
        }
        try {
            if (Boolean.TRUE.equals(browser.js(CODE_ASKED))) {
                codeAsked = true;
                return true;
            }
            for (Object name : browser.js(SIGNED_IN, false) instanceof List<?> names ? names : List.of()) {
                if (DataValues.remember(String.valueOf(name))) {
                    System.out.println("  '" + name + "' looks like the signed-in user's name: kept out of names and locators ("
                            + DataValues.file() + ")");
                }
            }
        } catch (WebDriverException | IOException e) {
            // the page moved on, or the file can't be written: names are only a help
        }
        return true;
    }

    /** Beside the page now shown, whose file is written: finds the signed-in element (once per page) and writes the settings. */
    void afterPage(String pageName, Path pageFile, boolean writtenNow) {
        if (!signedIn || done || !tried.add(pageName)) {
            return;
        }
        try {
            if (browser.signInShown() || Boolean.TRUE.equals(browser.js(CODE_ASKED))) {
                tried.remove(pageName);
                return;
            }
            browser.status("Page generator: looking for what shows that you are signed in…", "busy");   // takes no input
            String marker = marker(pageName, pageFile, writtenNow);
            if (marker != null) {
                write(pageName + " > " + marker);
                browser.status("Page generator: sign-in settings written, see the console", "done");
            }
        } catch (WebDriverException e) {
            tried.remove(pageName);   // the page moved on: looked at again when it is back
        } catch (IOException | RuntimeException e) {
            System.out.println("  sign-in settings: no signed-in element from " + pageName + " (" + Text.brief(e) + ")");
        }
    }

    /** The name, in the page's file or common.yaml, of an element only shown when signed in; null when there is none. */
    private String marker(String pageName, Path pageFile, boolean writtenNow) throws IOException {
        List<ScannedElement> found;
        Map<String, List<String>> people = new HashMap<>();
        try {
            for (Object menu : browser.js(SIGNED_IN, true) instanceof List<?> menus ? menus : List.of()) {
                List<String> texts = ((List<?>) menu).stream().map(String::valueOf).toList();
                people.put(texts.get(0), texts.subList(1, texts.size()));
            }
            found = new ArrayList<>(Scanner.scan(driver, ScanRequest.of(o).picked("[data-acc-pick]")).elements());
        } finally {
            browser.clearPickMarks();
        }
        found.removeIf(e -> !e.params.isEmpty() || e.slot || e.frame != null || "weak".equals(e.quality));
        found.sort(java.util.Comparator.comparingInt(e -> Integer.parseInt(e.pick)));
        for (ScannedElement e : found) {
            for (Path in : List.of(pageFile, pageFile.resolveSibling(CommonElements.FILE))) {
                Map.Entry<String, List<String>> there = inFile(in, e);
                if (there == null) {
                    continue;
                }
                List<String> good = notOnForm(there.getValue());
                if (good.size() == there.getValue().size()) {
                    return there.getKey();
                }
                if (!good.isEmpty() && writtenNow && in.equals(pageFile)) {
                    // the file is this watch's own: a fallback such as css=button.btn would find the Sign in button too
                    PageFiles.write(in, PageFiles.replaceBlock(Files.readString(in, StandardCharsets.UTF_8), there.getKey(),
                            there.getKey(), good));
                    return there.getKey();
                }
                e = null;   // in a file the person may have edited, with a locator the form has too: another one, then
                break;
            }
            if (e == null || "none".equals(o.watchFirstScan)) {
                continue;
            }
            List<String> who = people.get(e.pick);   // not null: all there is to name it after is the person
            List<String> good = new ArrayList<>(notOnForm(e.locators));
            if (who != null) {
                good.removeIf(l -> who.stream().anyMatch(s -> s.length() >= 3 && l.contains(s)));
            }
            if (good.isEmpty()) {
                continue;
            }
            String name = who == null ? e.name
                    : "User menu" + (List.of("button", "link").contains(e.kind) ? " " + e.kind : "");
            // outside --scope, or left out by the scan: added as if it had been picked
            ScannedElement own = new ScannedElement(name, e.kind, good, e.quality);
            Capture.Found added = Capture.addFound(driver, driver.getCurrentUrl(), pageName, pageFile,
                    new ArrayList<>(List.of(own)), Map.of(), WritePolicy.of(o));
            if (added.added() == 1) {
                System.out.println("  added '" + own.name + "' to " + pageFile.getFileName() + ": it tells that a user is signed in");
                return own.name;
            }
        }
        return null;
    }

    /** The file's element that is the scanned one: they share the best locator of either. */
    private static Map.Entry<String, List<String>> inFile(Path file, ScannedElement e) throws IOException {
        if (!Files.exists(file) || PageFiles.placeholder(file)) {
            return null;
        }
        for (Map.Entry<String, List<String>> there : PageFiles.read(Files.readString(file, StandardCharsets.UTF_8)).elements().entrySet()) {
            List<String> locators = there.getValue();
            if (!locators.isEmpty() && (locators.get(0).equals(e.locators.get(0)) || e.locators.contains(locators.get(0))
                    || locators.contains(e.locators.get(0)))) {
                return Map.entry(there.getKey(), locators);
            }
        }
        return null;
    }

    /** The locators that find nothing on the sign-in form as it was. */
    private List<String> notOnForm(List<String> locators) {
        WebElement frame = (WebElement) browser.js(OPEN_COPY, formCopy);
        try {
            driver.switchTo().frame(frame);
            List<String> out = new ArrayList<>();
            for (String l : locators) {
                if (driver.findElements(LocatorParser.parse(l)).isEmpty()) {
                    out.add(l);
                }
            }
            return out;
        } finally {
            driver.switchTo().defaultContent();
            browser.js("arguments[0].remove();", frame);
        }
    }

    /** The watch is over: writes what is known, or says what is missing. */
    void finish() {
        if (done || file == null || formCopy == null) {
            return;
        }
        if (!signedIn) {
            System.out.println("Sign-in settings not written: " + (user == null ? "no user name was typed in the sign-in form"
                    : "the watch ended before you were signed in"));
            return;
        }
        write(null);
    }

    private void write(String marker) {
        done = true;
        for (String s : List.of("auth.username", "auth.password", "auth.submit")) {
            if (!fields.containsKey(s)) {
                System.out.println("  sign-in settings not written: login.yaml has no element for " + s
                        + ". Pick it on the sign-in form, or set the auth.* settings by hand");
                return;
            }
        }
        String alias = ConfigManager.get("auth.default.user", "user");
        Map<String, String> settings = new LinkedHashMap<>();
        settings.put("users." + alias + ".username", user);
        settings.put("auth.page", "Login");
        settings.putAll(fields);
        settings.put("auth.signed.in", marker);
        if (codeAsked) {
            settings.put("auth.otp", null);
        }
        String title = "Sign-in, written by the page generator on " + LocalDate.now() + " from what --watch saw";
        boolean written = false;
        try {
            if (!SignInSettings.write(file, title, settings)) {
                System.out.println("  sign-in settings not written: " + file + " has auth.* settings already");
                return;
            }
            written = true;
        } catch (IOException e) {
            System.out.println("  " + file + " could not be written (" + e.getMessage() + ")");
        }
        String password = ConfigManager.envName("users." + alias + ".password");
        System.out.println(written ? "  sign-in settings -> " + file : "  sign-in settings to add to it yourself:");
        SignInSettings.text(title, settings).lines().skip(1).forEach(l -> System.out.println("    " + l));
        System.out.println("  set the environment variable " + password + " to the password: tests that extend SignedInTest,"
                + " or call Auth.signInAs(\"" + alias + "\"), then sign in");
        List<String> todo = new ArrayList<>();
        if (marker == null) {
            todo.add("set auth.signed.in to an element that is only shown when signed in (Page > Element); none was found");
        }
        if (codeAsked) {
            todo.add("the sign-in asks for a one-time code: add its field to login.yaml, name it in auth.otp and set the secret users."
                    + alias + ".totp");
        }
        if (moreFields) {
            todo.add("the form has another field, which these settings don't fill: use a SignInStrategy of your own (auth.strategy)"
                    + " if it must be filled");
        }
        todo.forEach(t -> System.out.println("  to do: " + t));
        report.signIn((written ? "Settings written to `" : "Settings, not written yet, for `") + file.toString().replace('\\', '/') + "`"
                + (marker == null ? "" : "; signed in is told by `" + marker + "`") + ". The password goes in `" + password + "`.");
        todo.forEach(t -> report.signIn("To do: " + t + "."));
    }
}
