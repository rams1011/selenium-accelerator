package com.accelerator.bdd.steps;

import com.accelerator.auth.Auth;
import com.accelerator.driver.DriverManager;
import io.cucumber.java.en.Given;
import io.cucumber.java.en.When;

/**
 * Signing in, several browsers in one scenario, and tabs.
 * <pre>
 *   Given I sign in as user "requester"
 *   When I switch to the browser "approver"          # a second browser, its own cookies and user
 *   And I sign in as user "approver"
 *   ...
 *   When I switch to the browser "main"              # back to the first one
 * </pre>
 */
public class SessionSteps extends StepSupport {

    /** Test user from users.&lt;alias&gt;.* config and secrets; the session is reused across scenarios. */
    @Given("I sign in as user {string}")
    public void signIn(String alias) {
        Auth.signInAs(v(alias));
    }

    /** Starts the named browser the first time; "main" is the scenario's first browser. */
    @When("I switch to the browser {string}")
    public void switchBrowser(String name) {
        DriverManager.switchTo(v(name));
    }

    @When("I open a new tab with the url {string}")
    public void openTab(String url) {
        DriverManager.openTab(v(url));
    }

    /** First tab whose title or url contains the text. */
    @When("I switch to the tab with {string}")
    public void switchTab(String titleOrUrl) {
        DriverManager.switchToTab(v(titleOrUrl));
    }
}
