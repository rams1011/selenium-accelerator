package com.example.tests;

import com.accelerator.base.BaseTest;
import com.accelerator.utils.TestDataReader;
import com.example.pages.LoginPage;
import com.example.pages.SecureAreaPage;
import io.qameta.allure.Description;
import io.qameta.allure.Feature;
import org.testng.Assert;
import org.testng.annotations.DataProvider;
import org.testng.annotations.Test;

import java.util.Map;

@Feature("Login")
public class LoginTest extends BaseTest {

    @Test(groups = {"smoke"})
    @Description("Valid user can log in and log out")
    public void validLoginAndLogout() {
        SecureAreaPage secure = new LoginPage().<LoginPage>open()
                .loginAs("tomsmith", "SuperSecretPassword!");

        Assert.assertTrue(secure.isLoaded(), "Secure area should be shown");
        Assert.assertEquals(secure.heading(), "Secure Area");
        Assert.assertTrue(secure.flashMessage().contains("You logged into a secure area!"));

        LoginPage login = secure.logout();
        Assert.assertTrue(login.flashMessage().contains("You logged out of the secure area!"));
    }

    @DataProvider(name = "invalidLogins", parallel = true)
    public Object[][] invalidLogins() {
        return TestDataReader.asDataProvider("testdata/invalid-logins.json");
    }

    @Test(dataProvider = "invalidLogins", groups = {"regression"})
    @Description("Invalid credentials show the right error (data-driven from JSON)")
    public void invalidLoginShowsError(Map<String, Object> row) {
        LoginPage login = new LoginPage().<LoginPage>open()
                .attemptLogin((String) row.get("username"), (String) row.get("password"));

        Assert.assertTrue(login.flashMessage().contains((String) row.get("expectedError")),
                "Unexpected message: " + login.flashMessage());
    }
}
