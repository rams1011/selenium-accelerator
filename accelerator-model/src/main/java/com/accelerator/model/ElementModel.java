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
 */
public record ElementModel(String name, List<String> locators, Kind kind, String frame, Rules rules, String data,
                           String waitFor) {

    public ElementModel {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("element name is empty");
        }
        if (locators == null || locators.isEmpty()) {
            throw new IllegalArgumentException("element '" + name + "' has no locators");
        }
        locators = List.copyOf(locators);
        rules = rules == null ? Rules.NONE : rules;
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
        return kind == null && frame == null && rules.isEmpty() && data == null && waitFor == null;
    }

    /** The same element with other locators (e.g. placeholders filled). */
    public ElementModel withLocators(List<String> other) {
        return new ElementModel(name, other, kind, frame, rules, data, waitFor);
    }
}
