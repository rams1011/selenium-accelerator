package com.accelerator.messages;

import com.accelerator.config.ConfigManager;
import com.accelerator.data.RunContext;
import io.qameta.allure.Allure;
import org.openqa.selenium.support.ui.FluentWait;

import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Predicate;

/**
 * The test mailbox, for sign-up confirmations, password resets and codes sent by email.
 * <pre>
 *   String address = Mailbox.uniqueAddress();                       // qa+2612011432-k7qd-3@example.org
 *   ... sign up with it ...
 *   Message mail = Mailbox.get().waitFor(MailQuery.to(address).subject("Confirm"));
 *   driver.get(mail.link("/confirm"));        or        page.enterCode(mail.code());
 * </pre>
 * {@code mail.provider} picks the mailbox: {@code mailpit} (a test mail server, {@code mail.mailpit.url}),
 * {@code graph} (Microsoft 365 mailbox through Microsoft Graph) or {@code imap}. See each implementation for its
 * settings. {@code mail.timeout} (60 s) is how long to wait for a message.
 */
public interface Mailbox {

    AtomicLong COUNTER = new AtomicLong();

    /** The messages that match, newest first. */
    List<Message> search(MailQuery query);

    /** Waits for the newest message that matches. */
    default Message waitFor(MailQuery query) {
        Message[] found = new Message[1];
        Allure.step("Wait for " + query, () -> found[0] = new FluentWait<>(query)
                .withTimeout(Duration.ofSeconds(ConfigManager.getInt("mail.timeout", 60)))
                .pollingEvery(Duration.ofSeconds(ConfigManager.getInt("mail.poll.seconds", 2)))
                .ignoring(RuntimeException.class)
                .withMessage(() -> "no message " + query)
                .until(q -> search(q).stream().findFirst().orElse(null)));
        Allure.addAttachment("Email: " + found[0].subject(), "text/plain",
                com.accelerator.secrets.SecretMasker.mask(found[0].plain()));
        return found[0];
    }

    /** The mailbox from {@code mail.provider}. */
    static Mailbox get() {
        String provider = ConfigManager.get("mail.provider", "");
        return switch (provider.toLowerCase(Locale.ROOT)) {
            case "mailpit" -> new MailpitMailbox();
            case "graph" -> new GraphMailbox();
            case "imap" -> new ImapMailbox();
            case "" -> throw new IllegalStateException("Set mail.provider to mailpit, graph or imap");
            default -> throw new IllegalStateException("Unknown mail.provider '" + provider + "': use mailpit, graph or imap");
        };
    }

    /**
     * A new address for this test: {@code mail.address} with {@code {id}} replaced by a unique id, e.g.
     * {@code qa+{id}@example.org} (plus addressing delivers it to qa@example.org). Default:
     * {@code test+{id}@example.org}.
     */
    static String uniqueAddress() {
        String template = ConfigManager.get("mail.address", "test+{id}@example.org");
        return template.replace("{id}", RunContext.id() + "-" + COUNTER.incrementAndGet());
    }

    /** Applies a query to messages from any source: helpers for implementations. */
    static List<Message> filter(List<Message> all, MailQuery q) {
        Predicate<Message> p = m -> true;
        if (q.to() != null) {
            p = p.and(m -> m.to().stream().anyMatch(t -> t.equalsIgnoreCase(q.to())));
        }
        if (q.subject() != null) {
            p = p.and(m -> m.subject() != null && m.subject().toLowerCase(Locale.ROOT).contains(q.subject().toLowerCase(Locale.ROOT)));
        }
        if (q.containing() != null) {
            p = p.and(m -> m.plain().toLowerCase(Locale.ROOT).contains(q.containing().toLowerCase(Locale.ROOT)));
        }
        Instant since = q.since();
        if (since != null) {
            p = p.and(m -> m.received() == null || !m.received().isBefore(since));
        }
        return all.stream().filter(p).sorted(Comparator.comparing(Message::received,
                Comparator.nullsLast(Comparator.reverseOrder()))).toList();
    }

    /** The newest message, for steps. */
    default Optional<Message> latest(MailQuery q) {
        return search(q).stream().findFirst();
    }
}
