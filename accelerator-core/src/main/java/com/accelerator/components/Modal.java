package com.accelerator.components;

import com.accelerator.config.ConfigManager;
import com.accelerator.driver.DriverManager;
import com.accelerator.element.Waits;
import io.qameta.allure.Allure;
import org.openqa.selenium.By;
import org.openqa.selenium.Keys;
import org.openqa.selenium.WebElement;
import org.openqa.selenium.interactions.Actions;

import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * The dialog that is open now: {@code [role=dialog]}, {@code [role=alertdialog]}, {@code <dialog open>} or the
 * usual library classes, whichever is visible (the last one if several are stacked).
 * <pre>
 *   Modal dialog = Modal.current();
 *   Assert.assertEquals(dialog.title(), "Delete request?");
 *   dialog.click("Delete");
 *   Modal.waitUntilClosed();
 * </pre>
 */
public final class Modal {

    public static final By DIALOGS = By.cssSelector("[role=dialog], [role=alertdialog], dialog[open], [aria-modal=true], "
            + ".modal.show, .modal.in, .MuiDialog-paper, .ant-modal, .mat-mdc-dialog-container, .mat-dialog-container");

    private final WebElement root;

    private Modal(WebElement root) {
        this.root = root;
    }

    /** Waits for a dialog to be open and returns the top one. */
    public static Modal current() {
        WebElement top = Waits.until(d -> {
            List<WebElement> open = d.findElements(DIALOGS).stream().filter(WebElement::isDisplayed).toList();
            return open.isEmpty() ? null : open.get(open.size() - 1);
        });
        return new Modal(top);
    }

    public static boolean isOpen() {
        return DriverManager.getDriver().findElements(DIALOGS).stream().anyMatch(WebElement::isDisplayed);
    }

    public static void waitUntilClosed() {
        Waits.until(d -> d.findElements(DIALOGS).stream().noneMatch(WebElement::isDisplayed));
    }

    /** The dialog's title: aria-labelledby, aria-label, or its first heading. */
    public String title() {
        String labelledBy = root.getDomAttribute("aria-labelledby");
        if (labelledBy != null && !labelledBy.isBlank()) {
            List<WebElement> t = DriverManager.getDriver().findElements(By.id(labelledBy.split("\\s+")[0]));
            if (!t.isEmpty()) {
                return t.get(0).getText().trim();
            }
        }
        String label = root.getDomAttribute("aria-label");
        if (label != null && !label.isBlank()) {
            return label.trim();
        }
        return root.findElements(By.cssSelector("h1, h2, h3, h4, .modal-title, [class*=title]")).stream()
                .filter(WebElement::isDisplayed).findFirst().map(e -> e.getText().trim()).orElse("");
    }

    public String text() {
        return root.getText().trim();
    }

    /** Clicks the button or link in the dialog whose text (or aria-label) is {@code label}. */
    public void click(String label) {
        Allure.step("Click '" + label + "' in the dialog", () -> com.accelerator.element.Actionability.click(button(label)
                .orElseThrow(() -> new org.openqa.selenium.NoSuchElementException("No '" + label + "' in the dialog: " + text())),
                "'" + label + "' in the dialog"));
    }

    /** Something inside the dialog. */
    public WebElement find(By by) {
        return root.findElement(by);
    }

    /** Closes it with its close button (x, Close, Cancel), or Escape if it has none. Waits until it is gone. */
    public void close() {
        Allure.step("Close the dialog", () -> {
            Optional<WebElement> x = root.findElements(By.cssSelector("[aria-label*=close i], .close, .btn-close, "
                    + "[data-dismiss=modal], [data-bs-dismiss=modal], .modal-close")).stream().filter(WebElement::isDisplayed).findFirst();
            Optional<WebElement> b = x.or(() -> button("Close")).or(() -> button("Cancel"));
            if (b.isPresent()) {
                com.accelerator.element.Actionability.click(b.get(), "the dialog's close button");
            } else {
                new Actions(DriverManager.getDriver()).sendKeys(Keys.ESCAPE).perform();
            }
            Waits.until(d -> {
                try {
                    return !root.isDisplayed();
                } catch (org.openqa.selenium.StaleElementReferenceException e) {
                    return true;
                }
            }, ConfigManager.explicitTimeout());
        });
    }

    private Optional<WebElement> button(String label) {
        String l = label.trim().toLowerCase(Locale.ROOT);
        return root.findElements(By.cssSelector("button, a, [role=button], input[type=submit], input[type=button]"))
                .stream().filter(WebElement::isDisplayed)
                .filter(e -> e.getText().trim().equalsIgnoreCase(l)
                        || l.equalsIgnoreCase(String.valueOf(e.getDomAttribute("aria-label")).trim())
                        || l.equalsIgnoreCase(String.valueOf(e.getDomProperty("value")).trim()))
                .findFirst();
    }
}
