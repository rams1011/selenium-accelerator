package com.accelerator.model;

import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;

/**
 * What an element is, as written in a page file ({@code kind: dropdown}). Tells steps, the data generator and code
 * generation how to use it: type into a field, pick from a dropdown, tick a checkbox, read a message.
 */
public enum Kind {
    FIELD, BUTTON, LINK, DROPDOWN, CHECKBOX, RADIO, FILE, TAB, MENU, TABLE, MESSAGE, HEADING, TEXT, IMAGE, RECORD, OTHER;

    /** As written in page files: {@code dropdown}. */
    public String label() {
        return name().toLowerCase(Locale.ROOT);
    }

    public static Optional<Kind> of(String label) {
        if (label == null) {
            return Optional.empty();
        }
        String l = label.trim().toUpperCase(Locale.ROOT);
        return Arrays.stream(values()).filter(k -> k.name().equals(l)).findFirst();
    }

    /** True for elements that take a value: fields, dropdowns, checkboxes, radio buttons, file inputs. */
    public boolean takesValue() {
        return this == FIELD || this == DROPDOWN || this == CHECKBOX || this == RADIO || this == FILE;
    }
}
