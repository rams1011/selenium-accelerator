package com.example.local;

import com.accelerator.base.BasePage;
import com.accelerator.base.BaseTest;
import com.accelerator.core.FormRules;
import com.accelerator.core.SmartElement;
import com.accelerator.data.DataSource;
import com.accelerator.repository.ObjectRepository;
import io.qameta.allure.Feature;
import org.testng.Assert;
import org.testng.annotations.DataProvider;
import org.testng.annotations.Test;

import java.util.List;
import java.util.Map;

/**
 * Test data from a page file's rules, against signup.html (pages/local-signup.yaml, testdata/local-signup.csv made
 * by {@code accelerator data}). Nickname's pattern is only in the page file, so the page doesn't enforce it.
 */
@Feature("Framework: test data from rules")
public class FormDataBrowserTest extends BaseTest {

    static class SignUpPage extends BasePage {
        @Override
        protected String pageFile() {
            return "Local Signup";
        }

        String signUp() {
            element("Sign up button").click();
            return element("Result").getText();
        }
    }

    private static SmartElement el(String name) {
        return ObjectRepository.element("Local Signup", name, Map.of());
    }

    @Test
    public void validDataSignsUp() {
        SignUpPage page = new SignUpPage().open();
        String result = page.<SignUpPage>fillWithValidData().signUp();
        Assert.assertTrue(result.startsWith("Signed up "), result);
    }

    @Test
    public void theRulesCheckFindsTheRuleThePageDoesNotEnforce() {
        new SignUpPage().open();
        List<String> problems = FormRules.check(ObjectRepository.page("Local Signup"), null, FormDataBrowserTest::el);
        Assert.assertEquals(problems, List.of("'Nickname' accepts '-' (Nickname: pattern [a-z]+)"));

        AssertionError e = Assert.expectThrows(AssertionError.class, () -> new SignUpPage().assertRulesEnforced());
        Assert.assertTrue(e.getMessage().startsWith("Local Signup does not enforce its rules:"), e.getMessage());
        FormRules.assertEnforced(ObjectRepository.page("Local Signup"), "Username", FormDataBrowserTest::el);
    }

    /** One row after another: the suite already runs three browsers in parallel. */
    @DataProvider
    public Object[][] invalidRows() {
        return DataSource.rows("testdata/local-signup.csv").stream()
                .filter(r -> "invalid".equals(r.get("expect")) && !String.valueOf(r.get("rule")).startsWith("Nickname"))
                .map(r -> new Object[]{r.get("key"), r})
                .toArray(Object[][]::new);
    }

    /**
     * Each generated invalid row (columns matched by name, and contact_email by Email's data:) keeps the form from
     * sending, except "too long": the browser cuts typed text at maxlength, so the value sent is within the rule.
     */
    @Test(dataProvider = "invalidRows")
    public void eachInvalidRowIsRejected(Object key, Map<String, Object> row) {
        SignUpPage page = new SignUpPage().open();
        page.fillFrom(row);
        if (String.valueOf(row.get("rule")).contains("maxLength")) {
            Assert.assertEquals(el("Username").getValue().length(), 12, "cut at maxlength");
            return;
        }
        Assert.assertEquals(page.signUp(), "", key + " should not sign up");
    }
}
