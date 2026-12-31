package com.example.local;

import com.accelerator.base.BasePage;
import com.accelerator.element.PageElement;

/** Pages of {@link LocalSite}, from pages/local-home.yaml. */
public class LocalHomePage extends BasePage {

    public final PageElement signedInAs = element("Signed in as");
    public final PageElement signOut = element("Sign out button");
    public final PageElement itemsLink = element("Items link");
    public final PageElement downloadLink = element("Download link");
    public final PageElement noItems = element("No items message");
    public final PageElement shadowSignOut = element("Shadow sign out button");
    public final PageElement shadowResult = element("Shadow result");

    @Override
    protected String pageFile() {
        return "Local Home";
    }

    public LocalHomePage go(String path) {
        driver().get(com.accelerator.config.ConfigManager.baseUrl() + path);
        com.accelerator.element.Waits.pageReady();
        return this;
    }

    public int itemCount() {
        return driver().findElements(org.openqa.selenium.By.cssSelector("#items li")).size();
    }
}
