package com.accelerator.discovery.watch;

import com.accelerator.discovery.options.Options;
import org.openqa.selenium.By;
import org.openqa.selenium.JavascriptExecutor;
import org.openqa.selenium.Keys;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.interactions.Actions;
import org.testng.Assert;

import java.util.function.Supplier;

/** The panel of pick and watch in a window of its own, where a test can press its buttons, and the application's window. */
final class PanelWindow implements AutoCloseable {

    final WebDriver d;
    final PickPanel panel;
    final String app;
    /** Done while waiting, besides the panel's own step: a watch's. */
    Runnable also = () -> { };

    private PanelWindow(WebDriver d, PickPanel panel, String app) {
        this.d = d;
        this.panel = panel;
        this.app = app;
    }

    static PanelWindow open(WebDriver d, Options o) throws Exception {
        String app = d.getWindowHandle();
        System.setProperty("generator.panel", "window");
        try {
            return new PanelWindow(d, PickPanel.open(d, o), app);
        } finally {
            System.clearProperty("generator.panel");
        }
    }

    @Override
    public void close() {
        panel.close();
    }

    /** The names in the list, with | between them. */
    String names() {
        return inPanel("return [...document.querySelectorAll('#elements .top input')].map(i => i.value).join('|')");
    }

    String status() {
        return inPanel("return document.getElementById('status').textContent");
    }

    /** How many elements of the list say "Not saved". */
    String notSaved() {
        return inPanel("return String(document.querySelectorAll('#elements .unsaved:not([hidden])').length)");
    }

    void rename(String from, String to) {
        inPanel("const i = [...document.querySelectorAll('#elements .top input')].find(i => i.value === '" + from + "');"
                + "i.value = '" + to + "'; i.dispatchEvent(new Event('input', { bubbles: true }));"
                + "i.dispatchEvent(new Event('change', { bubbles: true })); return ''");
    }

    void press(String id) {
        inPanel("document.getElementById('" + id + "').click(); return ''");
    }

    boolean picking() {
        return inApp("return String(!!window.__accPage && !!__accPage.picker() && __accPage.picker().on())").equals("true");
    }

    void pick() {
        until("the page is read", () -> inApp("return String(!!window.__accPage)").equals("true"));
        press("pick");
        until("picking", this::picking);
    }

    void save(String says) {
        press("download");
        until("saved: " + says, () -> status().contains(says));
    }

    String inApp(String script) {
        synchronized (panel) {
            return String.valueOf(((JavascriptExecutor) d).executeScript(script));
        }
    }

    String inPanel(String script) {
        synchronized (panel) {
            d.switchTo().window(panel.panelWindow());
            try {
                return String.valueOf(((JavascriptExecutor) d).executeScript(script));
            } finally {
                d.switchTo().window(app);
            }
        }
    }

    void click(By by) {
        synchronized (panel) {
            d.findElement(by).click();
        }
    }

    void shortcut(String key) {
        synchronized (panel) {
            new Actions(d).keyDown(Keys.ALT).keyDown(Keys.SHIFT).sendKeys(key).keyUp(Keys.SHIFT).keyUp(Keys.ALT).perform();
        }
    }

    void until(String what, Supplier<Boolean> done) {
        long end = System.currentTimeMillis() + 20_000;
        while (!done.get()) {
            Assert.assertTrue(System.currentTimeMillis() < end, "not in time: " + what + "; the panel says: "
                    + inPanel("return document.body.innerText + ' / ' + [...document.querySelectorAll('#elements .top input')].map(i => i.value)"));
            synchronized (panel) {
                also.run();
                panel.step();
            }
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        }
    }
}
