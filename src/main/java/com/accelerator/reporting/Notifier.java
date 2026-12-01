package com.accelerator.reporting;

import com.accelerator.config.ConfigManager;
import com.accelerator.secrets.SecretMasker;
import com.accelerator.secrets.Secrets;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;

/**
 * At the end of a run: writes {@code target/run-summary.json} and {@code target/run-summary.md}, and posts the
 * summary to a chat webhook when {@code notify.webhook.url} is set (a secret: a webhook url lets anyone post).
 * <pre>
 *   notify.webhook.url    Slack incoming webhook, or a Teams Workflows ("Post to a channel when a webhook
 *                         request is received") url; read from the secret stores
 *   notify.format         slack | teams | generic (default: from the url)
 *   notify.on             failure (default) | always
 *   notify.title          default "UI tests" + environment
 *   report.url            link to the Allure report, e.g. the CI build page
 * </pre>
 */
public final class Notifier {

    private static final Logger LOG = LoggerFactory.getLogger(Notifier.class);
    private static final ObjectMapper JSON = new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT);

    private Notifier() {
    }

    public static void finish(RunSummary summary) {
        String env = ConfigManager.get("env", System.getenv().getOrDefault("UI_ENV", ""));
        String title = ConfigManager.get("notify.title", "UI tests" + (env == null || env.isBlank() ? "" : " (" + env + ")"));
        String reportUrl = ConfigManager.get("report.url", "");
        String markdown = SecretMasker.mask(summary.markdown(title, reportUrl));
        try {
            Path dir = Path.of(ConfigManager.get("summary.dir", "target"));
            Files.createDirectories(dir);
            Files.writeString(dir.resolve("run-summary.md"), markdown, StandardCharsets.UTF_8);
            Files.writeString(dir.resolve("run-summary.json"), SecretMasker.mask(JSON.writeValueAsString(summary)),
                    StandardCharsets.UTF_8);
        } catch (IOException e) {
            LOG.warn("Could not write the run summary: {}", e.getMessage());
        }
        LOG.info("Run summary: {} passed, {} failed, {} skipped, {} flaky, {} quarantined",
                summary.getPassed(), summary.getFailed(), summary.getSkipped(), summary.getFlaky().size(),
                summary.getQuarantined().size());

        String url = Secrets.find("notify.webhook.url").orElse("");
        boolean wanted = "always".equalsIgnoreCase(ConfigManager.get("notify.on", "failure"))
                || !summary.isSuccess() || !summary.getFlaky().isEmpty();
        if (url.isEmpty() || !wanted) {
            return;
        }
        String format = ConfigManager.get("notify.format", formatFor(url));
        try {
            String body = JSON.writeValueAsString(payload(format, title, markdown, summary, reportUrl));
            HttpResponse<String> r = HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(20))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8)).build(),
                    HttpResponse.BodyHandlers.ofString());
            if (r.statusCode() >= 300) {
                LOG.warn("Notification webhook answered {}: {}", r.statusCode(), SecretMasker.mask(r.body()));
            } else {
                LOG.info("Run summary sent to the {} webhook", format);
            }
        } catch (IOException e) {
            LOG.warn("Could not send the run summary: {}", SecretMasker.mask(e.getMessage()));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    static String formatFor(String url) {
        String u = url.toLowerCase();
        if (u.contains("hooks.slack.com")) {
            return "slack";
        }
        if (u.contains("webhook.office") || u.contains("logic.azure.com") || u.contains("powerautomate")
                || u.contains("powerplatform")) {
            return "teams";
        }
        return "generic";
    }

    static Object payload(String format, String title, String markdown, RunSummary s, String reportUrl) {
        return switch (format) {
            case "slack" -> Map.of("text", markdown.replace("## ", "*").replace("### ", "*")
                    .replaceAll("(?m)^\\*(.*)$", "*$1*"));
            case "teams" -> Map.of("type", "message", "attachments", List.of(Map.of(
                    "contentType", "application/vnd.microsoft.card.adaptive",
                    "content", Map.of(
                            "$schema", "http://adaptivecards.io/schemas/adaptive-card.json",
                            "type", "AdaptiveCard", "version", "1.4",
                            "body", List.of(
                                    Map.of("type", "TextBlock", "size", "Medium", "weight", "Bolder", "wrap", true,
                                            "color", s.isSuccess() ? "Good" : "Attention",
                                            "text", (s.isSuccess() ? "PASSED: " : "FAILED: ") + title),
                                    Map.of("type", "TextBlock", "wrap", true,
                                            "text", markdown.lines().skip(2).reduce("", (a, b) -> a + b + "\n\n"))),
                            "actions", reportUrl == null || reportUrl.isBlank() ? List.of()
                                    : List.of(Map.of("type", "Action.OpenUrl", "title", "Open report", "url", reportUrl))))));
            default -> Map.of("title", title, "success", s.isSuccess(), "summary", s, "text", markdown,
                    "reportUrl", reportUrl == null ? "" : reportUrl);
        };
    }
}
