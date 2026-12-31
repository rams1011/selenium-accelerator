package com.example.pages;

import com.accelerator.base.BasePage;
import com.accelerator.element.PageElement;
import com.accelerator.element.SmartElement;
import org.openqa.selenium.support.ui.ExpectedConditions;
import org.openqa.selenium.By;

public class SecureAreaPage extends BasePage {

    private final PageElement heading = SmartElement.of("Heading", By.cssSelector("div.example h2"));
    private final PageElement logoutButton = SmartElement.of("Logout button", By.cssSelector("a[href='/logout']"));
    private final PageElement flash = SmartElement.of("Flash message", By.id("flash"));

    public boolean isLoaded() {
        return logoutButton.becomesVisible(5);
    }

    public String heading() {
        return heading.text();
    }

    public String flashMessage() {
        return flash.text();
    }

    public LoginPage logout() {
        // Waits for the navigation, so the old page's flash message is never read.
        logoutButton.click().thenWait(ExpectedConditions.urlContains("/login"));
        return new LoginPage();
    }
}
