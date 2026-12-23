package com.accelerator.model;

import java.util.List;
import java.util.Optional;

/**
 * One named element of a page file. Only {@code locators} is needed; the rest is optional and read by the parts of
 * the accelerator that use it.
 *
 * <pre>
 * Email field:                                  # long form
 *   kind: field
 *   locators: [id=email, name=email]
 *   frame: payment                              # a name from the page's frames:
 *   rules: {required: true, maxLength: 50}
 *   data: email                                 # test data column
 *   waitFor: api /api/orders                    # after acting on it
 *   nth: 0                                      # one of several matches, on purpose
 *   stable: false                               # never stops moving (a spinner): don't wait for it to
 *   engine: standard                            # act first, retry what WebDriver refuses (StandardElement)
 * Pay button: [text=Pay, css=button.pay]        # short forms: a locator or a list of locators
 * </pre>
 *
 * @param name     the name steps and page objects use
 * @param locators primary first, then fallbacks for self-healing; never empty
 * @param kind     what it is, or null if not declared
 * @param frame    name of the iframe (from the page's {@code frames}) it lives in, or null for the page itself
 * @param rules    what a field accepts; {@link Rules#NONE} if nothing is declared
 * @param data     the test data column that fills it, or null
 * @param waitFor  what to wait for after acting on it (e.g. {@code api /api/orders}), or null
 * @param nth      which of several matches is meant (from 0), or null: then a locator matching several is an error
 * @param stable   false: actions don't wait for it to stop moving (spinners, carousels); true: they do even when
 *                 actionability.stable=false; null: as actionability.stable says
 * @param engine   "smart" or "standard": which kind of element acts on it; null: the page's engine:, else element.engine
 */
public record ElementModel(String name, List<String> locators, Kind kind, String frame, Rules rules, String data,
                           String waitFor, Integer nth, Boolean stable, String engine) {

    /** The engines an element can use. */
    public static final java.util.Set<String> ENGINES = java.util.Set.of("smart", "standard");

    public ElementModel {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("element name is empty");
        }
        if (locators == null || locators.isEmpty()) {
            throw new IllegalArgumentException("element '" + name + "' has no locators");
        }
        locators = List.copyOf(locators);
        rules = rules == null ? Rules.NONE : rules;
        if (nth != null && nth < 0) {
            throw new IllegalArgumentException("element '" + name + "': nth is counted from 0, not " + nth);
        }
        if (engine != null && !ENGINES.contains(engine)) {
            throw new IllegalArgumentException("element '" + name + "': engine is smart or standard, not '" + engine + "'");
        }
    }

    /** Without nth, stable and engine. */
    public ElementModel(String name, List<String> locators, Kind kind, String frame, Rules rules, String data,
                        String waitFor) {
        this(name, locators, kind, frame, rules, data, waitFor, null, null, null);
    }

    /** An element with locators only (the short form). */
    public static ElementModel of(String name, List<String> locators) {
        return new ElementModel(name, locators, null, null, Rules.NONE, null, null);
    }

    public Optional<Kind> kindIfKnown() {
        return Optional.ofNullable(kind);
    }

    /** True if nothing but locators is set, so the file can use the short form. */
    public boolean isShortForm() {
        return kind == null && frame == null && rules.isEmpty() && data == null && waitFor == null && nth == null
                && stable == null
                && engine == null;
    }

    /** The same element with other locators (e.g. placeholders filled). */
    public ElementModel withLocators(List<String> other) {
        return new ElementModel(name, other, kind, frame, rules, data, waitFor, nth, stable, engine);
    }
}
