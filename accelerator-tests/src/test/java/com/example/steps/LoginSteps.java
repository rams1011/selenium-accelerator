package com.example.steps;

import com.accelerator.bdd.steps.StepSupport;
import com.accelerator.config.ConfigManager;
import com.accelerator.element.Verify;
import com.accelerator.element.Waits;
import io.cucumber.java.en.Given;

/**
 * Example of a project-specific "business" step. It combines low-level actions so that
 * features can say what the user does, not how. Extending StepSupport gives access to the
 * object repository (el), placeholders (v) and the driver.
 */
public class LoginSteps extends StepSupport {

    @Given("I am logged in as the default user")
    public void loggedInAsDefaultUser() {
        ctx().setPage("Login");
        driver().get(ConfigManager.baseUrl() + ctx().page().url());
        Waits.pageReady();

        el("Username").fill(ConfigManager.get("app.user"));
        el("Password").fillSecret(ConfigManager.get("app.password"));
        el("Login button").click();

        ctx().setPage("Secure Area");
        Verify.contains("Current URL", () -> driver().getCurrentUrl(), ctx().page().url());
    }
}
