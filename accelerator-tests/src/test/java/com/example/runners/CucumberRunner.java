package com.example.runners;

import io.cucumber.testng.AbstractTestNGCucumberTests;
import io.cucumber.testng.CucumberOptions;
import org.testng.annotations.DataProvider;

/**
 * Runs every feature under src/test/resources/features.
 * Run:   mvn test -Pbdd
 * Tags:  mvn test -Pbdd -Dcucumber.filter.tags="@smoke"
 * Parallelism: data-provider-thread-count in testng-bdd.xml.
 */
@CucumberOptions(
        features = "src/test/resources/features",
        glue = {"com.accelerator.bdd", "com.example.steps"},
        plugin = {
                "pretty",
                "summary",
                "io.qameta.allure.cucumber7jvm.AllureCucumber7Jvm",
                "html:target/cucumber-report.html",
                "json:target/cucumber.json"
        })
public class CucumberRunner extends AbstractTestNGCucumberTests {

    @Override
    @DataProvider(parallel = true)
    public Object[][] scenarios() {
        return super.scenarios();
    }
}
