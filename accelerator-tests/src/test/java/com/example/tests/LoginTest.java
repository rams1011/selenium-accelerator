package com.example.tests;

import com.accelerator.base.BaseTest;
import com.accelerator.data.DataProviders;
import com.accelerator.data.TestData;
import com.example.pages.LoginPage;
import com.example.pages.SecureAreaPage;
import io.qameta.allure.Description;
import io.qameta.allure.Feature;
import org.testng.Assert;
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

    // ---------------------------------------------------------------- data-driven

    /** JSON: a single Map parameter gets the whole row. */
    @Test(dataProvider = "testData", dataProviderClass = DataProviders.class, groups = {"regression"})
    @TestData("testdata/invalid-logins.json")
    @Description("Invalid credentials show the right error (JSON rows as maps)")
    public void invalidLoginShowsError(Map<String, Object> row) {
        LoginPage login = new LoginPage().<LoginPage>open()
                .attemptLogin((String) row.get("username"), (String) row.get("password"));

        Assert.assertTrue(login.flashMessage().contains((String) row.get("expectedError")),
                "Unexpected message: " + login.flashMessage());
    }

    /** CSV: columns go to the parameters in order (extra columns are ignored); run=no rows are skipped. */
    @Test(dataProvider = "testData", dataProviderClass = DataProviders.class, groups = {"regression"})
    @TestData(value = "testdata/logins.csv", where = "run=yes")
    @Description("Invalid credentials show the right error (CSV columns as parameters)")
    public void invalidLoginFromCsv(String caseName, String username, String password, String expectedError) {
        LoginPage login = new LoginPage().<LoginPage>open().attemptLogin(username, password);
        Assert.assertTrue(login.flashMessage().contains(expectedError),
                caseName + ": unexpected message: " + login.flashMessage());
    }

    /** A row of the Excel sheets below, filled by column name. */
    public record LoginCase(String username, String password, String expectedError) {
    }

    /** Excel: one sheet per data set; a single record parameter is filled from the columns by name. */
    @Test(dataProvider = "testData", dataProviderClass = DataProviders.class, groups = {"regression"})
    @TestData("testdata/logins.xlsx#Invalid")
    @Description("Invalid credentials show the right error (Excel rows as records)")
    public void invalidLoginFromExcel(LoginCase login) {
        LoginPage page = new LoginPage().<LoginPage>open().attemptLogin(login.username(), login.password());
        Assert.assertTrue(page.flashMessage().contains(login.expectedError()),
                "Unexpected message: " + page.flashMessage());
    }
}
