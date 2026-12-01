package com.accelerator.bdd.repository;

import org.openqa.selenium.By;

/**
 * Turns a locator string from a page YAML file (or an inline step argument) into a {@link By}.
 *
 * <pre>
 *   id=username            name=q               css=button.primary
 *   xpath=//button[1]      link=Sign out        partialLink=Sign
 *   class=btn              tag=h1               text=Submit         (exact visible text)
 *   contains=Welcome       (visible text contains)
 *   shadow=app-shell >> user-menu >> button.sign-out   (CSS through shadow roots of web components)
 *   //div[@id='x']         (starts with / or ( -> xpath)
 *   button[type=submit]    (anything else -> css)
 * </pre>
 */
public final class LocatorParser {

    private LocatorParser() {
    }

    /** True if the string uses one of the explicit strategy prefixes (used to allow inline locators in steps). */
    public static boolean isExplicitLocator(String value) {
        int eq = value.indexOf('=');
        if (eq <= 0) {
            return value.startsWith("//") || value.startsWith("(//");
        }
        return switch (value.substring(0, eq).trim().toLowerCase()) {
            case "id", "name", "css", "xpath", "link", "partiallink", "class", "tag", "text", "contains", "shadow" -> true;
            default -> false;
        };
    }

    public static By parse(String raw) {
        String value = raw.trim();
        int eq = value.indexOf('=');
        if (eq > 0) {
            String strategy = value.substring(0, eq).trim().toLowerCase();
            String target = value.substring(eq + 1).trim();
            switch (strategy) {
                case "id":
                    return By.id(target);
                case "name":
                    return By.name(target);
                case "css":
                    return By.cssSelector(target);
                case "xpath":
                    return By.xpath(target);
                case "link":
                    return By.linkText(target);
                case "partiallink":
                    return By.partialLinkText(target);
                case "class":
                    return By.className(target);
                case "tag":
                    return By.tagName(target);
                case "text":
                    // deepest element with exactly this text (so <li><button>X</button></li> gives the button)
                    return By.xpath("//*[normalize-space()=" + xpathLiteral(target)
                            + " and not(*[normalize-space()=" + xpathLiteral(target) + "])]");
                case "shadow":
                    // inside web components: shadow=host >> inner-host >> button
                    return new ShadowBy(target);
                case "contains":
                    return By.xpath("//*[contains(normalize-space(),"
                            + xpathLiteral(target) + ") and not(*[contains(normalize-space()," + xpathLiteral(target) + ")])]");
                default:
                    // not a known prefix, e.g. a css attribute selector "input[name=q]" -> fall through
            }
        }
        if (value.startsWith("/") || value.startsWith("(")) {
            return By.xpath(value);
        }
        return By.cssSelector(value);
    }

    /** Quotes text safely for XPath, including text containing both ' and ". */
    static String xpathLiteral(String s) {
        if (!s.contains("'")) {
            return "'" + s + "'";
        }
        if (!s.contains("\"")) {
            return "\"" + s + "\"";
        }
        return "concat('" + s.replace("'", "',\"'\",'") + "')";
    }
}
