package com.accelerator.generator;

import java.util.List;
import java.util.Map;

/**
 * One element a scan found: its name (made unique on the page), kind, quality and locators (best first), and the
 * values its ${...} placeholders had on this page. What the page file, the summary and the fingerprints are made of.
 */
final class ScannedElement {
    String name;
    final String kind;
    final List<String> locators;
    final String quality;
    /** ${...} in the locators -> the value seen on this page (one row of a list, e.g. record = TR-2026-00123). */
    final Map<String, String> params;

    ScannedElement(String name, String kind, List<String> locators, String quality) {
        this(name, kind, locators, quality, Map.of());
    }

    ScannedElement(String name, String kind, List<String> locators, String quality, Map<String, String> params) {
        this.name = name;
        this.kind = kind;
        this.locators = locators;
        this.quality = quality;
        this.params = params;
    }

    /** The locator with this page's values in place of ${...}, to find the element now. */
    String resolved(String locator) {
        String out = locator;
        for (Map.Entry<String, String> p : params.entrySet()) {
            out = out.replace("${" + p.getKey() + "}", p.getValue());
        }
        return out;
    }
}
