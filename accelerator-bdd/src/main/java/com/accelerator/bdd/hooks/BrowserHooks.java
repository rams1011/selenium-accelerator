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
        com.accelerator.healing.HealingReport.startTest();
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

    /** The replay (frames, steps, requests, errors) of a failed scenario, or of every scenario with replay=always. */
    @After(order = 150)
    public void replay(Scenario scenario) {
        String mode = com.accelerator.driver.Replay.mode();
        if ((scenario.isFailed() && !"off".equals(mode)) || "always".equals(mode)) {
            String html = com.accelerator.driver.Replay.html(scenario.getName(), scenario.isFailed() ? "Scenario failed" : null);
            if (html != null) {
                scenario.attach(html.getBytes(StandardCharsets.UTF_8), "text/html", "Replay");
            }
        }
    }

    /** With healing.fail (default on CI) a scenario that needed a fallback locator or a fingerprint fails. */
    @After(order = 190)
    public void healing(Scenario scenario) {
        String healed = com.accelerator.healing.HealingReport.failureForTest();
        if (healed != null && !scenario.isFailed()) {
            throw new AssertionError(healed);
        }
    }

    /** JavaScript errors and failed requests: attached always; the scenario fails if browser.errors.fail=true. */
    @After(order = 200)
    public void browserErrors(Scenario scenario) {
        java.util.List<com.accelerator.driver.BrowserErrors.Error> errors = com.accelerator.driver.BrowserErrors.collect();
        if (errors.isEmpty()) {
            return;
        }
        scenario.attach(errors.stream().map(Object::toString).collect(java.util.stream.Collectors.joining("\n")),
                "text/plain", "Browser errors (" + errors.size() + ")");
        java.util.List<com.accelerator.driver.BrowserErrors.Error> failing = com.accelerator.driver.BrowserErrors.failing(errors);
        if (!scenario.isFailed() && !failing.isEmpty()
                && com.accelerator.config.ConfigManager.getBoolean("browser.errors.fail", false)) {
            throw new AssertionError(failing.size() + " browser error(s) during the scenario (browser.errors.fail=true):\n"
                    + failing.stream().limit(10).map(Object::toString).collect(java.util.stream.Collectors.joining("\n")));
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
