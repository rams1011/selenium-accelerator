package com.example.pages;

import com.accelerator.base.BasePage;
import com.accelerator.components.Dropdown;
import org.openqa.selenium.By;

public class DropdownPage extends BasePage {

    public final Dropdown dropdown = new Dropdown(By.id("dropdown"));

    @Override
    protected String path() {
        return "/dropdown";
    }
}
