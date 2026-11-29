package com.accelerator.base;

import com.accelerator.config.ConfigManager;
import com.accelerator.core.Waits;
import com.accelerator.driver.DriverManager;
import io.qameta.allure.Allure;
import org.openqa.selenium.JavascriptExecutor;
import org.openqa.selenium.WebDriver;

/**
 * Parent of every page object. Gives navigation, page-ready waits and window/frame helpers
 * so page classes only declare elements and business actions.
 */
public abstract class BasePage {

    protected WebDriver driver() {
        return DriverManager.getDriver();
    }

    /** Relative path appended to base.url, e.g. "/login". Override in pages that can be opened directly. */
    protected String path() {
        return "";
    }

    @SuppressWarnings("unchecked")
    public <T extends BasePage> T open() {
        String url = ConfigManager.baseUrl() + path();
        Allure.step("Open " + url, () -> driver().get(url));
        Waits.pageReady();
        return (T) this;
    }

    public String title() {
        return driver().getTitle();
    }

    public String currentUrl() {
        return driver().getCurrentUrl();
    }

    public void refresh() {
        driver().navigate().refresh();
        Waits.pageReady();
    }

    public void switchToFrame(String nameOrId) {
        driver().switchTo().frame(nameOrId);
    }

    public void switchToDefaultContent() {
        driver().switchTo().defaultContent();
    }

    /** Switches to the most recently opened window/tab. */
    public void switchToNewWindow() {
        String current = driver().getWindowHandle();
        Waits.until(d -> d.getWindowHandles().size() > 1);
        driver().getWindowHandles().stream()
                .filter(h -> !h.equals(current))
                .reduce((first, second) -> second)
                .ifPresent(h -> driver().switchTo().window(h));
    }

    public String acceptAlert() {
        var alert = Waits.until(org.openqa.selenium.support.ui.ExpectedConditions.alertIsPresent());
        String text = alert.getText();
        alert.accept();
        return text;
    }

    protected Object js(String script, Object... args) {
        return ((JavascriptExecutor) driver()).executeScript(script, args);
    }
}
