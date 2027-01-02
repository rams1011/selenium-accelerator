package com.example.local;

import com.accelerator.auth.Auth;
import com.accelerator.base.BaseTest;
import com.accelerator.data.DataSource;
import com.accelerator.driver.Downloads;
import com.accelerator.driver.DriverManager;
import com.accelerator.driver.Network;
import com.accelerator.element.PageElement;
import com.accelerator.element.SmartElement;
import com.accelerator.element.Verify;
import com.accelerator.reporting.ReportManager;
import com.accelerator.reporting.TestLog;
import com.accelerator.secrets.SecretMasker;
import io.qameta.allure.Description;
import io.qameta.allure.Feature;
import org.openqa.selenium.By;
import org.openqa.selenium.JavascriptExecutor;
import org.slf4j.LoggerFactory;
import org.testng.Assert;
import org.testng.annotations.Test;

import java.nio.file.Files;
import java.nio.file.Path;

/** Sign-in and session reuse, several browsers, tabs, network stubs, downloads, shadow DOM and masking. */
@Feature("Framework: production features")
public class ProductionFeaturesTest extends BaseTest {

    @Test
    @Description("The first sign-in goes through the form; later browsers reuse the session")
    public void signInOnceThenReuseTheSession() {
        Auth.signInAs("local");
        LocalHomePage home = new LocalHomePage();
        Verify.equals("Main browser", home.signedInAs::text, "Signed in as ada");
        int signInsAfterFirst = LocalSite.SIGN_INS.get();

        DriverManager.switchTo("second");
        Auth.signInAs("local");
        Verify.equals("Second browser", home.signedInAs::text, "Signed in as ada");
        Assert.assertEquals(LocalSite.SIGN_INS.get(), signInsAfterFirst, "the second browser reused the session");
        Assert.assertEquals(SecretMasker.mask("pw " + LocalSite.PASSWORD), "pw " + SecretMasker.MASK);
    }

    @Test
    @Description("Each browser has its own cookies, so two users can work in one test")
    public void browsersAreIsolated() {
        Auth.signInAs("local");
        LocalHomePage home = new LocalHomePage();
        DriverManager.inBrowser("anonymous", () ->
                Verify.equals("Anonymous browser", home.signedInAs::text, "Not signed in"));
        Assert.assertEquals(DriverManager.current(), DriverManager.MAIN);
        Verify.equals("Main browser", home.signedInAs::text, "Signed in as ada");
    }

    @Test
    @Description("A stubbed API response changes what the page shows; clearing it restores the real one")
    public void networkStubs() {
        LocalHomePage page = new LocalHomePage();
        Network.stubJson("/api/items", 200, "[]");
        page.go("/items.html");
        Assert.assertTrue(page.noItems.isVisible(), "'No items' with the stubbed empty list");

        Network.clear();
        page.go("/items.html");
        Verify.eventually("real items", page::itemCount, n -> n == 2);
    }

    @Test
    @Description("A downloaded file lands in this browser's own folder")
    public void downloads() throws Exception {
        LocalHomePage home = new LocalHomePage().go("/home.html");
        home.downloadLink.click();
        Path csv = Downloads.waitFor("report-*.csv");
        Assert.assertTrue(csv.startsWith(Downloads.dir()));
        Assert.assertTrue(Files.readString(csv).contains("Grace"));
        Assert.assertEquals(DataSource.rows(csv.toString()).size(), 2);
    }

    @Test
    @Description("Tabs opened by the page or by the test are found by title or url")
    public void tabs() {
        LocalHomePage home = new LocalHomePage().go("/home.html");
        home.itemsLink.click();
        DriverManager.switchToTab("Items");
        Assert.assertEquals(driver().getTitle(), "Items");
        DriverManager.openTab("/shadow.html");
        Assert.assertEquals(driver().getTitle(), "Shadow DOM");
        DriverManager.switchToTab("/home.html");
        Assert.assertEquals(driver().getTitle(), "Home");
    }

    @Test
    @Description("shadow= locators reach buttons inside nested web components")
    public void shadowDom() {
        LocalHomePage page = new LocalHomePage().go("/shadow.html");
        page.shadowSignOut.click();
        Verify.equals("Result", page.shadowResult::text, "signed out from the shadow DOM");
    }

    @Test
    @Description("Page sources attached to reports never contain passwords")
    public void pageSourcesAreMasked() {
        driver().get(com.accelerator.config.ConfigManager.baseUrl() + "/login.html");
        PageElement password = SmartElement.of("Password", By.id("password"));
        password.fillSecret("Typed-In-Pw-9");
        // Frameworks such as React mirror the typed value into the attribute
        ((JavascriptExecutor) driver()).executeScript(
                "document.getElementById('password').setAttribute('value', arguments[0]);"
                        + "document.body.setAttribute('data-debug', arguments[0]);", "Typed-In-Pw-9");
        String html = ReportManager.maskedPageSource();
        Assert.assertFalse(html.contains("Typed-In-Pw-9"), "password value removed and masked");
        Assert.assertTrue(html.contains("data-debug=\"******\""), "registered secret masked elsewhere too");
    }

    @Test
    @Description("Each test has its own log for its report")
    public void perTestLog() {
        LoggerFactory.getLogger(getClass()).info("marker for this test only");
        String log = TestLog.text();
        Assert.assertTrue(log.contains("marker for this test only"), log);
        Assert.assertFalse(log.contains("==== START  ProductionFeaturesTest.tabs"), "no lines from other tests");
    }
}
