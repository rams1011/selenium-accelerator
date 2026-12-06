package com.accelerator.listeners;

import com.accelerator.reporting.TestLog;
import io.qameta.allure.listener.TestLifecycleListener;
import io.qameta.allure.model.Status;
import io.qameta.allure.model.StatusDetails;
import io.qameta.allure.model.TestResult;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

/**
 * Adds the test's own log to every Allure result (so parallel runs stay readable) and marks a pass after a retry
 * as flaky. Registered via META-INF/services.
 */
public class AllureTestExtras implements TestLifecycleListener {

    @Override
    public void beforeTestStop(TestResult result) {
        String log = TestLog.text();
        if (!log.isEmpty()) {
            String source = UUID.randomUUID() + "-attachment.txt";
            io.qameta.allure.Allure.getLifecycle().writeAttachment(source,
                    new java.io.ByteArrayInputStream(log.getBytes(StandardCharsets.UTF_8)));
            java.util.List<io.qameta.allure.model.Attachment> attachments = new java.util.ArrayList<>(
                    result.getAttachments() == null ? java.util.List.of() : result.getAttachments());
            attachments.add(new io.qameta.allure.model.Attachment()
                    .setName("Test log").setType("text/plain").setSource(source));
            result.setAttachments(attachments);
        }
        if (result.getStatus() == Status.PASSED && RunListener.ATTEMPT.get() > 1) {
            StatusDetails details = result.getStatusDetails() == null ? new StatusDetails() : result.getStatusDetails();
            details.setFlaky(true);
            if (details.getMessage() == null) {
                details.setMessage("Passed on attempt " + RunListener.ATTEMPT.get() + " (flaky)");
            }
            result.setStatusDetails(details);
        }
    }
}
