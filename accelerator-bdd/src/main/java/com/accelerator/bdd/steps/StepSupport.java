package com.accelerator.bdd.steps;

import com.accelerator.bdd.context.ScenarioContext;
import com.accelerator.data.ValueResolver;
import com.accelerator.driver.DriverManager;
import com.accelerator.element.PageElement;
import org.openqa.selenium.WebDriver;

/** Shared helpers for step definition classes (generic ones and project-specific ones). */
public abstract class StepSupport {

    protected ScenarioContext ctx() {
        return ScenarioContext.get();
    }

    /** Element by name from the current page's object repository (placeholders resolved). */
    protected PageElement el(String name) {
        return ctx().element(v(name));
    }

    /** Resolves ${...} placeholders. */
    protected String v(String value) {
        return ValueResolver.resolve(value);
    }

    protected WebDriver driver() {
        return DriverManager.getDriver();
    }
}
