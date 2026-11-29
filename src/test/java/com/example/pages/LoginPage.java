package com.example.pages;

import com.accelerator.base.BasePage;
import com.accelerator.core.SmartElement;
import com.accelerator.core.Waits;
import io.qameta.allure.Step;
import org.openqa.selenium.By;

public class LoginPage extends BasePage {

    private final SmartElement username = SmartElement.of("Username", By.id("username"));
    private final SmartElement password = SmartElement.of("Password", By.id("password"));
    private final SmartElement loginButton = SmartElement.of("Login button",
            By.cssSelector("button[type='submit']"),
            By.xpath("//button[contains(.,'Login')]"));
    private final SmartElement flash = SmartElement.of("Flash message", By.id("flash"));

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
        username.type(user);
        password.typeSecret(pass);
        loginButton.click();
        return this;
    }

    public String flashMessage() {
        return flash.getText();
    }
}
