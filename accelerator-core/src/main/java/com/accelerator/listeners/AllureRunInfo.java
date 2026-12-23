package com.accelerator.listeners;

import com.accelerator.config.ConfigManager;
import io.qameta.allure.listener.TestLifecycleListener;
import io.qameta.allure.model.Label;
import io.qameta.allure.model.Parameter;
import io.qameta.allure.model.TestResult;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;

/**
 * Tags every Allure result with the browser it ran on. When CI merges results from a
 * Chrome, Firefox and Edge run into one report, Allure would otherwise treat the three
 * results of a test as retries of each other and show only the last one.
 * Registered via META-INF/services (works for both TestNG and Cucumber runs).
 */
public class AllureRunInfo implements TestLifecycleListener {

    @Override
    public void beforeTestStop(TestResult result) {
        String browser = ConfigManager.browser().toLowerCase();
        // Some adapters hand over immutable lists, so always build new ones.
        List<Parameter> parameters = new ArrayList<>(result.getParameters() == null ? List.of() : result.getParameters());
        parameters.add(new Parameter().setName("browser").setValue(browser));
        result.setParameters(parameters);

        // Group by browser in the Suites view: "chrome / <existing parent suite>" or just "chrome".
        List<Label> labels = new ArrayList<>(result.getLabels() == null ? List.of() : result.getLabels());
        Optional<Label> parent = labels.stream().filter(l -> "parentSuite".equals(l.getName())).findFirst();
        if (parent.isPresent()) {
            parent.get().setValue(browser + " / " + parent.get().getValue());
        } else {
            labels.add(new Label().setName("parentSuite").setValue(browser));
        }
        result.setLabels(labels);

        if (result.getHistoryId() != null) {
            result.setHistoryId(md5(result.getHistoryId() + ":" + browser));
        }
    }

    private static String md5(String s) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("MD5").digest(s.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            return s;
        }
    }
}
