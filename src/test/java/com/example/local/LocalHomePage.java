package com.example.local;

import com.accelerator.base.BasePage;
import com.accelerator.core.SmartElement;

/** Pages of {@link LocalSite}, from pages/local-home.yaml. */
public class LocalHomePage extends BasePage {

    public final SmartElement signedInAs = element("Signed in as");
    public final SmartElement signOut = element("Sign out button");
    public final SmartElement itemsLink = element("Items link");
    public final SmartElement downloadLink = element("Download link");
    public final SmartElement noItems = element("No items message");
    public final SmartElement shadowSignOut = element("Shadow sign out button");
    public final SmartElement shadowResult = element("Shadow result");

    @Override
    protected String pageFile() {
        return "Local Home";
    }

    public LocalHomePage go(String path) {
        driver().get(com.accelerator.config.ConfigManager.baseUrl() + path);
        com.accelerator.core.Waits.pageReady();
        return this;
    }

    public int itemCount() {
        return driver().findElements(org.openqa.selenium.By.cssSelector("#items li")).size();
    }
}
