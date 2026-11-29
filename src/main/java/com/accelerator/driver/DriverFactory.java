package com.accelerator.driver;

import com.accelerator.config.ConfigManager;
import org.openqa.selenium.Dimension;
import org.openqa.selenium.MutableCapabilities;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.chrome.ChromeDriver;
import org.openqa.selenium.chrome.ChromeOptions;
import org.openqa.selenium.edge.EdgeDriver;
import org.openqa.selenium.edge.EdgeOptions;
import org.openqa.selenium.firefox.FirefoxDriver;
import org.openqa.selenium.firefox.FirefoxOptions;
import org.openqa.selenium.remote.LocalFileDetector;
import org.openqa.selenium.remote.RemoteWebDriver;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.URI;
import java.time.Duration;

/**
 * Creates local or remote (Grid) WebDriver instances from configuration.
 * Driver binaries are resolved automatically by Selenium Manager.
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

        MutableCapabilities options = switch (browser) {
            case "chrome" -> chromeOptions(headless);
            case "firefox" -> firefoxOptions(headless);
            case "edge" -> edgeOptions(headless);
            default -> throw new IllegalArgumentException("Unsupported browser: " + browser);
        };

        WebDriver driver;
        if (gridUrl != null && !gridUrl.isBlank()) {
            GridStatus.waitUntilReady(gridUrl, ConfigManager.getInt("grid.wait.seconds", 60));
            if (sessionName != null) {
                options.setCapability("se:name", sessionName);
            }
            String version = ConfigManager.get("browser.version", "");
            if (!version.isEmpty()) {
                options.setCapability("browserVersion", version);
            }
            LOG.info("Starting remote {} on {} (headless={})", browser, gridUrl, headless);
            try {
                RemoteWebDriver remote = new RemoteWebDriver(URI.create(gridUrl).toURL(), options);
                // send files from this machine to the remote browser for <input type=file> uploads
                remote.setFileDetector(new LocalFileDetector());
                driver = remote;
            } catch (Exception e) {
                throw new IllegalStateException("Could not start a " + browser + " session on Selenium Grid at " + gridUrl
                        + ". Is a " + browser + " node registered? " + e.getMessage(), e);
            }
        } else {
            LOG.info("Starting local {} (headless={})", browser, headless);
            driver = switch (browser) {
                case "chrome" -> new ChromeDriver((ChromeOptions) options);
                case "firefox" -> new FirefoxDriver((FirefoxOptions) options);
                default -> new EdgeDriver((EdgeOptions) options);
            };
        }

        driver.manage().timeouts().pageLoadTimeout(Duration.ofSeconds(ConfigManager.pageLoadTimeout()));
        driver.manage().timeouts().implicitlyWait(Duration.ZERO); // explicit waits only
        driver.manage().window().setSize(new Dimension(
                ConfigManager.getInt("window.width", 1920),
                ConfigManager.getInt("window.height", 1080)));
        return driver;
    }

    private static ChromeOptions chromeOptions(boolean headless) {
        ChromeOptions o = new ChromeOptions();
        if (headless) {
            o.addArguments("--headless=new");
        }
        o.addArguments("--disable-notifications", "--disable-dev-shm-usage", "--no-sandbox",
                "--remote-allow-origins=*", "--disable-search-engine-choice-screen",
                "--disable-features=PasswordLeakDetection,PasswordCheck");
        o.setExperimentalOption("prefs", noPasswordPopups());
        return o;
    }

    /** Chrome/Edge password-manager and breach-warning popups block clicks after a login. */
    private static java.util.Map<String, Object> noPasswordPopups() {
        return java.util.Map.of(
                "credentials_enable_service", false,
                "profile.password_manager_enabled", false,
                "profile.password_manager_leak_detection", false);
    }

    private static FirefoxOptions firefoxOptions(boolean headless) {
        FirefoxOptions o = new FirefoxOptions();
        if (headless) {
            o.addArguments("-headless");
        }
        return o;
    }

    private static EdgeOptions edgeOptions(boolean headless) {
        EdgeOptions o = new EdgeOptions();
        if (headless) {
            o.addArguments("--headless=new");
        }
        o.addArguments("--disable-notifications", "--disable-dev-shm-usage",
                "--disable-features=PasswordLeakDetection,PasswordCheck");
        o.setExperimentalOption("prefs", noPasswordPopups());
        return o;
    }
}
