package com.accelerator.model;

import java.util.Locale;
import java.util.Set;

/**
 * What to wait for after acting on an element, as an element's {@code waitFor:} says:
 * <pre>
 *   waitFor: api /api/orders           a request whose url contains /api/orders, started by the action, has finished
 *   waitFor: api POST /api/orders      the same, for that method only
 *   waitFor: visible Saved message     an element of the page (or a locator) is visible
 *   waitFor: gone css=.spinner         an element (or a locator) is gone
 *   waitFor: url /orders/{id}          the browser is on that url (a pattern takes any value where {id} is)
 *   waitFor: Saved message             the same as "visible Saved message"
 * </pre>
 *
 * @param type   what is waited for
 * @param method with {@link Type#API}: the HTTP method, upper case, or null for any
 * @param target the url text (API, URL), or the element name or locator (VISIBLE, GONE)
 */
public record WaitFor(Type type, String method, String target) {

    public enum Type { API, VISIBLE, GONE, URL }

    private static final Set<String> METHODS = Set.of("GET", "POST", "PUT", "PATCH", "DELETE", "HEAD", "OPTIONS");

    /** Reads a {@code waitFor:} value. Throws IllegalArgumentException saying what is wrong. */
    public static WaitFor parse(String text) {
        if (text == null || text.isBlank()) {
            throw new IllegalArgumentException("waitFor is empty");
        }
        String t = text.trim();
        int space = t.indexOf(' ');
        String word = (space < 0 ? t : t.substring(0, space)).toLowerCase(Locale.ROOT);
        String rest = space < 0 ? "" : t.substring(space + 1).trim();
        switch (word) {
            case "api" -> {
                String method = null;
                int s = rest.indexOf(' ');
                String first = s < 0 ? rest : rest.substring(0, s);
                if (METHODS.contains(first.toUpperCase(Locale.ROOT))) {
                    method = first.toUpperCase(Locale.ROOT);
                    rest = s < 0 ? "" : rest.substring(s + 1).trim();
                }
                if (rest.isEmpty()) {
                    throw new IllegalArgumentException("waitFor: api needs part of the request's url, e.g. 'api /api/orders'");
                }
                return new WaitFor(Type.API, method, rest);
            }
            case "visible", "gone" -> {
                if (rest.isEmpty()) {
                    throw new IllegalArgumentException("waitFor: " + word + " needs an element name or a locator, e.g. '"
                            + word + " css=.spinner'");
                }
                return new WaitFor(word.equals("visible") ? Type.VISIBLE : Type.GONE, null, rest);
            }
            case "url" -> {
                if (rest.isEmpty()) {
                    throw new IllegalArgumentException("waitFor: url needs the url, e.g. 'url /orders/{id}'");
                }
                return new WaitFor(Type.URL, null, rest);
            }
            default -> {
                return new WaitFor(Type.VISIBLE, null, t);   // an element name or a locator
            }
        }
    }

    /** As written: "api POST /api/orders", "gone css=.spinner". */
    @Override
    public String toString() {
        return type.name().toLowerCase(Locale.ROOT) + (method == null ? "" : " " + method) + " " + target;
    }
}
