package com.accelerator.support;

import org.openqa.selenium.WebDriverException;

/** Small text helpers that several packages need. */
public final class Text {

    private Text() {
    }

    /** The first line of a message; "" for null. Selenium puts driver and build details on the lines after it. */
    public static String firstLine(String s) {
        if (s == null) {
            return "";
        }
        int nl = s.indexOf('\n');
        return nl < 0 ? s : s.substring(0, nl);
    }

    /**
     * The first line of what went wrong, e.g. "invalid element state: Failed to execute 'matches' on 'Element' ...",
     * without the script, build info and capabilities Selenium adds to its messages.
     */
    public static String brief(Throwable e) {
        String m = e instanceof WebDriverException w && w.getRawMessage() != null
                ? w.getRawMessage() : e.getMessage();
        String first = m == null ? "" : m.lines().map(String::trim).filter(l -> !l.isEmpty()).findFirst().orElse("");
        return first.isEmpty() ? e.getClass().getSimpleName() : first;
    }
}
