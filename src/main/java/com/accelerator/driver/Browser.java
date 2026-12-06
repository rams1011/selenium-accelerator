package com.accelerator.driver;

import com.accelerator.config.ConfigManager;
import org.openqa.selenium.MutableCapabilities;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.chrome.ChromeDriver;
import org.openqa.selenium.chrome.ChromeOptions;
import org.openqa.selenium.chromium.ChromiumOptions;
import org.openqa.selenium.edge.EdgeDriver;
import org.openqa.selenium.edge.EdgeOptions;
import org.openqa.selenium.firefox.FirefoxDriver;
import org.openqa.selenium.firefox.FirefoxOptions;
import org.openqa.selenium.safari.SafariDriver;
import org.openqa.selenium.safari.SafariOptions;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The browsers the framework starts (config {@code browser}): each knows its own options and how to start locally.
 * A new browser is a new constant here; {@link DriverFactory} doesn't change.
 */
enum Browser {

    CHROME {
        @Override
        MutableCapabilities options(boolean headless, Path downloads, boolean remote) {
            ChromeOptions o = chromium(new ChromeOptions(), headless, downloads, remote);
            o.addArguments("--no-sandbox");
            return o;
        }

        @Override
        WebDriver startLocal(MutableCapabilities options) {
            return new ChromeDriver((ChromeOptions) options);
        }
    },

    EDGE {
        @Override
        MutableCapabilities options(boolean headless, Path downloads, boolean remote) {
            return chromium(new EdgeOptions(), headless, downloads, remote);
        }

        @Override
        WebDriver startLocal(MutableCapabilities options) {
            return new EdgeDriver((EdgeOptions) options);
        }
    },

    FIREFOX {
        @Override
        MutableCapabilities options(boolean headless, Path downloads, boolean remote) {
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

        @Override
        WebDriver startLocal(MutableCapabilities options) {
            return new FirefoxDriver((FirefoxOptions) options);
        }
    },

    SAFARI {
        @Override
        MutableCapabilities options(boolean headless, Path downloads, boolean remote) {
            return new SafariOptions();
        }

        @Override
        WebDriver startLocal(MutableCapabilities options) {
            return new SafariDriver((SafariOptions) options);
        }
    };

    private static final Pattern METRICS = Pattern.compile("(\\d+)x(\\d+)(?:@([\\d.]+))?");

    /** The browser's options before the {@code cap.*} settings: headless, downloads folder, popups off. */
    abstract MutableCapabilities options(boolean headless, Path downloads, boolean remote);

    /** A browser on this machine with these options. */
    abstract WebDriver startLocal(MutableCapabilities options);

    /** The browser called {@code name} (any case). */
    static Browser named(String name) {
        try {
            return valueOf(name.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Unsupported browser: " + name.toLowerCase(Locale.ROOT)
                    + " (use chrome, firefox, edge or safari)");
        }
    }

    /** Chrome and Edge: the same Chromium switches, preferences and mobile emulation. */
    private static <T extends ChromiumOptions<T>> T chromium(T o, boolean headless, Path downloads, boolean remote) {
        if (headless) {
            o.addArguments("--headless=new");
        }
        o.addArguments("--disable-notifications", "--disable-dev-shm-usage",
                "--remote-allow-origins=*", "--disable-search-engine-choice-screen",
                "--disable-features=PasswordLeakDetection,PasswordCheck");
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
}
