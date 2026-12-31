package com.accelerator.components;

import com.accelerator.element.Waits;
import org.openqa.selenium.By;
import org.openqa.selenium.WebElement;
import org.openqa.selenium.support.ui.Select;

import java.util.List;

/**
 * One API for both native &lt;select&gt; and custom (div/li based) dropdowns.
 * For custom dropdowns pass the trigger locator and an option locator template
 * where "%s" is replaced by the visible text, e.g. "//li[normalize-space()='%s']".
 */
public class Dropdown {

    private final By trigger;
    private final String customOptionXpath;

    /** Native &lt;select&gt;. */
    public Dropdown(By select) {
        this(select, null);
    }

    /** Custom dropdown. */
    public Dropdown(By trigger, String customOptionXpath) {
        this.trigger = trigger;
        this.customOptionXpath = customOptionXpath;
    }

    public void select(String visibleText) {
        WebElement el = Waits.clickable(trigger);
        if (isNative(el)) {
            new Select(el).selectByVisibleText(visibleText);
        } else {
            el.click();
            Waits.clickable(By.xpath(String.format(customOptionXpath, visibleText))).click();
        }
    }

    public String selected() {
        WebElement el = Waits.visible(trigger);
        return isNative(el) ? new Select(el).getFirstSelectedOption().getText().trim() : el.getText().trim();
    }

    /** Options of a native select. */
    public List<String> options() {
        WebElement el = Waits.visible(trigger);
        if (!isNative(el)) {
            throw new UnsupportedOperationException("options() is only supported for native <select>");
        }
        return new Select(el).getOptions().stream().map(o -> o.getText().trim()).toList();
    }

    private boolean isNative(WebElement el) {
        return customOptionXpath == null || "select".equalsIgnoreCase(el.getTagName());
    }
}
