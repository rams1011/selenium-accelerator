package com.accelerator.config;

import java.io.IOException;
import java.io.InputStream;
import java.util.Properties;

/**
 * Layered configuration, later wins: accelerator-defaults.properties (jar) -> default.properties (project)
 * -> {env}.properties -> UI_* environment variables -> JVM system properties.
 * Select the environment with -Denv=qa or UI_ENV=qa.
 */
public final class ConfigManager {

    private static final Properties PROPS = new Properties();

    static {
        load("config/accelerator-defaults.properties", true);   // inside the accelerator jar
        load("config/default.properties", false);              // the test project's own settings
        String env = System.getProperty("env", System.getenv().getOrDefault("UI_ENV", "")).trim();
        if (!env.isEmpty()) {
            load("config/" + env + ".properties", true);
        }
    }

    private ConfigManager() {
    }

    private static void load(String resource, boolean required) {
        try (InputStream in = ConfigManager.class.getClassLoader().getResourceAsStream(resource)) {
            if (in == null) {
                if (required) {
                    throw new IllegalStateException("Config file not found on classpath: " + resource);
                }
                return;
            }
            PROPS.load(in);
        } catch (IOException e) {
            throw new IllegalStateException("Could not read config file " + resource, e);
        }
    }

    /**
     * Lookup order: -Dkey=value, then environment variable UI_KEY (dots become underscores,
     * e.g. grid.url -> UI_GRID_URL, app.password -> UI_APP_PASSWORD), then {env}.properties,
     * then default.properties. Environment variables are how CI passes secrets and settings.
     */
    public static String get(String key) {
        String sys = System.getProperty(key);
        if (sys != null && !sys.isBlank()) {
            return sys.trim();
        }
        String fromEnv = System.getenv(envName(key));
        if (fromEnv != null && !fromEnv.isBlank()) {
            return fromEnv.trim();
        }
        String value = PROPS.getProperty(key);
        return value == null ? null : value.trim();
    }

    public static String envName(String key) {
        return "UI_" + key.toUpperCase().replace('.', '_').replace('-', '_');
    }

    public static String get(String key, String defaultValue) {
        String value = get(key);
        return value == null || value.isEmpty() ? defaultValue : value;
    }

    public static int getInt(String key, int defaultValue) {
        String value = get(key);
        return value == null || value.isEmpty() ? defaultValue : Integer.parseInt(value);
    }

    public static boolean getBoolean(String key, boolean defaultValue) {
        String value = get(key);
        return value == null || value.isEmpty() ? defaultValue : Boolean.parseBoolean(value);
    }

    // Convenience accessors for the most-used settings
    public static String browser() {
        return get("browser", "chrome");
    }

    public static boolean headless() {
        return getBoolean("headless", false);
    }

    public static String gridUrl() {
        return get("grid.url", "");
    }

    public static String baseUrl() {
        return get("base.url");
    }

    public static int explicitTimeout() {
        return getInt("timeout.explicit", 15);
    }

    public static int pageLoadTimeout() {
        return getInt("timeout.pageload", 60);
    }

    public static int pollingMs() {
        return getInt("wait.polling.ms", 250);
    }
}
