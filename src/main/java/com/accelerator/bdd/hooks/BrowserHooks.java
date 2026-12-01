package com.accelerator.bdd.hooks;

import com.accelerator.bdd.context.ScenarioContext;
import com.accelerator.driver.DriverManager;
import io.cucumber.java.After;
import io.cucumber.java.AfterStep;
import io.cucumber.java.Before;
import io.cucumber.java.Scenario;
import org.openqa.selenium.OutputType;
import org.openqa.selenium.TakesScreenshot;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;

/** Fresh browser and context per scenario; evidence attached to the scenario on failure. */
public class BrowserHooks {

    private static final Logger LOG = LoggerFactory.getLogger(BrowserHooks.class);
    private static final String EVIDENCE_TAKEN = "__failure_evidence_taken";

    @Before(order = 0)
    public void startBrowser(Scenario scenario) {
        com.accelerator.reporting.TestLog.start(scenario.getName());   // per-scenario log for the report
        LOG.info("==== START  {} ====", scenario.getName());
        ScenarioContext.reset();
        DriverManager.start(scenario.getName());
    }

    /**
     * Runs after every step; on the first failing step it attaches evidence, which Allure shows
     * on that step (later steps are skipped, so this fires once per failed scenario).
     */
    @AfterStep
    public void evidenceOnFailure(Scenario scenario) {
        if (!scenario.isFailed() || !DriverManager.hasDriver() || ScenarioContext.get().hasVar(EVIDENCE_TAKEN)) {
            return;
        }
        ScenarioContext.get().put(EVIDENCE_TAKEN, "true");
        try {
            byte[] png = ((TakesScreenshot) DriverManager.getDriver()).getScreenshotAs(OutputType.BYTES);
            scenario.attach(png, "image/png", "Failure screenshot");
            scenario.attach(DriverManager.getDriver().getCurrentUrl(), "text/plain", "URL");
            scenario.attach(com.accelerator.reporting.ReportManager.maskedPageSource().getBytes(StandardCharsets.UTF_8),
                    "text/html", "Page source");
        } catch (Exception e) {
            LOG.warn("Could not capture failure evidence: {}", e.getMessage());
        }
    }

    /** Undo actions registered with {@link com.accelerator.data.Cleanup}, before the browser closes (higher order runs first). */
    @After(order = 100)
    public void cleanUpData() {
        com.accelerator.data.Cleanup.runAll();
    }

    @After(order = 0)
    public void stopBrowser(Scenario scenario) {
        try {
            LOG.info("==== {}   {} ====", scenario.isFailed() ? "FAIL" : "PASS", scenario.getName());
        } finally {
            DriverManager.quit();
            ScenarioContext.reset();
        }
    }
}
