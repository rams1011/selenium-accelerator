package com.accelerator.messages;

import com.accelerator.config.ConfigManager;

import java.time.Instant;

/**
 * Which message to wait for. By default only messages from the last {@code mail.lookback.seconds} (300) count, so
 * an old message with the same subject isn't picked up.
 * <pre>
 *   MailQuery.to(address).subject("Reset your password")
 *   MailQuery.any().containing("TR-2026-00123")
 * </pre>
 */
public record MailQuery(String to, String subject, String containing, Instant since) {

    public static MailQuery to(String address) {
        return new MailQuery(address, null, null, defaultSince());
    }

    public static MailQuery any() {
        return new MailQuery(null, null, null, defaultSince());
    }

    public MailQuery subject(String contains) {
        return new MailQuery(to, contains, containing, since);
    }

    public MailQuery containing(String text) {
        return new MailQuery(to, subject, text, since);
    }

    public MailQuery since(Instant time) {
        return new MailQuery(to, subject, containing, time);
    }

    private static Instant defaultSince() {
        return Instant.now().minusSeconds(ConfigManager.getInt("mail.lookback.seconds", 300));
    }

    @Override
    public String toString() {
        return "message" + (to == null ? "" : " to " + to) + (subject == null ? "" : " with subject '" + subject + "'")
                + (containing == null ? "" : " containing '" + containing + "'");
    }
}
