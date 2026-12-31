package com.accelerator.discovery.watch;

import com.accelerator.auth.Auth;
import com.accelerator.config.ConfigManager;
import com.accelerator.discovery.pagefile.PageFiles;
import com.accelerator.driver.DriverManager;
import com.accelerator.element.Waits;
import com.accelerator.repository.ObjectRepository;
import com.example.local.LocalSite;
import org.openqa.selenium.By;
import org.openqa.selenium.Keys;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.support.ui.WebDriverWait;
import org.testng.Assert;
import org.testng.annotations.AfterMethod;
import org.testng.annotations.BeforeMethod;
import org.testng.annotations.DataProvider;
import org.testng.annotations.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.stream.Stream;

/** --watch writes the auth.* settings from the sign-in it saw, and tests sign in with them. Changes system properties. */
@Test(singleThreaded = true)
public class SignInSettingsTest {

    private static final String PASSWORD = "desk-test-only";   // desk.html's own, in this repository only
    private final Map<String, String> saved = new HashMap<>();
    private final ClassLoader loader = Thread.currentThread().getContextClassLoader();
    private Path dir;
    private Path pages;
    private Path config;

    private void set(String key, String value) {
        if (!saved.containsKey(key)) {
            saved.put(key, System.getProperty(key));
        }
        System.setProperty(key, value);
    }

    @BeforeMethod
    public void project() throws Exception {
        dir = Files.createTempDirectory("sign-in-settings");
        pages = dir.resolve("pages");
        config = Files.createDirectories(dir.resolve("config")).resolve("default.properties");
        Files.writeString(config, "base.url=http://localhost\n");
        set("generator.auth.file", config.toString());
        set("generator.data.file", dir.resolve("generator/data-values.txt").toString());
        set("summary.dir", dir.resolve("reports").toString());
    }

    @AfterMethod(alwaysRun = true)
    public void restore() {
        DriverManager.quit();
        saved.forEach((k, v) -> {
            if (v == null) {
                System.clearProperty(k);
            } else {
                System.setProperty(k, v);
            }
        });
        saved.clear();
        Thread.currentThread().setContextClassLoader(loader);
        ObjectRepository.reload();
        Auth.forgetSessions();
    }

    @Test
    public void theSettingsOfAWatchedSignInWork() throws Exception {
        WebDriver d = open("/desk.html");
        Watcher w = Watcher.start(d, "--url", "/desk.html", "--name", "Trips", "--out", pages.toString(), "--scope", "main", "--no-shots");
        w.step();
        signIn(d, "dana@example.org", "wrong");
        new WebDriverWait(d, Duration.ofSeconds(5)).until(x -> !x.findElements(By.cssSelector("[role=alert]")).isEmpty());
        w.step();
        Assert.assertEquals(Files.readString(config), "base.url=http://localhost\n", "refused: nothing is written yet");

        signIn(d, "dana.reed@example.org", PASSWORD);
        until(w, "auth.page");
        w.finish();

        Properties p = properties();
        Assert.assertEquals(p.getProperty("users.user.username"), "dana.reed@example.org", "the one that got in");
        Assert.assertEquals(p.getProperty("auth.page"), "Login");
        Assert.assertEquals(p.getProperty("auth.username"), "Email");
        Assert.assertEquals(p.getProperty("auth.password"), "Password");
        Assert.assertEquals(p.getProperty("auth.submit"), "Sign in button", "neither Show password nor the SSO button");
        Assert.assertEquals(p.getProperty("auth.signed.in"), "Trips > Sign out button", "though it is outside --scope main");
        Assert.assertEquals(p.getProperty("base.url"), "http://localhost");
        String trips = Files.readString(pages.resolve("trips.yaml"));
        Assert.assertFalse(trips.contains("btn"), "a locator that finds the Sign in button too is left out: " + trips);
        Assert.assertFalse(trips.contains("Dana Reed' ") || trips.contains("Dana Reed button:") || trips.contains("='Dana"), trips);
        Assert.assertEquals(Files.readString(dir.resolve("generator/data-values.txt")).trim(), "Dana Reed");
        Assert.assertTrue(Files.readString(dir.resolve("reports/crawl-report.md")).contains("## Sign-in"));
        try (Stream<Path> all = Files.walk(dir)) {
            for (Path f : all.filter(Files::isRegularFile).toList()) {
                Assert.assertFalse(Files.readString(f, StandardCharsets.ISO_8859_1).contains(PASSWORD), "the password is in " + f);
            }
        }

        // a test signs in with nothing else, also once the Sign out button has moved to common.yaml
        String block = PageFiles.block(trips, "Sign out button");
        Files.writeString(pages.resolve("trips.yaml"), PageFiles.removeElement(trips, "Sign out button"));
        Files.writeString(pages.resolve("common.yaml"), "schemaVersion: 2\nelements:\n" + block + "\n");
        p.stringPropertyNames().stream().filter(k -> !k.equals("base.url")).forEach(k -> set(k, p.getProperty(k)));
        set("users.user.password", PASSWORD);
        DriverManager.quit();
        Thread.currentThread().setContextClassLoader(new ClassLoader(loader) {
            @Override
            public InputStream getResourceAsStream(String name) {
                if (!name.startsWith("pages/")) {
                    return super.getResourceAsStream(name);
                }
                try {
                    return Files.newInputStream(dir.resolve(name));   // the watch's page files, not this suite's
                } catch (IOException e) {
                    return null;
                }
            }
        });
        ObjectRepository.reload();
        Auth.forgetSessions();
        DriverManager.start();
        Auth.signInAs("user");
        Assert.assertEquals(DriverManager.getDriver().findElement(By.tagName("h1")).getText(), "Trips");
    }

    /** The form is sent to the server, which opens another page. */
    @Test(dataProvider = "bidi")
    public void aSignInThatLoadsAnotherPage(boolean bidi) throws Exception {
        set("browser.bidi", String.valueOf(bidi));
        WebDriver d = open("/login.html");
        Watcher w = Watcher.start(d, "--url", "/login.html", "--out", pages.toString(), "--no-shots");
        w.step();
        d.findElement(By.id("username")).sendKeys(LocalSite.USER);
        d.findElement(By.id("password")).sendKeys(LocalSite.PASSWORD, Keys.ENTER);
        new WebDriverWait(d, Duration.ofSeconds(10)).until(x -> x.getCurrentUrl().endsWith("/home.html"));
        until(w, "auth.page");
        w.finish();
        Properties p = properties();
        Assert.assertEquals(p.getProperty("users.user.username"), LocalSite.USER);
        Assert.assertEquals(p.getProperty("auth.username"), "User name");
        Assert.assertEquals(p.getProperty("auth.signed.in"), "Home > Sign out button");
    }

    @DataProvider
    public Object[][] bidi() {
        return new Object[][]{{true}, {false}};
    }

    @Test
    public void whatIsMissingIsLeftToFillIn() throws Exception {
        WebDriver d = open("/desk.html?code&plain");
        Watcher w = Watcher.start(d, "--url", "/desk.html?code&plain", "--name", "Trips", "--out", pages.toString(), "--no-shots");
        w.step();
        signIn(d, "dana@example.org", PASSWORD);
        new WebDriverWait(d, Duration.ofSeconds(5)).until(x -> !x.findElements(By.id("go")).isEmpty());
        w.step();
        d.findElement(By.id("go")).click();
        w.step();
        Assert.assertFalse(Files.readString(config).contains("auth."), "no signed-in element so far: a later page may have one");
        w.finish();
        String text = Files.readString(config);
        Assert.assertTrue(text.contains("\nauth.submit=Sign in button\n") && text.contains("\n# auth.signed.in=\n")
                && text.contains("\n# auth.otp=\n") && text.contains("\nusers.user.username=dana@example.org\n"), text);
    }

    /** The header names the user in small letters, or by the first name only: neither ends up in the project's names. */
    @Test(dataProvider = "people")
    public void theUserMenuIsNotNamedAfterThePerson(String page, String name) throws Exception {
        WebDriver d = open("/desk.html?" + page);
        Watcher w = Watcher.start(d, "--url", "/desk.html?" + page, "--name", "Trips", "--out", pages.toString(), "--no-shots");
        w.step();
        signIn(d, "someone@example.org", PASSWORD);
        until(w, "auth.page");
        w.finish();
        String trips = Files.readString(pages.resolve("trips.yaml"));
        Assert.assertEquals(properties().getProperty("auth.signed.in"), "Trips > User menu", trips);
        Assert.assertTrue(trips.contains("  User menu:\n    - css=div.topbar-userarea\n"), trips);
        Assert.assertFalse(PageFiles.block(trips, "User menu").toLowerCase().contains("dana"), trips);
        Path values = dir.resolve("generator/data-values.txt");
        Assert.assertEquals(Files.exists(values) ? Files.readString(values).trim() : "", name);
    }

    @DataProvider
    public Object[][] people() {
        return new Object[][]{{"area", "dana reed"}, {"first", ""}};
    }

    @Test
    public void settingsThatAreThereAreKept() throws Exception {
        Files.writeString(config, "auth.page=Mine\n");
        WebDriver d = open("/desk.html");
        Watcher w = Watcher.start(d, "--url", "/desk.html", "--name", "Trips", "--out", pages.toString(), "--no-shots");
        w.step();
        signIn(d, "dana@example.org", PASSWORD);
        new WebDriverWait(d, Duration.ofSeconds(5)).until(x -> !x.findElements(By.id("out")).isEmpty());
        w.step();
        w.finish();
        Assert.assertEquals(Files.readString(config), "auth.page=Mine\n");
    }

    @Test
    public void theFileIsAddedToAsItIs() throws Exception {
        Map<String, String> settings = new LinkedHashMap<>();
        settings.put("users.user.username", "CORP\\dana");
        settings.put("auth.submit", "Se connecter à Desk button");
        settings.put("auth.signed.in", null);
        Files.write(config, "# caf\u00e9\r\n# auth.page=Login\r\nbase.url=x".getBytes(StandardCharsets.ISO_8859_1));
        Assert.assertTrue(SignInSettings.write(config, "Sign-in", settings));
        String text = Files.readString(config, StandardCharsets.ISO_8859_1);
        Assert.assertTrue(text.startsWith("# caf\u00e9\r\n# auth.page=Login\r\nbase.url=x\r\n\r\n# Sign-in\r\n"), text);
        Assert.assertTrue(text.endsWith("# auth.signed.in=\r\n"), text);
        Properties p = properties();
        Assert.assertEquals(p.getProperty("users.user.username"), "CORP\\dana");
        Assert.assertEquals(p.getProperty("auth.submit"), "Se connecter à Desk button");
        Assert.assertFalse(SignInSettings.write(config, "Sign-in", settings), "once only");

        Files.writeString(config, "users.user.username=mine\n");
        Assert.assertTrue(SignInSettings.write(config, "Sign-in", settings));
        Assert.assertEquals(properties().getProperty("users.user.username"), "mine");
        Assert.assertFalse(SignInSettings.write(dir.resolve("none/default.properties"), "Sign-in", settings), "not a project");
    }

    private WebDriver open(String url) {
        DriverManager.start();
        WebDriver d = DriverManager.getDriver();
        d.get(ConfigManager.baseUrl() + url);
        Waits.pageReady();
        return d;
    }

    private static void signIn(WebDriver d, String user, String password) {
        d.findElement(By.id("who")).sendKeys(user);
        d.findElement(By.id("pw")).sendKeys(password);
        d.findElement(By.xpath("//button[.='Sign in']")).click();
    }

    private void until(Watcher w, String written) throws Exception {
        for (int i = 0; i < 10 && !Files.readString(config).contains(written); i++) {
            w.step();
            w.pause(300);
        }
        Assert.assertTrue(Files.readString(config).contains(written), Files.readString(config) + List.of(w.lastStatus() + ""));
    }

    private Properties properties() throws Exception {
        Properties p = new Properties();
        try (var in = Files.newInputStream(config)) {
            p.load(in);
        }
        return p;
    }
}
