package com.accelerator.auth;

import com.accelerator.bdd.repository.ObjectRepository;
import com.accelerator.config.ConfigManager;
import com.accelerator.core.SmartElement;
import com.accelerator.core.Waits;
import org.openqa.selenium.WebDriver;

import java.util.Map;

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
 * </pre>
 */
public class FormSignIn implements SignInStrategy {

    @Override
    public void signIn(WebDriver driver, Credentials user) {
        String page = ConfigManager.get("auth.page", "Login");
        String url = ObjectRepository.page(page).url();
        if (url != null) {
            driver.get(url.startsWith("http") ? url : ConfigManager.baseUrl() + url);
            Waits.pageReady();
        }
        el(page, ConfigManager.get("auth.username", "Username")).type(user.username());
        String next = ConfigManager.get("auth.next", "");
        if (!next.isEmpty()) {
            el(page, next).click();
        }
        el(page, ConfigManager.get("auth.password", "Password")).typeSecret(user.password());
        String submit = ConfigManager.get("auth.submit", "Sign in button");
        el(page, submit).click();
        String otp = ConfigManager.get("auth.otp", "");
        if (!otp.isEmpty()) {
            String code = user.oneTimeCode().orElseThrow(() -> new IllegalStateException(
                    "auth.otp is set but user '" + user.alias() + "' has no TOTP secret users." + user.alias() + ".totp"));
            el(page, otp).typeSecret(code);
            el(page, ConfigManager.get("auth.otp.submit", submit)).click();
        }
        if (!waitUntilSignedIn(driver)) {
            throw new AssertionError("Sign-in as '" + user.alias() + "' did not succeed: "
                    + ConfigManager.get("auth.signed.in") + " not seen");
        }
    }

    @Override
    public boolean isSignedIn(WebDriver driver) {
        String marker = ConfigManager.get("auth.signed.in", "");
        if (marker.isEmpty()) {
            return false;   // can't tell: a restored session is then always replaced by a fresh sign-in
        }
        if (marker.startsWith("url:")) {
            return driver.getCurrentUrl().contains(marker.substring(4));
        }
        return el(ConfigManager.get("auth.page", "Login"), marker).isDisplayed(3);
    }

    private boolean waitUntilSignedIn(WebDriver driver) {
        String marker = ConfigManager.get("auth.signed.in", "");
        if (marker.isEmpty()) {
            Waits.pageReady();
            return true;
        }
        try {
            if (marker.startsWith("url:")) {
                Waits.urlContains(marker.substring(4));
                return true;
            }
            return el(ConfigManager.get("auth.page", "Login"), marker).isDisplayed(ConfigManager.explicitTimeout());
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** "Other Page > Name" works too, e.g. a header element from common.yaml or another page. */
    private static SmartElement el(String page, String name) {
        return ObjectRepository.element(page, name, Map.of());
    }
}
