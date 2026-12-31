package com.accelerator.element;

import com.accelerator.config.ConfigManager;
import org.openqa.selenium.By;

import java.util.Locale;

/**
 * Makes page elements on the engine asked for: the element's {@code engine:}, else its page file's {@code engine:},
 * else {@code element.engine} (smart by default).
 */
public final class ElementEngine {

    private ElementEngine() {
    }

    /** element.engine: "smart" (default) or "standard". */
    public static String defaultEngine() {
        String e = ConfigManager.get("element.engine", "smart").trim().toLowerCase(Locale.ROOT);
        if (!e.equals("smart") && !e.equals("standard")) {
            throw new IllegalArgumentException("element.engine is smart or standard, not '" + e + "'");
        }
        return e;
    }

    /**
     * An element on {@code engine} ("smart" or "standard"), or on element.engine when null.
     *
     * @param fallbacks asked in order only when the ones before them find nothing
     */
    public static PageElement create(String engine, String name, By primary, By... fallbacks) {
        String e = engine == null ? defaultEngine() : engine;
        return switch (e) {
            case "standard" -> StandardElement.of(name, primary, fallbacks);
            case "smart" -> SmartElement.of(name, primary, fallbacks);
            default -> throw new IllegalArgumentException("engine is smart or standard, not '" + e + "'");
        };
    }
}
