package com.example.tests;

import com.accelerator.base.BaseTest;
import com.accelerator.config.ConfigManager;
import com.accelerator.element.PageElement;
import com.accelerator.element.SmartElement;
import com.example.pages.DropdownPage;
import com.example.pages.TablesPage;
import io.qameta.allure.Description;
import io.qameta.allure.Feature;
import org.openqa.selenium.By;
import org.testng.Assert;
import org.testng.annotations.Test;

import java.util.List;

@Feature("Reusable components")
public class ComponentsTest extends BaseTest {

    @Test(groups = {"regression"})
    @Description("WebTable component: read rows and look up a cell by another column")
    public void webTableLookup() {
        TablesPage page = new TablesPage().open();

        Assert.assertEquals(page.usersTable.rowCount(), 4);
        Assert.assertTrue(page.usersTable.headers().contains("Email"));
        Assert.assertEquals(page.usersTable.cell("Last Name", "Smith", "Email"), "jsmith@gmail.com");
        Assert.assertTrue(page.usersTable.columnValues("Due").contains("$100.00"));
    }

    @Test(groups = {"regression"})
    @Description("Dropdown component: select and read back the selected option")
    public void dropdownSelect() {
        DropdownPage page = new DropdownPage().open();

        Assert.assertEquals(page.dropdown.options(), List.of("Please select an option", "Option 1", "Option 2"));
        page.dropdown.select("Option 2");
        Assert.assertEquals(page.dropdown.selected(), "Option 2");
    }

    @Test(groups = {"regression"})
    @Description("Self-healing: primary locator is broken on purpose, fallback is used and reported")
    public void selfHealingFallbackLocator() {
        driver().get(ConfigManager.baseUrl() + "/login");
        PageElement user = SmartElement.of("Username (broken primary)",
                By.id("user-name-renamed"),        // simulates a locator broken by a UI change
                By.cssSelector("input[name='username']"));

        user.fill("healed");

        Assert.assertEquals(user.value(), "healed");
        Assert.assertTrue(com.accelerator.healing.HealingReport.events().stream().anyMatch(e ->
                e.element().equals("Username (broken primary)") && "fallback".equals(e.method())), "the fallback is reported");
    }
}
