package com.example.pages;

import com.accelerator.base.BasePage;
import com.accelerator.core.SmartElement;
import org.openqa.selenium.support.ui.ExpectedConditions;
import org.openqa.selenium.By;

public class SecureAreaPage extends BasePage {

    private final SmartElement heading = SmartElement.of("Heading", By.cssSelector("div.example h2"));
    private final SmartElement logoutButton = SmartElement.of("Logout button", By.cssSelector("a[href='/logout']"));
    private final SmartElement flash = SmartElement.of("Flash message", By.id("flash"));

    public boolean isLoaded() {
        return logoutButton.isDisplayed(5);
    }

    public String heading() {
        return heading.getText();
    }

    public String flashMessage() {
        return flash.getText();
    }

    public LoginPage logout() {
        // Verifies navigation happened (and re-clicks if the click was swallowed),
        // so the old page's flash message is never read.
        logoutButton.clickAndWait(ExpectedConditions.urlContains("/login"));
        return new LoginPage();
    }
}
