package com.accelerator.bdd.repository;

/**
 * Moved to {@link com.accelerator.locator.LocatorParser}; this name is kept for projects that use it.
 * <p>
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
@Deprecated(since = "1.1")
public final class LocatorParser {

    private LocatorParser() {
    }

    /** See {@link com.accelerator.locator.LocatorParser#isExplicitLocator(String)}. */
    public static boolean isExplicitLocator(String value) {
        return com.accelerator.locator.LocatorParser.isExplicitLocator(value);
    }

    /** See {@link com.accelerator.locator.LocatorParser#parse(String)}. */
    public static org.openqa.selenium.By parse(String raw) {
        return com.accelerator.locator.LocatorParser.parse(raw);
    }
}
