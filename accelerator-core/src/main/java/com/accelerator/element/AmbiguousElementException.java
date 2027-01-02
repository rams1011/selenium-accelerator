package com.accelerator.element;

/**
 * A locator matched several elements, so it is unclear which one is meant. Thrown at once (not retried): fix the
 * locator, or say which match is meant with {@code nth:} in the page file or {@link PageElement#nth(int)}.
 */
public class AmbiguousElementException extends RuntimeException {

    private final int count;

    public AmbiguousElementException(String message, int count) {
        super(message);
        this.count = count;
    }

    /** How many elements the locator matched. */
    public int count() {
        return count;
    }
}
