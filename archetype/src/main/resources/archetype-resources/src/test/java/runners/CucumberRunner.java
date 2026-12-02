package ${package}.runners;

import io.cucumber.testng.AbstractTestNGCucumberTests;
import io.cucumber.testng.CucumberOptions;
import org.testng.annotations.DataProvider;

/**
 * Runs every feature under src/test/resources/features with the accelerator's step library
 * (com.accelerator.bdd) and this project's own steps.
 *
 *   mvn test                                          all features
 *   mvn test "-Dcucumber.filter.tags=@smoke"          only scenarios tagged @smoke
 */
@CucumberOptions(
        features = "src/test/resources/features",
        glue = {"com.accelerator.bdd", "${package}.steps"},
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
