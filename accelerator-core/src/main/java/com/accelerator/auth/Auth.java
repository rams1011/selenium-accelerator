package com.accelerator.auth;

import com.accelerator.config.ConfigManager;
import com.accelerator.driver.DriverManager;
import com.accelerator.element.Waits;
import io.qameta.allure.Allure;
import org.openqa.selenium.Cookie;
import org.openqa.selenium.JavascriptExecutor;
import org.openqa.selenium.WebDriver;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Signs the current browser in as a test user, signing in through the UI only once per user per run:
 * <pre>
 *   Auth.signInAs("admin");                     // in a test or page object
 *   Given I sign in as user "admin"             # in a feature
 * </pre>
 * The first time, {@link SignInStrategy} signs in ({@link FormSignIn} unless {@code auth.strategy} names another
 * class) and the session (cookies, localStorage, sessionStorage) is kept in memory. Later calls, from any test
 * thread, copy that session into the new browser instead of signing in again, which saves time and avoids
 * lock-outs and MFA prompts. If the copied session doesn't work (expired, bound to the browser), it is removed and
 * the browser signs in again. A session is only copied when it can be checked ({@code auth.signed.in} for the form):
 * without that, every browser signs in. Turn reuse off with {@code auth.session.reuse=false}.
 */
public final class Auth {

    private static final Logger LOG = LoggerFactory.getLogger(Auth.class);
    private static final Map<String, Session> SESSIONS = new ConcurrentHashMap<>();
    private static final Map<String, Object> LOCKS = new ConcurrentHashMap<>();
    private static volatile SignInStrategy strategy;
    private static final AtomicBoolean NO_CHECK_TOLD = new AtomicBoolean();

    private Auth() {
    }

    private record Session(Set<Cookie> cookies, Map<String, String> local, Map<String, String> session) {
    }

    public static void signInAs(String alias) {
        Allure.step("Sign in as " + alias, () -> doSignIn(alias));
    }

    /**
     * Forgets stored sessions, e.g. after a test changed a user's password or roles. auth.strategy is read again at
     * the next sign-in.
     */
    public static void forgetSessions() {
        SESSIONS.clear();
        FormSignIn.reset();
        strategy = null;
    }

    private static void doSignIn(String alias) {
        WebDriver driver = DriverManager.getDriver();
        Credentials user = Credentials.of(alias);
        if (!ConfigManager.getBoolean("auth.session.reuse", true)) {
            strategy().signIn(driver, user);
            return;
        }
        if (!strategy().canCheckSignedIn()) {
            // A copied session that can't be checked would be signed in anyway, and the sign-in form it then
            // opens may not be there (the app sends a signed-in user on): sign in through the form instead.
            if (NO_CHECK_TOLD.compareAndSet(false, true)) {
                LOG.warn("auth.signed.in is not set, so a stored session can't be checked: every browser signs in"
                        + " through the form. Set it to an element shown only when signed in (Page > Element, e.g. a"
                        + " menu link) to sign in once per user.");
            }
            strategy().signIn(driver, user);
            return;
        }
        String key = alias + "@" + ConfigManager.baseUrl();
        // One thread signs in per user; the others wait for it and reuse its session.
        synchronized (LOCKS.computeIfAbsent(key, k -> new Object())) {
            Session saved = SESSIONS.get(key);
            if (saved != null) {
                if (restore(driver, saved)) {
                    LOG.info("Reused the session of '{}'", alias);
                    return;
                }
                clear(driver);   // the rejected session must not linger and half sign the browser in
            }
            strategy().signIn(driver, user);
            SESSIONS.put(key, capture(driver));
        }
    }

    private static boolean restore(WebDriver driver, Session s) {
        driver.get(ConfigManager.baseUrl());   // cookies and storage can only be set on the application's own origin
        Waits.pageReady();
        driver.manage().deleteAllCookies();
        for (Cookie c : s.cookies()) {
            try {
                driver.manage().addCookie(c);
            } catch (RuntimeException e) {
                LOG.debug("Cookie {} not restored: {}", c.getName(), e.getMessage());
            }
        }
        ((JavascriptExecutor) driver).executeScript(
                "for (const [k, v] of Object.entries(arguments[0])) localStorage.setItem(k, v);"
                        + "for (const [k, v] of Object.entries(arguments[1])) sessionStorage.setItem(k, v);",
                s.local(), s.session());
        driver.navigate().refresh();
        Waits.pageReady();
        boolean ok = strategy().isSignedIn(driver);
        if (!ok) {
            LOG.info("Stored session not accepted; signing in again");
        }
        return ok;
    }

    /** Removes the cookies and storage a rejected session put in, keeping the accelerator's own __acc* entries. */
    private static void clear(WebDriver driver) {
        driver.manage().deleteAllCookies();
        ((JavascriptExecutor) driver).executeScript(
                "for (const s of [localStorage, sessionStorage]) for (const k of Object.keys(s))"
                        + " if (!k.startsWith('__acc')) s.removeItem(k);");
    }

    @SuppressWarnings("unchecked")
    private static Session capture(WebDriver driver) {
        JavascriptExecutor js = (JavascriptExecutor) driver;
        // The accelerator's own __acc_* entries (errors, requests of this test) are not part of the session.
        Map<String, String> local = (Map<String, String>) js.executeScript(
                "const o = {}; for (let i = 0; i < localStorage.length; i++) { const k = localStorage.key(i);"
                        + " if (!k.startsWith('__acc')) o[k] = localStorage.getItem(k); } return o;");
        Map<String, String> session = (Map<String, String>) js.executeScript(
                "const o = {}; for (let i = 0; i < sessionStorage.length; i++) { const k = sessionStorage.key(i);"
                        + " if (!k.startsWith('__acc')) o[k] = sessionStorage.getItem(k); } return o;");
        return new Session(Set.copyOf(driver.manage().getCookies()),
                local == null ? Map.of() : Map.copyOf(local), session == null ? Map.of() : Map.copyOf(session));
    }

    static SignInStrategy strategy() {
        SignInStrategy s = strategy;
        if (s == null) {
            String name = ConfigManager.get("auth.strategy", "");
            if (name.isEmpty()) {
                s = new FormSignIn();
            } else {
                try {
                    s = (SignInStrategy) com.accelerator.config.Resources.loadClass(name).getDeclaredConstructor().newInstance();
                } catch (ReflectiveOperationException | ClassCastException e) {
                    throw new IllegalStateException("auth.strategy " + name + " must be a SignInStrategy with a public"
                            + " no-argument constructor: " + e, e);
                }
            }
            strategy = s;
        }
        return s;
    }

    /** For tests of the framework itself. */
    static void reset() {
        SESSIONS.clear();
        FormSignIn.reset();
        strategy = null;
    }
}
