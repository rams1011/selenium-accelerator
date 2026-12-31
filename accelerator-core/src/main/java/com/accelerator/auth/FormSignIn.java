package com.accelerator.auth;

import com.accelerator.config.ConfigManager;
import com.accelerator.element.PageElement;
import com.accelerator.element.Waits;
import com.accelerator.repository.ObjectRepository;
import org.openqa.selenium.By;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.support.ui.ExpectedCondition;

import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Signs in through a form described in a page YAML file, so the locators live with the other pages:
 * <pre>
 *   auth.page=Login                       pages/login.yaml (its url is opened first, if it has one)
 *   auth.username=Username                element names on that page (these are the defaults)
 *   auth.password=Password
 *   auth.submit=Sign in button
 *   auth.next=                            optional: clicked after the user name (identity providers)
 *   auth.otp=                             optional: one-time code field, filled from users.&lt;alias&gt;.totp
 *   auth.otp.submit=                      optional: clicked after the code (default: auth.submit)
 *   auth.signed.in=                       element that is only shown when signed in, e.g. "Sign out button";
 *                                         or "url:/dashboard" for a url fragment. Strongly recommended.
 *   auth.signed.in.form.gone=true         signed in also means the auth.password field has gone
 *   auth.timeout=60                       seconds a sign-in may take (a server waking up can be slow)
 * </pre>
 * Two checks keep a failed sign-in from passing as a success: none of the auth.signed.in element's locators may
 * match while the sign-in form is shown (checked once per run), and the password field must be gone afterwards.
 */
public class FormSignIn implements SignInStrategy {

    /** auth.signed.in markers already checked against the sign-in form in this run (marker @ base url). */
    private static final Set<String> MARKERS_CHECKED = ConcurrentHashMap.newKeySet();

    @Override
    public void signIn(WebDriver driver, Credentials user) {
        String page = ConfigManager.get("auth.page", "Login");
        String url = ObjectRepository.page(page).url();
        if (url != null) {
            driver.get(url.startsWith("http") ? url : ConfigManager.baseUrl() + url);
            Waits.pageReady();
        }
        el("auth.username", page, ConfigManager.get("auth.username", "Username")).fill(user.username());
        checkMarkerNotOnSignInForm();
        String next = ConfigManager.get("auth.next", "");
        if (!next.isEmpty()) {
            el("auth.next", page, next).click();
        }
        el("auth.password", page, ConfigManager.get("auth.password", "Password")).fillSecret(user.password());
        String submit = ConfigManager.get("auth.submit", "Sign in button");
        el("auth.submit", page, submit).click();
        String otp = ConfigManager.get("auth.otp", "");
        if (!otp.isEmpty()) {
            String code = user.oneTimeCode().orElseThrow(() -> new IllegalStateException(
                    "auth.otp is set but user '" + user.alias() + "' has no TOTP secret users." + user.alias() + ".totp"));
            el("auth.otp", page, otp).fillSecret(code);
            el("auth.otp.submit", page, ConfigManager.get("auth.otp.submit", submit)).click();
        }
        if (!waitUntilSignedIn(driver)) {
            String why = formShown()
                    ? "the sign-in form is still shown after " + timeout() + " s (auth.timeout): the user name or"
                        + " password was rejected, or the application answered too slowly (e.g. a server starting up)"
                    : "auth.signed.in '" + ConfigManager.get("auth.signed.in", "") + "' not seen after " + timeout()
                        + " s (auth.timeout)";
            throw new AssertionError("Sign-in as '" + user.alias() + "' did not succeed: " + why);
        }
    }

    /** Only with auth.signed.in: without it, signed in and signed out look the same. */
    @Override
    public boolean canCheckSignedIn() {
        return !ConfigManager.get("auth.signed.in", "").isEmpty();
    }

    @Override
    public boolean isSignedIn(WebDriver driver) {
        String marker = ConfigManager.get("auth.signed.in", "");
        if (marker.isEmpty()) {
            return false;   // can't tell (canCheckSignedIn): Auth then doesn't copy sessions between browsers
        }
        boolean markerSeen = marker.startsWith("url:")
                ? driver.getCurrentUrl().contains(marker.substring(4))
                : el("auth.signed.in", ConfigManager.get("auth.page", "Login"), marker).becomesVisible(3);
        return markerSeen && !formShown();
    }

    private boolean waitUntilSignedIn(WebDriver driver) {
        String marker = ConfigManager.get("auth.signed.in", "");
        if (marker.isEmpty()) {
            Waits.pageReady();   // no marker: signed in once the page has settled and the form has gone
        }
        PageElement element = marker.isEmpty() || marker.startsWith("url:")
                ? null : el("auth.signed.in", ConfigManager.get("auth.page", "Login"), marker);
        ExpectedCondition<Boolean> signedIn = d -> {
            boolean markerSeen = marker.isEmpty()
                    || (element == null ? d.getCurrentUrl().contains(marker.substring(4)) : element.isVisible());
            return markerSeen && !formShown();
        };
        try {
            return Boolean.TRUE.equals(Waits.until(signedIn, timeout()));
        } catch (RuntimeException e) {
            return false;
        }
    }

    /**
     * Fails when one of the auth.signed.in element's locators matches the sign-in form: it would then report a
     * failed sign-in as a success (e.g. a fallback {@code css=button.btn} matching the Sign in button).
     */
    private static void checkMarkerNotOnSignInForm() {
        String marker = ConfigManager.get("auth.signed.in", "");
        if (marker.isEmpty() || marker.startsWith("url:") || !MARKERS_CHECKED.add(marker + "@" + ConfigManager.baseUrl())) {
            return;
        }
        Optional<String> match = Optional.ofNullable(el("auth.signed.in", ConfigManager.get("auth.page", "Login"), marker).shownBy());
        if (match.isPresent()) {
            MARKERS_CHECKED.remove(marker + "@" + ConfigManager.baseUrl());
            throw new IllegalStateException("auth.signed.in '" + marker + "' is visible on the sign-in page (locator "
                    + match.get() + "), so it can't tell signed in from signed out. Name an element that is only shown"
                    + " when signed in, or remove that locator from the page file.");
        }
    }

    /** The sign-in form is still on the page: its password field is visible now (no waiting). */
    private static boolean formShown() {
        if (!ConfigManager.getBoolean("auth.signed.in.form.gone", true)) {
            return false;
        }
        try {
            return el("auth.password", ConfigManager.get("auth.page", "Login"), ConfigManager.get("auth.password", "Password")).shownBy() != null;
        } catch (RuntimeException e) {
            return false;   // no such element in the page file (e.g. a custom form): can't tell, so don't block
        }
    }

    /**
     * How long a sign-in may take: auth.timeout, at least timeout.explicit. Longer than other waits by default, as
     * the first request of a run can wake a server that was scaled down (a minute on some cloud platforms).
     */
    private static int timeout() {
        return Math.max(ConfigManager.getInt("auth.timeout", 60), ConfigManager.explicitTimeout());
    }

    /** For tests of the framework itself. */
    static void reset() {
        MARKERS_CHECKED.clear();
    }

    /**
     * The element the {@code setting} names ("Other Page > Name" works too, e.g. a header element from common.yaml or
     * another page). If the page files don't define it, the error says which setting to change.
     */
    private static PageElement el(String setting, String page, String name) {
        try {
            return ObjectRepository.element(page, name, Map.of());
        } catch (IllegalArgumentException e) {
            boolean set = ConfigManager.get(setting, "").equals(name);
            throw new IllegalArgumentException(setting + "='" + name + "'" + (set ? "" : " (the default: not set)")
                    + ": " + e.getMessage() + ". Set " + setting + " in config/default.properties to the element's name"
                    + " on the '" + page + "' page (auth.page), e.g. " + setting + "=" + example(setting, e.getMessage()), e);
        }
    }

    /** A known element that fits the setting, from the "Known elements: [...]" list, else a placeholder. */
    static String example(String setting, String message) {
        int at = message.lastIndexOf("Known elements: [");
        if (at < 0) {
            return "<element name>";
        }
        String[] known = message.substring(at + "Known elements: [".length(), message.lastIndexOf(']')).split(", ");
        String want = switch (setting) {
            case "auth.submit", "auth.next", "auth.otp.submit" -> "(?i).*\\b(sign ?in|log ?in|login|submit|next|continue|verify)\\b.*button";
            // a field: not a button, link, heading or message ("LOGIN button" is no user name)
            case "auth.username" -> "(?i)(?!.*\\b(button|link|heading|message|container)$).*(user|e-?mail|login|account).*";
            case "auth.password" -> "(?i)(?!.*\\b(button|link|heading|message|container)$).*pass.*";
            case "auth.otp" -> "(?i)(?!.*\\b(button|link|heading|message|container)$).*(code|otp|token).*";
            default -> "(?i).*\\b(link|button|menu)$";
        };
        for (String k : known) {
            if (k.matches(want)) {
                return k;
            }
        }
        return "<one of the known elements>";
    }
}
