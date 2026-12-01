package com.accelerator.driver;

import com.accelerator.bdd.context.ValueResolver;
import com.accelerator.config.ConfigManager;
import com.accelerator.secrets.SecretMasker;
import org.openqa.selenium.Dimension;
import org.openqa.selenium.MutableCapabilities;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.chrome.ChromeDriver;
import org.openqa.selenium.chrome.ChromeOptions;
import org.openqa.selenium.chromium.ChromiumOptions;
import org.openqa.selenium.edge.EdgeDriver;
import org.openqa.selenium.edge.EdgeOptions;
import org.openqa.selenium.firefox.FirefoxDriver;
import org.openqa.selenium.firefox.FirefoxOptions;
import org.openqa.selenium.remote.LocalFileDetector;
import org.openqa.selenium.remote.RemoteWebDriver;
import org.openqa.selenium.safari.SafariDriver;
import org.openqa.selenium.safari.SafariOptions;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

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
 *   <li>{@code mobile.emulation}: Chrome/Edge device emulation, a device name ("Pixel 7") or
 *       {@code 390x844@3} (width x height @ pixel ratio); {@code mobile.user.agent} optionally.</li>
 * </ul>
 * Each browser gets its own downloads folder ({@link Downloads}).
 */
public final class DriverFactory {

    private static final Logger LOG = LoggerFactory.getLogger(DriverFactory.class);
    private static final Pattern METRICS = Pattern.compile("(\\d+)x(\\d+)(?:@([\\d.]+))?");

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

        MutableCapabilities options = switch (browser) {
            case "chrome" -> chromium(new ChromeOptions(), headless, downloads, remote);
            case "edge" -> chromium(new EdgeOptions(), headless, downloads, remote);
            case "firefox" -> firefoxOptions(headless, downloads, remote);
            case "safari" -> new SafariOptions();
            default -> throw new IllegalArgumentException("Unsupported browser: " + browser
                    + " (use chrome, firefox, edge or safari)");
        };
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
            driver = switch (browser) {
                case "chrome" -> new ChromeDriver((ChromeOptions) options);
                case "firefox" -> new FirefoxDriver((FirefoxOptions) options);
                case "safari" -> new SafariDriver((SafariOptions) options);
                default -> new EdgeDriver((EdgeOptions) options);
            };
        }
        Downloads.register(driver, downloads, remote);
        PageTracker.install(driver);   // waits, browser errors and the replay's network list
        Replay.start(driver);          // frames and actions for the failure replay

        driver.manage().timeouts().pageLoadTimeout(Duration.ofSeconds(ConfigManager.pageLoadTimeout()));
        driver.manage().timeouts().implicitlyWait(Duration.ZERO); // explicit waits only
        if (ConfigManager.get("mobile.emulation", "").isEmpty()) {
            driver.manage().window().setSize(new Dimension(
                    ConfigManager.getInt("window.width", 1920),
                    ConfigManager.getInt("window.height", 1080)));
        }
        return driver;
    }

    private static <T extends ChromiumOptions<T>> T chromium(T o, boolean headless, Path downloads, boolean remote) {
        if (headless) {
            o.addArguments("--headless=new");
        }
        o.addArguments("--disable-notifications", "--disable-dev-shm-usage",
                "--remote-allow-origins=*", "--disable-search-engine-choice-screen",
                "--disable-features=PasswordLeakDetection,PasswordCheck");
        if (o instanceof ChromeOptions) {
            o.addArguments("--no-sandbox");
        }
        Map<String, Object> prefs = new HashMap<>(Map.of(
                // Chrome/Edge password-manager and breach-warning popups block clicks after a login
                "credentials_enable_service", false,
                "profile.password_manager_enabled", false,
                "profile.password_manager_leak_detection", false,
                "download.prompt_for_download", false,
                "safebrowsing.enabled", true));
        if (!remote) {
            prefs.put("download.default_directory", downloads.toAbsolutePath().toString());
        }
        o.setExperimentalOption("prefs", prefs);

        String device = ConfigManager.get("mobile.emulation", "");
        if (!device.isEmpty()) {
            Map<String, Object> emulation = new LinkedHashMap<>();
            Matcher m = METRICS.matcher(device.trim());
            if (m.matches()) {
                emulation.put("deviceMetrics", Map.of(
                        "width", Integer.parseInt(m.group(1)),
                        "height", Integer.parseInt(m.group(2)),
                        "pixelRatio", m.group(3) == null ? 1.0 : Double.parseDouble(m.group(3)),
                        "touch", true));
                String ua = ConfigManager.get("mobile.user.agent", "");
                if (!ua.isEmpty()) {
                    emulation.put("userAgent", ua);
                }
            } else {
                emulation.put("deviceName", device.trim());
            }
            o.setExperimentalOption("mobileEmulation", emulation);
        }
        return o;
    }

    private static FirefoxOptions firefoxOptions(boolean headless, Path downloads, boolean remote) {
        FirefoxOptions o = new FirefoxOptions();
        if (headless) {
            o.addArguments("-headless");
        }
        o.addPreference("browser.download.folderList", 2);
        o.addPreference("browser.download.manager.showWhenStarting", false);
        o.addPreference("browser.download.alwaysOpenPanel", false);
        o.addPreference("browser.helperApps.neverAsk.saveToDisk",
                "application/pdf,application/zip,application/octet-stream,text/csv,application/json,"
                        + "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet,application/vnd.ms-excel");
        o.addPreference("pdfjs.disabled", true);
        if (!remote) {
            o.addPreference("browser.download.dir", downloads.toAbsolutePath().toString());
        }
        return o;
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
