package com.accelerator.components;

import com.accelerator.config.ConfigManager;
import com.accelerator.driver.DriverManager;
import io.qameta.allure.Allure;
import org.openqa.selenium.By;
import org.openqa.selenium.WebElement;
import org.openqa.selenium.support.ui.FluentWait;

import java.time.Duration;
import java.util.List;
import java.util.Locale;

/**
 * Short-lived messages: toasts, snackbars, flash messages and live regions. They can disappear within a second or
 * two, so they are polled often.
 * <pre>
 *   String text = Toast.waitFor("Request saved");     // returns the whole message
 * </pre>
 */
public final class Toast {

    public static final By MESSAGES = By.cssSelector("[role=status], [role=alert], [aria-live=polite], [aria-live=assertive], "
            + ".toast, .Toastify__toast, .notification, .snackbar, .mat-mdc-snack-bar-container, .mat-snack-bar-container, "
            + ".ant-message-notice, .ant-notification-notice, .alert, .flash, .MuiSnackbar-root, .MuiAlert-message");

    private Toast() {
    }

    /** Waits for a visible message containing the text (any case) and returns its full text. */
    public static String waitFor(String containing) {
        String[] found = new String[1];
        Allure.step("Message '" + containing + "' appears", () -> found[0] = new FluentWait<>(DriverManager.getDriver())
                .withTimeout(Duration.ofSeconds(ConfigManager.explicitTimeout()))
                .pollingEvery(Duration.ofMillis(100))
                .ignoring(org.openqa.selenium.StaleElementReferenceException.class)
                .withMessage(() -> "no message containing '" + containing + "'; visible messages: " + texts())
                .until(d -> texts().stream()
                        .filter(t -> t.toLowerCase(Locale.ROOT).contains(containing.toLowerCase(Locale.ROOT)))
                        .findFirst().orElse(null)));
        return found[0];
    }

    /** The texts of the messages visible now. */
    public static List<String> texts() {
        try {
            return DriverManager.getDriver().findElements(MESSAGES).stream()
                    .filter(WebElement::isDisplayed)
                    .map(e -> e.getText().trim()).filter(t -> !t.isEmpty()).distinct().toList();
        } catch (org.openqa.selenium.StaleElementReferenceException e) {
            return List.of();
        }
    }
}
