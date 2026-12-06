package com.accelerator.locator;

import com.accelerator.model.Locator;
import org.openqa.selenium.By;

/**
 * Turns a locator string from a page file (or an inline step argument) into a {@link By}, through the engine-neutral
 * grammar of {@link Locator}: every form becomes CSS, XPath or a CSS chain through shadow roots, which Selenium sends
 * to the browser as is. The returned By prints as written ({@code id=username}), so logs and reports show the page
 * file's locator.
 *
 * <pre>
 *   id=username            name=q               css=button.primary
 *   xpath=//button[1]      link=Sign out        partialLink=Sign
 *   class=btn              tag=h1               text=Submit         (exact visible text)
 *   contains=Welcome       role=button[name='Pay']
 *   shadow=app-shell >> user-menu >> button.sign-out
 *   //div[@id='x']         (starts with / or ( -> xpath)
 *   button[type=submit]    (anything else -> css)
 * </pre>
 */
public final class LocatorParser {

    private LocatorParser() {
    }

    /** True if the string uses one of the explicit strategy prefixes (used to allow inline locators in steps). */
    public static boolean isExplicitLocator(String value) {
        return Locator.isExplicit(value);
    }

    public static By parse(String raw) {
        return toBy(Locator.parse(raw));
    }

    public static By toBy(Locator locator) {
        Locator.Compiled c = locator.compile();
        By by = switch (c.kind()) {
            case CSS -> By.cssSelector(c.expression());
            case XPATH -> By.xpath(c.expression());
            case SHADOW -> new ShadowBy(c.shadowPath());
        };
        return LocatorBy.of(locator, by);
    }

    /** Quotes text safely for XPath, including text containing both ' and ". */
    static String xpathLiteral(String s) {
        return Locator.xpathLiteral(s);
    }
}
