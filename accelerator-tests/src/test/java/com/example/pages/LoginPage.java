package com.example.pages;

import com.accelerator.base.BasePage;
import com.accelerator.element.PageElement;
import com.accelerator.element.SmartElement;
import com.accelerator.element.Waits;
import io.qameta.allure.Step;
import org.openqa.selenium.By;

public class LoginPage extends BasePage {

    private final PageElement username = SmartElement.of("Username", By.id("username"));
    private final PageElement password = SmartElement.of("Password", By.id("password"));
    private final PageElement loginButton = SmartElement.of("Login button",
            By.cssSelector("button[type='submit']"),
            By.xpath("//button[contains(.,'Login')]"));
    private final PageElement flash = SmartElement.of("Flash message", By.id("flash"));

    @Override
    protected String path() {
        return "/login";
    }

    @Step("Log in as {user}")
    public SecureAreaPage loginAs(String user, String pass) {
        attemptLogin(user, pass);
        Waits.urlContains("/secure");
        Waits.pageReady();
        return new SecureAreaPage();
    }

    @Step("Attempt login as {user}")
    public LoginPage attemptLogin(String user, String pass) {
        username.fill(user);
        password.fillSecret(pass);
        loginButton.click();
        return this;
    }

    public String flashMessage() {
        return flash.text();
    }
}
