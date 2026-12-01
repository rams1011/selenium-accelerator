package com.example.local;

import io.cucumber.testng.AbstractTestNGCucumberTests;
import io.cucumber.testng.CucumberOptions;

/**
 * The framework's own Cucumber check: features-local against the local site, with the accelerator's step library.
 * Part of testng-framework.xml (no Allure Cucumber plugin there: the framework profile uses the TestNG adapter).
 */
@CucumberOptions(
        features = "src/test/resources/features-local",
        glue = {"com.accelerator.bdd"},
        plugin = {"summary"})
public class LocalFeaturesRunner extends AbstractTestNGCucumberTests {
}
