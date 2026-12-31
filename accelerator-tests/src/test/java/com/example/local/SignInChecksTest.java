package com.example.local;

import com.accelerator.auth.Auth;
import com.accelerator.auth.Credentials;
import com.accelerator.auth.FormSignIn;
import com.accelerator.auth.SignInStrategy;
import com.accelerator.base.BaseTest;
import com.accelerator.base.SignedInTest;
import com.accelerator.config.ConfigManager;
import com.accelerator.driver.DriverManager;
import com.accelerator.element.PageElement;
import com.accelerator.element.SmartElement;
import com.accelerator.element.Waits;
import io.qameta.allure.Description;
import io.qameta.allure.Feature;
import org.openqa.selenium.By;
import org.openqa.selenium.JavascriptExecutor;
import org.openqa.selenium.WebDriver;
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
    @Description("isVisible and shownBy answer without waiting; shownBy names the locator that matched")
    public void visibilityIsAnsweredWithoutWaiting() {
        openSignInPage();
        PageElement fallbackMatches = SmartElement.of("Decoy", By.id("not-here"), By.id("sign-in"));
        Assert.assertTrue(fallbackMatches.isVisible(), "the second locator finds the Sign in button");
        Assert.assertEquals(fallbackMatches.shownBy(), By.id("sign-in").toString());

        long start = System.currentTimeMillis();
        Assert.assertFalse(SmartElement.of("Absent", By.id("not-here"), By.id("nor-here")).isVisible());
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
        Assert.assertEquals(home.signedInAs.text(), "Signed in as ada");

        driver().manage().deleteAllCookies();
        new SignedInTest() {
            @Override
            protected String user() {
                return "local";
            }
        }.signIn();
        Assert.assertEquals(home.go("/home.html").signedInAs.text(), "Signed in as ada");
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

    @Test
    @Description("Without auth.signed.in a session can't be checked, so it isn't copied: every browser signs in")
    public void withoutAMarkerEveryBrowserSignsInThroughTheForm() {
        set("auth.signed.in", "");
        Auth.forgetSessions();
        Auth.signInAs("local");
        int afterFirst = LocalSite.SIGN_INS.get();

        DriverManager.switchTo("second");
        Auth.signInAs("local");
        Assert.assertEquals(new LocalHomePage().go("/home.html").signedInAs.text(), "Signed in as ada");
        Assert.assertEquals(LocalSite.SIGN_INS.get(), afterFirst + 1, "the second browser signed in through the form");
    }

    /** Never sure the browser is signed in, and notes whether the browser still had a session when asked to sign in. */
    public static class Unsure implements SignInStrategy {
        static volatile String leftOver;

        @Override
        public void signIn(WebDriver driver, Credentials user) {
            Object storage = ((JavascriptExecutor) driver).executeScript("return Object.keys(localStorage)"
                    + ".concat(Object.keys(sessionStorage)).filter(k => !k.startsWith('__acc')).length");
            leftOver = driver.manage().getCookies().size() + " cookie(s), " + storage + " storage item(s)";
            new FormSignIn().signIn(driver, user);
        }

        @Override
        public boolean isSignedIn(WebDriver driver) {
            return false;
        }
    }

    @Test
    @Description("A copied session that isn't accepted is removed before signing in again")
    public void aRejectedSessionIsRemovedBeforeSigningInAgain() {
        set("auth.strategy", Unsure.class.getName());
        Auth.forgetSessions();
        Auth.signInAs("local");
        ((JavascriptExecutor) driver()).executeScript("localStorage.setItem('app-token', 'x')");

        Auth.signInAs("local");   // restores the stored session, isn't sure of it, clears it, signs in
        Assert.assertEquals(Unsure.leftOver, "0 cookie(s), 0 storage item(s)");
        Assert.assertEquals(new LocalHomePage().go("/home.html").signedInAs.text(), "Signed in as ada");
    }

    @Test
    @Description("A sign-in element the page files don't define names the auth.* setting to change, and a value")
    public void anUndefinedSignInElementNamesItsSetting() {
        set("auth.submit", "Go button");
        set("auth.session.reuse", "false");
        IllegalArgumentException e = Assert.expectThrows(IllegalArgumentException.class, () -> Auth.signInAs("local"));
        Assert.assertTrue(e.getMessage().startsWith("auth.submit='Go button': Element 'Go button' is not defined in"), e.getMessage());
        Assert.assertTrue(e.getMessage().endsWith("Set auth.submit in config/default.properties to the element's name on the"
                + " 'Local Login' page (auth.page), e.g. auth.submit=Sign in button"), e.getMessage());
    }
}
