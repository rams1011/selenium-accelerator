package com.accelerator.driver;

import com.accelerator.data.ValueResolver;
import com.accelerator.config.ConfigManager;
import com.accelerator.secrets.SecretMasker;
import org.openqa.selenium.Dimension;
import org.openqa.selenium.MutableCapabilities;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.remote.LocalFileDetector;
import org.openqa.selenium.remote.RemoteWebDriver;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Creates local or remote (Grid or cloud) WebDriver instances from configuration.
 * Driver binaries are resolved automatically by Selenium Manager.
 *
 * <ul>
 *   <li>{@code browser}: chrome, firefox, edge or safari (Safari: macOS or a cloud provider).</li>
 *   <li>{@code grid.url}: a Selenium Grid or a cloud provider's hub (BrowserStack, Sauce Labs, LambdaTest).</li>
 *   <li>{@code cap.*}: any extra capability. A name with a vendor prefix and a dot goes into that vendor's
 *       options: {@code cap.bstack:options.os=Windows} becomes {@code "bstack:options": {"os": "Windows"}}.
 *       Values may use {@code ${secret:...}} and {@code ${env:...}}; true/false and numbers are typed.</li>
 *   <li>{@code browser.bidi}: WebDriver BiDi (default true) for Chrome, Edge and Firefox; see {@link Bidi}.</li>
 *   <li>{@code mobile.emulation}: Chrome/Edge device emulation, a device name ("Pixel 7") or
 *       {@code 390x844@3} (width x height @ pixel ratio); {@code mobile.user.agent} optionally.</li>
 * </ul>
 * Each browser gets its own downloads folder ({@link Downloads}).
 */
public final class DriverFactory {

    private static final Logger LOG = LoggerFactory.getLogger(DriverFactory.class);

    private DriverFactory() {
    }

    public static WebDriver create() {
        return create(null);
    }

    /** @param sessionName shown in the Grid UI and used for Grid video file names (optional) */
    public static WebDriver create(String sessionName) {
        String browser = ConfigManager.browser().toLowerCase();
        boolean headless = ConfigManager.headless();
        String gridUrl = ConfigManager.gridUrl();
        boolean remote = gridUrl != null && !gridUrl.isBlank();
        Path downloads = Downloads.newFolder();

        Browser kind = Browser.named(browser);
        MutableCapabilities options = kind.options(headless, downloads, remote);
        Bidi.request(options, kind);   // webSocketUrl; cap.webSocketUrl=false or browser.bidi=false turns it off
        applyCapabilities(options, ConfigManager.withPrefix("cap."));

        WebDriver driver;
        if (remote) {
            // Cloud hubs often carry credentials in the url (https://user:key@hub...): keep them out of logs.
            String userInfo = URI.create(gridUrl).getUserInfo();
            if (userInfo != null) {
                SecretMasker.register(userInfo);
                SecretMasker.register(userInfo.substring(userInfo.indexOf(':') + 1));
            }
            // Cloud providers may not answer /status like a Grid does: grid.skip.status.check=true
            if (!ConfigManager.getBoolean("grid.skip.status.check", false)) {
                GridStatus.waitUntilReady(gridUrl, ConfigManager.getInt("grid.wait.seconds", 60));
            }
            if (sessionName != null) {
                options.setCapability("se:name", sessionName);
            }
            // Grid keeps the files a browser downloads so Downloads can fetch them (node: --enable-managed-downloads)
            options.setCapability("se:downloadsEnabled", true);
            String version = ConfigManager.get("browser.version", "");
            if (!version.isEmpty()) {
                options.setCapability("browserVersion", version);
            }
            LOG.info("Starting remote {} on {} (headless={})", browser, SecretMasker.mask(gridUrl), headless);
            try {
                RemoteWebDriver r = new RemoteWebDriver(URI.create(gridUrl).toURL(), options);
                // send files from this machine to the remote browser for <input type=file> uploads
                r.setFileDetector(new LocalFileDetector());
                driver = r;
            } catch (Exception e) {
                throw new IllegalStateException("Could not start a " + browser + " session on " + SecretMasker.mask(gridUrl)
                        + ". Is a " + browser + " node registered? " + SecretMasker.mask(e.getMessage()), e);
            }
        } else {
            LOG.info("Starting local {} (headless={})", browser, headless);
            driver = startLocal(() -> kind.startLocal(options));
        }
        Downloads.register(driver, downloads, remote);
        Bidi.start(driver);            // log and network events, preload scripts
        PageTracker.install(driver);   // waits, browser errors and the replay's network list
        Replay.start(driver);          // frames and actions for the failure replay

        driver.manage().timeouts().pageLoadTimeout(Duration.ofSeconds(ConfigManager.pageLoadTimeout()));
        driver.manage().timeouts().implicitlyWait(Duration.ZERO); // explicit waits only
        sizeWindow(driver);
        return driver;
    }

    /**
     * Makes the window at least {@code window.width} x {@code window.height} (default 1920 x 1080; the screen may allow
     * less), unless {@code mobile.emulation} sets the size. A page can show other elements when it is narrower (a
     * table's checkboxes can go). Never shrinks a window. Returns true when the size changed.
     */
    public static boolean sizeWindow(WebDriver driver) {
        if (!ConfigManager.get("mobile.emulation", "").isEmpty()) {
            return false;
        }
        int width = ConfigManager.getInt("window.width", 1920);
        int height = ConfigManager.getInt("window.height", 1080);
        Dimension now = driver.manage().window().getSize();
        if (now.getWidth() >= width && now.getHeight() >= height) {
            return false;
        }
        driver.manage().window().setSize(new Dimension(Math.max(width, now.getWidth()), Math.max(height, now.getHeight())));
        return !driver.manage().window().getSize().equals(now);
    }

    /**
     * Starts a local browser, trying again {@code browser.start.retries} times (default 1) when it doesn't start:
     * on a busy machine Chrome can crash or be too slow at startup ("DevToolsActivePort file doesn't exist"), and
     * one failed start used to skip every test left in the class.
     */
    static WebDriver startLocal(java.util.function.Supplier<WebDriver> start) {
        int retries = Math.max(0, ConfigManager.getInt("browser.start.retries", 1));
        for (int attempt = 1; ; attempt++) {
            try {
                return start.get();
            } catch (org.openqa.selenium.SessionNotCreatedException e) {
                if (attempt > retries) {
                    LOG.debug("Browser start failed (attempt {} of {}), giving up: {}", attempt, retries + 1, firstLine(e));
                    throw e;
                }
                LOG.debug("Browser start failed (attempt {} of {}), trying again: {}", attempt, retries + 1, firstLine(e));
            }
        }
    }

    private static String firstLine(Throwable e) {
        String m = e.getMessage();
        return m == null ? e.getClass().getSimpleName() : m.lines().findFirst().orElse("").trim();
    }

    /**
     * {@code cap.*} settings into capabilities. "vendor:options.key" (a name with ':' before the first dot) goes into
     * a nested map; everything else is set as is.
     */
    @SuppressWarnings("unchecked")
    static void applyCapabilities(MutableCapabilities options, Map<String, String> caps) {
        Map<String, Map<String, Object>> vendor = new LinkedHashMap<>();
        caps.forEach((name, raw) -> {
            Object value = typed(ValueResolver.resolve(raw));
            if (value instanceof String s) {
                SecretMasker.registerIfSecret(name, s);
            }
            int dot = name.indexOf('.');
            if (dot > 0 && name.substring(0, dot).contains(":")) {
                vendor.computeIfAbsent(name.substring(0, dot), k -> {
                    Object existing = options.getCapability(k);
                    return existing instanceof Map<?, ?> map
                            ? new LinkedHashMap<>((Map<String, Object>) map) : new LinkedHashMap<>();
                }).put(name.substring(dot + 1), value);
            } else {
                options.setCapability(name, value);
            }
        });
        vendor.forEach(options::setCapability);
    }

    static Object typed(String value) {
        if (value == null) {
            return null;
        }
        if (value.equalsIgnoreCase("true") || value.equalsIgnoreCase("false")) {
            return Boolean.parseBoolean(value);
        }
        if (value.matches("-?\\d{1,9}")) {
            return Integer.parseInt(value);
        }
        return value;
    }
}
