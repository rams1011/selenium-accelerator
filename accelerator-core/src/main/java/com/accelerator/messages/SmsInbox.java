package com.accelerator.messages;

import com.accelerator.config.ConfigManager;
import com.accelerator.secrets.SecretMasker;
import com.accelerator.secrets.Secrets;
import com.fasterxml.jackson.databind.JsonNode;
import io.qameta.allure.Allure;
import org.openqa.selenium.support.ui.FluentWait;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;

/**
 * Text messages to a test phone number, for one-time codes sent by SMS. Uses Twilio: buy a number in the Twilio
 * account, register it as the test user's phone, and read what it receives.
 * <pre>
 *   sms.twilio.account.sid=AC...
 *   sms.twilio.auth.token                 secret
 *
 *   String code = SmsInbox.waitFor("+15555550100", "verification").code();
 * </pre>
 * Only messages from the last {@code mail.lookback.seconds} (300) count; waits up to {@code mail.timeout} (60 s).
 */
public final class SmsInbox {

    private SmsInbox() {
    }

    /** The newest SMS to the number containing the text (any case; null for any). */
    public static Message waitFor(String toNumber, String containing) {
        Instant since = Instant.now().minusSeconds(ConfigManager.getInt("mail.lookback.seconds", 300));
        Message[] found = new Message[1];
        Allure.step("Wait for an SMS to " + toNumber + (containing == null ? "" : " containing '" + containing + "'"),
                () -> found[0] = new FluentWait<>(toNumber)
                        .withTimeout(Duration.ofSeconds(ConfigManager.getInt("mail.timeout", 60)))
                        .pollingEvery(Duration.ofSeconds(ConfigManager.getInt("mail.poll.seconds", 2)))
                        .ignoring(RuntimeException.class)
                        .withMessage(() -> "no SMS to " + toNumber)
                        .until(n -> received(n).stream()
                                .filter(m -> !m.received().isBefore(since))
                                .filter(m -> containing == null || m.text().toLowerCase(Locale.ROOT).contains(containing.toLowerCase(Locale.ROOT)))
                                .findFirst().orElse(null)));
        return found[0];
    }

    /** Messages to the number, newest first. */
    public static List<Message> received(String toNumber) {
        String sid = ConfigManager.get("sms.twilio.account.sid");
        if (sid == null || sid.isBlank()) {
            throw new IllegalStateException("SMS needs sms.twilio.account.sid and the secret sms.twilio.auth.token");
        }
        String auth = Base64.getEncoder().encodeToString((sid + ":" + Secrets.get("sms.twilio.auth.token"))
                .getBytes(StandardCharsets.UTF_8));
        SecretMasker.register(auth);
        String base = ConfigManager.get("sms.twilio.url", "https://api.twilio.com").replaceAll("/+$", "");
        JsonNode r = Http.get(base + "/2010-04-01/Accounts/" + sid + "/Messages.json?PageSize=20&To="
                + URLEncoder.encode(toNumber, StandardCharsets.UTF_8), "Basic " + auth);
        List<Message> out = new ArrayList<>();
        for (JsonNode m : r.path("messages")) {
            Instant at = ZonedDateTime.parse(m.path("date_created").asText(), DateTimeFormatter.RFC_1123_DATE_TIME).toInstant();
            out.add(new Message(m.path("sid").asText(), m.path("from").asText(), List.of(m.path("to").asText()),
                    "SMS", m.path("body").asText(), null, at));
        }
        out.sort((a, b) -> b.received().compareTo(a.received()));
        return out;
    }
}
