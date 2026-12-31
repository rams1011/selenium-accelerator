package com.accelerator.discovery.scan;

import java.util.List;
import java.util.Map;

/**
 * One element a scan found: its name (made unique on the page), kind, quality and locators (best first), and the
 * values its ${...} placeholders had on this page. What the page file, the summary and the fingerprints are made of.
 */
public final class ScannedElement {
    public String name;
    public final String kind;
    public final List<String> locators;
    public final String quality;
    /** How each of {@link #locators} was found ("id", "text", "position" ...), for the panel; empty when not known. */
    public final List<String> strategies = new java.util.ArrayList<>();
    /** ${...} in the locators -> the value seen on this page (one row of a list, e.g. record = TR-2026-00123). */
    public final Map<String, String> params;
    /**
     * What the field accepts as the page declares it (required, minLength, maxLength, pattern, min, max, options,
     * readonly), in that order; empty when nothing is declared. Written as the element's {@code rules:}.
     */
    public final Map<String, Object> rules = new java.util.LinkedHashMap<>();
    /** The page file's name of the iframe the element is in ({@code frames:}), null on the page itself. */
    public String frame;
    /** The number of the mark (data-acc-pick) it was scanned for, or the panel's pick it came from; null otherwise. */
    public String pick;
    /** A control of a row, card or list item: one element for every row, found by the row's text. */
    public boolean slot;
    /** Why a person should look at it besides its locator ("no name"), null for nothing. */
    public String review;
    /** For a slot: what its rows are called ("Employment status"), for messages. */
    public String rows;

    public ScannedElement(String name, String kind, List<String> locators, String quality) {
        this(name, kind, locators, quality, Map.of());
    }

    public ScannedElement(String name, String kind, List<String> locators, String quality, Map<String, String> params) {
        this.name = name;
        this.kind = kind;
        this.locators = locators;
        this.quality = quality;
        this.params = params;
    }

    /** The kind as page files write it ({@code kind: file}): the scanner's "file input" is {@code file}. */
    public String kindLabel() {
        String k = "file input".equals(kind) ? "file" : kind;
        return com.accelerator.model.Kind.of(k).map(com.accelerator.model.Kind::label).orElse("other");
    }

    /** Written in the long form ({@code kind:}, {@code locators:}, ...): it has rules or is in a frame. */
    public boolean longForm() {
        return !rules.isEmpty() || frame != null;
    }

    /** The locator with this page's values in place of ${...}, to find the element now. */
    public String resolved(String locator) {
        String out = locator;
        for (Map.Entry<String, String> p : params.entrySet()) {
            out = out.replace("${" + p.getKey() + "}", p.getValue());
        }
        return out;
    }
}
