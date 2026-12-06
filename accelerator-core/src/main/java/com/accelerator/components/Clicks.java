package com.accelerator.components;

import com.accelerator.driver.DriverManager;
import org.openqa.selenium.ElementClickInterceptedException;
import org.openqa.selenium.JavascriptExecutor;
import org.openqa.selenium.WebElement;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Clicks inside components: a normal click, or a JavaScript click when an overlay covers the element. */
final class Clicks {

    private static final Logger LOG = LoggerFactory.getLogger(Clicks.class);

    private Clicks() {
    }

    static void click(WebElement el) {
        ((JavascriptExecutor) DriverManager.getDriver()).executeScript("arguments[0].scrollIntoView({block:'center'});", el);
        clickInPlace(el);
    }

    /** Without scrolling first: for virtual lists, where scrolling replaces the element. */
    static void clickInPlace(WebElement el) {
        try {
            el.click();
        } catch (ElementClickInterceptedException e) {
            LOG.warn("Click intercepted by another element, using a JavaScript click: {}", e.getMessage().lines().findFirst().orElse(""));
            ((JavascriptExecutor) DriverManager.getDriver()).executeScript("arguments[0].click();", el);
        }
    }
}
