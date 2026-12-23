package com.accelerator.model;

import java.util.List;

/**
 * When a page is ready to use, beyond the accelerator's general waits: elements that must be visible and elements
 * (spinners, overlays) that must be gone. Each entry is an element name of the page or a locator.
 */
public record Ready(List<String> visible, List<String> gone) {

    public static final Ready NONE = new Ready(List.of(), List.of());

    public Ready {
        visible = visible == null ? List.of() : List.copyOf(visible);
        gone = gone == null ? List.of() : List.copyOf(gone);
    }

    public boolean isEmpty() {
        return visible.isEmpty() && gone.isEmpty();
    }
}
