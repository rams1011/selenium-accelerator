package com.accelerator.model;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * One locator from a page file or a step, in the accelerator's engine-neutral grammar.
 *
 * <pre>
 *   id=username            name=q               css=button.primary
 *   xpath=//button[1]      link=Sign out        partialLink=Sign
 *   class=btn primary      tag=h1               text=Submit          (exact visible text)
 *   contains=Welcome       (visible text contains)
 *   role=button[name='Pay']                    (ARIA role, explicit or implied by the HTML element, + accessible name)
 *   shadow=app-shell >> user-menu >> button.sign-out   (CSS through open shadow roots)
 *   //div[@id='x']         (starts with / or ( -> xpath)
 *   button[type=submit]    (anything else -> css)
 * </pre>
 *
 * <p>Every form {@link #compile() compiles} to plain CSS, plain XPath 1.0 or a chain of CSS selectors through
 * shadow roots. Those are exactly what the browser's own {@code querySelectorAll} and {@code document.evaluate}
 * run, and what Selenium's {@code By.cssSelector} / {@code By.xpath} send to the browser, so a locator checked in
 * any engine (Selenium, Playwright, a plain script) finds the same elements in every engine. Keep it that way:
 * never add a prefix that needs an engine-specific selector language.
 *
 * <p>{@code ${name}} placeholders are left as they are; fill them before compiling.
 */
public record Locator(Strategy strategy, String value) {

    public enum Strategy {
        ID("id"), NAME("name"), CSS("css"), XPATH("xpath"), TEXT("text"), CONTAINS("contains"), LINK("link"),
        PARTIAL_LINK("partialLink"), CLASS("class"), TAG("tag"), ROLE("role"), SHADOW("shadow");

        private final String prefix;

        Strategy(String prefix) {
            this.prefix = prefix;
        }

        /** The prefix as written in page files: {@code partialLink}. */
        public String prefix() {
            return prefix;
        }

        /** The strategy for a prefix, any case ({@code partiallink=} works too). */
        public static Optional<Strategy> ofPrefix(String prefix) {
            String p = prefix.trim().toLowerCase(Locale.ROOT);
            return Arrays.stream(values()).filter(s -> s.prefix.toLowerCase(Locale.ROOT).equals(p)).findFirst();
        }
    }

    /** What a locator compiles to: one CSS selector, one XPath, or CSS selectors through shadow roots, host first. */
    public record Compiled(Kind kind, String expression, List<String> shadowPath) {
        public enum Kind { CSS, XPATH, SHADOW }

        static Compiled css(String css) {
            return new Compiled(Kind.CSS, css, List.of());
        }

        static Compiled xpath(String xpath) {
            return new Compiled(Kind.XPATH, xpath, List.of());
        }
    }

    public Locator {
        if (strategy == null) {
            throw new IllegalArgumentException("locator strategy is missing");
        }
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("empty locator" + (strategy == Strategy.CSS ? "" : ": " + strategy.prefix() + "="));
        }
    }

    /** Reads a locator string. Unknown prefixes are not prefixes: {@code input[name=q]} is CSS. */
    public static Locator parse(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("empty locator");
        }
        String value = raw.trim();
        int eq = value.indexOf('=');
        if (eq > 0) {
            Optional<Strategy> s = Strategy.ofPrefix(value.substring(0, eq));
            if (s.isPresent()) {
                return new Locator(s.get(), value.substring(eq + 1).trim());
            }
        }
        if (value.startsWith("/") || value.startsWith("(")) {
            return new Locator(Strategy.XPATH, value);
        }
        return new Locator(Strategy.CSS, value);
    }

    /** True if the string starts with a known prefix or is an XPath, so steps can tell a locator from a name. */
    public static boolean isExplicit(String value) {
        if (value == null) {
            return false;
        }
        String v = value.trim();
        int eq = v.indexOf('=');
        if (eq > 0 && Strategy.ofPrefix(v.substring(0, eq)).isPresent()) {
            return true;
        }
        return v.startsWith("//") || v.startsWith("(//");
    }

    /** Compiles to CSS, XPath or a shadow chain; see the class comment. */
    public Compiled compile() {
        String v = value;
        return switch (strategy) {
            case ID -> Compiled.css("*[id=" + cssString(v) + "]");
            case NAME -> Compiled.css("*[name=" + cssString(v) + "]");
            case CSS -> Compiled.css(v);
            case XPATH -> Compiled.xpath(v);
            case CLASS -> Compiled.css(classes(v));
            case TAG -> {
                if (!v.matches("[A-Za-z][\\w-]*")) {
                    throw new IllegalArgumentException("tag= needs an element name, not: " + v);
                }
                yield Compiled.css(v.toLowerCase(Locale.ROOT));
            }
            // deepest element with exactly this text (so <li><button>X</button></li> gives the button)
            case TEXT -> Compiled.xpath("//*[normalize-space()=" + xpathLiteral(v)
                    + " and not(*[normalize-space()=" + xpathLiteral(v) + "])]");
            case CONTAINS -> Compiled.xpath("//*[contains(normalize-space()," + xpathLiteral(v)
                    + ") and not(*[contains(normalize-space()," + xpathLiteral(v) + ")])]");
            case LINK -> Compiled.xpath("//a[normalize-space()=" + xpathLiteral(v) + "]");
            case PARTIAL_LINK -> Compiled.xpath("//a[contains(normalize-space()," + xpathLiteral(v) + ")]");
            case ROLE -> Compiled.xpath(Roles.xpath(v));
            case SHADOW -> {
                List<String> path = Arrays.stream(v.split(">>")).map(String::trim).toList();
                if (path.size() < 2 || path.stream().anyMatch(String::isEmpty)) {
                    throw new IllegalArgumentException("shadow= needs host >> selector, e.g. shadow=app-shell >> button.save: " + v);
                }
                yield new Compiled(Compiled.Kind.SHADOW, v, path);
            }
        };
    }

    /** As written in a page file: {@code id=username}. CSS and XPath keep their prefix so they can't be misread. */
    @Override
    public String toString() {
        return strategy.prefix() + "=" + value;
    }

    private static final Pattern PLACEHOLDER = Pattern.compile("\\$\\{[^}]*}");

    /** True if the locator still has {@code ${...}} placeholders to fill. */
    public boolean hasPlaceholders() {
        return PLACEHOLDER.matcher(value).find();
    }

    /** Quotes text safely for XPath 1.0, including text containing both ' and ". */
    public static String xpathLiteral(String s) {
        if (!s.contains("'")) {
            return "'" + s + "'";
        }
        if (!s.contains("\"")) {
            return "\"" + s + "\"";
        }
        StringBuilder out = new StringBuilder("concat(");
        String[] parts = s.split("'", -1);
        for (int i = 0; i < parts.length; i++) {
            if (i > 0) {
                out.append(",\"'\",");
            }
            out.append('\'').append(parts[i]).append('\'');
        }
        return out.append(')').toString();
    }

    /** A CSS string in double quotes, with quotes, backslashes and line breaks escaped. */
    public static String cssString(String s) {
        StringBuilder out = new StringBuilder("\"");
        for (char c : s.toCharArray()) {
            switch (c) {
                case '"', '\\' -> out.append('\\').append(c);
                case '\n' -> out.append("\\a ");
                case '\r' -> out.append("\\d ");
                default -> out.append(c);
            }
        }
        return out.append('"').toString();
    }

    /** A CSS identifier, escaped as CSS.escape() does for the characters page files use. */
    public static String cssIdent(String s) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            boolean plain = Character.isLetterOrDigit(c) && c < 0x80 || c == '-' || c == '_' || c >= 0x80;
            if (i == 0 && Character.isDigit(c) || i == 1 && Character.isDigit(c) && s.charAt(0) == '-') {
                out.append('\\').append(Integer.toHexString(c)).append(' ');
            } else if (plain) {
                out.append(c);
            } else {
                out.append('\\').append(c);
            }
        }
        return out.toString();
    }

    private static final Pattern WS = Pattern.compile("\\s+");

    private static String classes(String v) {
        StringBuilder css = new StringBuilder();
        for (String c : WS.split(v.trim().replaceFirst("^\\.", ""))) {
            css.append('.').append(c.startsWith(".") ? cssIdent(c.substring(1)) : cssIdent(c));
        }
        return css.toString();
    }

    /** ARIA roles, explicit ({@code role="button"}) or implied by the element ({@code <button>}), plus a name. */
    static final class Roles {

        private static final Pattern ROLE = Pattern.compile(
                "^([a-z]+)\\s*(?:\\[\\s*name\\s*=\\s*(?:'((?:[^'\\\\]|\\\\.)*)'|\"((?:[^\"\\\\]|\\\\.)*)\"|([^\\]]*?))\\s*])?$");

        private static final java.util.Map<String, String> IMPLICIT = java.util.Map.ofEntries(
                java.util.Map.entry("button", "self::button or self::summary or self::input[@type='button' or @type='submit'"
                        + " or @type='reset' or @type='image']"),
                java.util.Map.entry("link", "self::a[@href] or self::area[@href]"),
                java.util.Map.entry("textbox", "self::textarea or self::input[not(@type) or @type='' or @type='text'"
                        + " or @type='email' or @type='tel' or @type='url']"),
                java.util.Map.entry("searchbox", "self::input[@type='search']"),
                java.util.Map.entry("checkbox", "self::input[@type='checkbox']"),
                java.util.Map.entry("radio", "self::input[@type='radio']"),
                java.util.Map.entry("combobox", "self::select[not(@multiple) and (not(@size) or @size<=1)]"
                        + " or self::input[@list]"),
                java.util.Map.entry("listbox", "self::select[@multiple or @size>1] or self::datalist"),
                java.util.Map.entry("option", "self::option"),
                java.util.Map.entry("spinbutton", "self::input[@type='number']"),
                java.util.Map.entry("slider", "self::input[@type='range']"),
                java.util.Map.entry("heading", "self::h1 or self::h2 or self::h3 or self::h4 or self::h5 or self::h6"),
                java.util.Map.entry("img", "self::img[not(@alt='')]"),
                java.util.Map.entry("table", "self::table"),
                java.util.Map.entry("row", "self::tr"),
                java.util.Map.entry("cell", "self::td"),
                java.util.Map.entry("columnheader", "self::th"),
                java.util.Map.entry("list", "self::ul or self::ol or self::menu"),
                java.util.Map.entry("listitem", "self::li"),
                java.util.Map.entry("navigation", "self::nav"),
                java.util.Map.entry("main", "self::main"),
                java.util.Map.entry("banner", "self::header[not(ancestor::article or ancestor::aside or ancestor::main"
                        + " or ancestor::nav or ancestor::section)]"),
                java.util.Map.entry("contentinfo", "self::footer[not(ancestor::article or ancestor::aside or ancestor::main"
                        + " or ancestor::nav or ancestor::section)]"),
                java.util.Map.entry("complementary", "self::aside"),
                java.util.Map.entry("article", "self::article"),
                java.util.Map.entry("dialog", "self::dialog"),
                java.util.Map.entry("form", "self::form"),
                java.util.Map.entry("region", "self::section[@aria-label or @aria-labelledby]"),
                java.util.Map.entry("progressbar", "self::progress"),
                java.util.Map.entry("group", "self::fieldset or self::details"));

        private Roles() {
        }

        /** The roles this grammar knows the HTML equivalents of; any other role matches role="..." only. */
        static java.util.Set<String> implicitRoles() {
            return IMPLICIT.keySet();
        }

        static String xpath(String value) {
            Matcher m = ROLE.matcher(value.trim());
            if (!m.matches()) {
                throw new IllegalArgumentException("role= needs a role and an optional name, e.g. role=button[name='Pay']: " + value);
            }
            String role = m.group(1);
            String name = m.group(2) != null ? unescape(m.group(2)) : m.group(3) != null ? unescape(m.group(3))
                    : m.group(4) != null && !m.group(4).isBlank() ? m.group(4).trim() : null;
            String implicit = IMPLICIT.get(role);
            String roleTest = "@role=" + xpathLiteral(role)
                    + (implicit == null ? "" : " or (not(@role) and (" + implicit + "))");
            if (name == null) {
                return "//*[" + roleTest + "]";
            }
            String n = xpathLiteral(name);
            // the accessible name, as far as XPath can compute it: aria-label, aria-labelledby (one id),
            // a <label for>, a wrapping <label>, the element's text, value, alt, title or placeholder
            String nameTest = "normalize-space(@aria-label)=" + n
                    + " or @aria-labelledby=//*[normalize-space()=" + n + "]/@id"
                    + " or (@id and @id=//label[normalize-space()=" + n + "]/@for)"
                    + " or ancestor::label[1][normalize-space()=" + n + "]"
                    + " or (not(@aria-label) and normalize-space()=" + n + ")"
                    + " or normalize-space(@value)=" + n
                    + " or normalize-space(@alt)=" + n
                    + " or normalize-space(@title)=" + n
                    + " or normalize-space(@placeholder)=" + n;
            return "//*[(" + roleTest + ") and (" + nameTest + ")]";
        }

        private static String unescape(String s) {
            return s.replaceAll("\\\\(.)", "$1");
        }
    }
}
