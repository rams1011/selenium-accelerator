package ${package}.steps;

import com.accelerator.bdd.steps.StepSupport;
import io.cucumber.java.en.Given;

/**
 * Steps for this application, on top of the accelerator's step library. Keep them in business language
 * ("Given I am signed in as a manager") and build them from page objects or the library's building blocks.
 */
public class ProjectSteps extends StepSupport {

    /** An example: replace it with your own sign-in (or use "Given I sign in as user ..." from the library). */
    @Given("the application is open")
    public void applicationIsOpen() {
        driver().get(com.accelerator.config.ConfigManager.baseUrl());
        com.accelerator.element.Waits.pageReady();
    }
}
