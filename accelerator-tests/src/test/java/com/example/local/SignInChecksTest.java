package com.example.local;

import com.accelerator.auth.Auth;
import com.accelerator.auth.FormSignIn;
import com.accelerator.base.BaseTest;
import com.accelerator.base.SignedInTest;
import com.accelerator.config.ConfigManager;
import com.accelerator.core.SmartElement;
import com.accelerator.core.Waits;
import io.qameta.allure.Description;
import io.qameta.allure.Feature;
import org.openqa.selenium.By;
import org.testng.Assert;
import org.testng.SkipException;
import org.testng.annotations.AfterMethod;
import org.testng.annotations.Test;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * A failed sign-in must not pass as a success, and SignedInTest signs in or says why it can't. Runs on its own (it
 * changes auth.* system properties): see testng-framework.xml.
 */
@Feature("Framework: sign-in checks")
public class SignInChecksTest extends BaseTest {

    private final Map<String, String> saved = new LinkedHashMap<>();

    /** Sets a system property for this test; {@link #restore()} puts the old value back. */
    private void set(String key, String value) {
        saved.putIfAbsent(key, System.getProperty(key));
        System.setProperty(key, value);
    }

    @AfterMethod(alwaysRun = true)
    public void restore() {
        saved.forEach((k, v) -> {
            if (v == null) {
                System.clearProperty(k);
            } else {
                System.setProperty(k, v);
            }
        });
        saved.clear();
        Auth.forgetSessions();
    }

    private void openSignInPage() {
        driver().get(ConfigManager.baseUrl() + "/login.html");
        Waits.pageReady();
    }

    @Test
    @Description("isDisplayedNow tries every locator without waiting, and names the one that matched")
    public void isDisplayedNowTriesEveryLocatorWithoutWaiting() {
        openSignInPage();
        SmartElement fallbackMatches = SmartElement.of("Decoy", By.id("not-here"), By.id("sign-in"));
        Assert.assertTrue(fallbackMatches.isDisplayedNow(), "the second locator finds the Sign in button");
        Assert.assertEquals(fallbackMatches.visibleNowBy(), Optional.of(By.id("sign-in")));

        long start = System.currentTimeMillis();
        Assert.assertFalse(SmartElement.of("Absent", By.id("not-here"), By.id("nor-here")).isDisplayedNow());
        Assert.assertTrue(System.currentTimeMillis() - start < 2000, "no waiting for an absent element");
    }

    @Test
    @Description("A marker whose fallback matches the sign-in form stops the sign-in with the locator named")
    public void markerVisibleOnTheSignInFormIsRejected() {
        set("auth.signed.in", "Local Home > Signed in badge");   // second locator css=button matches Sign in
        set("auth.session.reuse", "false");
        Auth.forgetSessions();

        IllegalStateException e = Assert.expectThrows(IllegalStateException.class, () -> Auth.signInAs("local"));
        Assert.assertTrue(e.getMessage().contains("is visible on the sign-in page"), e.getMessage());
        Assert.assertTrue(e.getMessage().contains("button"), e.getMessage());
    }

    @Test
    @Description("A rejected password fails at the sign-in, saying the form is still shown")
    public void rejectedPasswordFailsAtTheSignIn() {
        set("users.wrong.username", LocalSite.USER);
        set("users.wrong.password", "not-" + LocalSite.PASSWORD);
        set("auth.session.reuse", "false");
        set("auth.timeout", "6");   // a rejected password waits the whole auth.timeout (60 s by default)

        AssertionError e = Assert.expectThrows(AssertionError.class, () -> Auth.signInAs("wrong"));
        Assert.assertTrue(e.getMessage().contains("sign-in form is still shown"), e.getMessage());
    }

    @Test
    @Description("On the sign-in page, a marker that matches there doesn't count as signed in")
    public void signInPageIsNeverSignedIn() {
        openSignInPage();
        set("auth.signed.in", "Local Home > Signed in badge");
        Assert.assertFalse(new FormSignIn().isSignedIn(driver()), "the password field is still shown");

        set("auth.signed.in.form.gone", "false");   // the switch for apps that keep the field after signing in
        Assert.assertTrue(new FormSignIn().isSignedIn(driver()), "only the marker is checked");
    }

    @Test
    @Description("SignedInTest signs in as auth.default.user, or as the user a class names")
    public void signedInTestSignsIn() {
        set("auth.default.user", "local");
        new SignedInTest() { }.signIn();
        LocalHomePage home = new LocalHomePage();
        Assert.assertEquals(home.signedInAs.getText(), "Signed in as ada");

        driver().manage().deleteAllCookies();
        new SignedInTest() {
            @Override
            protected String user() {
                return "local";
            }
        }.signIn();
        Assert.assertEquals(home.go("/home.html").signedInAs.getText(), "Signed in as ada");
    }

    @Test
    @Description("Without a test user SignedInTest skips, or fails with auth.missing.user=fail, naming the variables")
    public void missingUserSkipsOrFails() {
        SignedInTest nobody = new SignedInTest() {
            @Override
            protected String user() {
                return "nobody";
            }
        };
        SkipException skip = Assert.expectThrows(SkipException.class, nobody::signIn);
        Assert.assertTrue(skip.getMessage().contains("UI_USERS_NOBODY_USERNAME"), skip.getMessage());
        Assert.assertTrue(skip.getMessage().contains("UI_USERS_NOBODY_PASSWORD"), skip.getMessage());

        set("auth.missing.user", "fail");
        Assert.expectThrows(IllegalStateException.class, nobody::signIn);
    }
}
