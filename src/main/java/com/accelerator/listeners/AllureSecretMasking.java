package com.accelerator.listeners;

import com.accelerator.secrets.SecretMasker;
import io.qameta.allure.listener.TestLifecycleListener;
import io.qameta.allure.model.Parameter;
import io.qameta.allure.model.StatusDetails;
import io.qameta.allure.model.StepResult;
import io.qameta.allure.model.TestResult;

import java.util.ArrayList;
import java.util.List;

/**
 * Masks secrets in every Allure result just before it is written: parameters (a data-driven {@code password}
 * column shows as ******), step names and their parameters, and failure messages and stack traces.
 * Registered via META-INF/services, so it works for TestNG and Cucumber runs.
 */
public class AllureSecretMasking implements TestLifecycleListener {

    @Override
    public void beforeTestWrite(TestResult result) {
        result.setName(SecretMasker.mask(result.getName()));
        result.setDescription(SecretMasker.mask(result.getDescription()));
        result.setParameters(masked(result.getParameters()));
        maskDetails(result.getStatusDetails());
        maskSteps(result.getSteps());
    }

    private static List<Parameter> masked(List<Parameter> parameters) {
        if (parameters == null) {
            return null;
        }
        List<Parameter> out = new ArrayList<>(parameters.size());   // adapters may hand over immutable lists
        for (Parameter p : parameters) {
            p.setValue(SecretMasker.maskNamed(p.getName(), p.getValue()));
            out.add(p);
        }
        return out;
    }

    private static void maskSteps(List<StepResult> steps) {
        if (steps == null) {
            return;
        }
        for (StepResult step : steps) {
            step.setName(SecretMasker.mask(step.getName()));
            step.setParameters(masked(step.getParameters()));
            maskDetails(step.getStatusDetails());
            maskSteps(step.getSteps());
        }
    }

    private static void maskDetails(StatusDetails details) {
        if (details != null) {
            details.setMessage(SecretMasker.mask(details.getMessage()));
            details.setTrace(SecretMasker.mask(details.getTrace()));
        }
    }
}
