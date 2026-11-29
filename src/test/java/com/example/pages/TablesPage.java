package com.example.pages;

import com.accelerator.base.BasePage;
import com.accelerator.components.WebTable;
import org.openqa.selenium.By;

public class TablesPage extends BasePage {

    public final WebTable usersTable = new WebTable(By.id("table1"));

    @Override
    protected String path() {
        return "/tables";
    }
}
