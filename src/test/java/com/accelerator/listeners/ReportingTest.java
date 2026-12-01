package com.accelerator.listeners;

import com.accelerator.reporting.RunSummary;
import com.accelerator.secrets.SecretMasker;
import io.qameta.allure.model.Parameter;
import io.qameta.allure.model.StatusDetails;
import io.qameta.allure.model.StepResult;
import io.qameta.allure.model.TestResult;
import org.testng.Assert;
import org.testng.TestNG;
import org.testng.annotations.Test;
import org.testng.xml.XmlClass;
import org.testng.xml.XmlSuite;
import org.testng.xml.XmlTest;

import java.util.ArrayList;
import java.util.List;

/** Secret masking of Allure results, and flaky/quarantine handling in a real (nested) TestNG run. */
public class ReportingTest {

    @Test
    public void allureResultsAreMaskedBeforeTheyAreWritten() {
        SecretMasker.register("Typed-Secret-77");
        TestResult result = new TestResult()
                .setName("login with Typed-Secret-77")
                .setParameters(new ArrayList<>(List.of(
                        new Parameter().setName("username").setValue("tom"),
                        new Parameter().setName("password").setValue("anything"),
                        new Parameter().setName("row").setValue("{user=tom, password=Row-Secret}"))))
                .setStatusDetails(new StatusDetails().setMessage("expected Typed-Secret-77 to work"))
                .setSteps(new ArrayList<>(List.of(new StepResult().setName("Type 'Typed-Secret-77' into 'Password'")
                        .setSteps(new ArrayList<>(List.of(new StepResult().setName("nested Typed-Secret-77"))))))) ;

        new AllureSecretMasking().beforeTestWrite(result);

        Assert.assertEquals(result.getName(), "login with ******");
        Assert.assertEquals(result.getParameters().get(0).getValue(), "tom");
        Assert.assertEquals(result.getParameters().get(1).getValue(), "******");
        Assert.assertEquals(result.getParameters().get(2).getValue(), "{user=tom, password=******}");
        Assert.assertEquals(result.getStatusDetails().getMessage(), "expected ****** to work");
        Assert.assertEquals(result.getSteps().get(0).getName(), "Type '******' into 'Password'");
        Assert.assertEquals(result.getSteps().get(0).getSteps().get(0).getName(), "nested ******");
    }

    // ------------------------------------------------------------------ nested TestNG run

    @Test
    public void retriedPassesAreFlakyAndQuarantinedFailuresAreSkipped() {
        System.setProperty("retry.count", "1");
        try {
            XmlSuite suite = new XmlSuite();
            suite.setName("nested");
            suite.addListener(RetryTransformer.class.getName());
            XmlTest test = new XmlTest(suite);
            test.setName("nested");
            test.setXmlClasses(List.of(new XmlClass(com.example.nested.RetrySample.class)));
            TestNG testng = new TestNG(false);
            testng.setXmlSuites(List.of(suite));
            testng.setUseDefaultListeners(false);
            testng.setVerbose(0);
            testng.run();

            RunSummary s = RunSummary.get();
            Assert.assertEquals(com.example.nested.RetrySample.FLAKY_CALLS.get(), 2, "the flaky test was retried once");
            Assert.assertTrue(s.getFlaky().stream().anyMatch(e -> e.name().contains("flakyOnce")
                    && e.detail().equals("passed on attempt 2")), "flaky list: " + s.getFlaky());
            Assert.assertTrue(s.getQuarantined().stream().anyMatch(e -> e.name().contains("quarantinedFailure")
                    && e.detail().contains("UNIT-1")), "quarantined: " + s.getQuarantined());
            Assert.assertTrue(s.getFailures().stream().anyMatch(e -> e.name().contains("expiredQuarantine")),
                    "an expired quarantine fails again: " + s.getFailures());
            Assert.assertTrue(testng.hasFailure(), "the expired quarantine fails the nested run");
        } finally {
            System.clearProperty("retry.count");
            RunSummary.get().reset();   // the nested run's results are not this suite's results
        }
    }

    @Test
    public void summaryMarkdownListsEachGroup() {
        String md = RunSummary.get().markdown("Unit", "https://ci.example/report");
        Assert.assertTrue(md.contains("passed,"), md);
        Assert.assertTrue(md.contains("Report: https://ci.example/report"), md);
    }
}
