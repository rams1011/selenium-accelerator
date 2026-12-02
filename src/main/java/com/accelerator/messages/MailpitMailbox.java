package com.accelerator.messages;

import com.accelerator.config.ConfigManager;
import com.fasterxml.jackson.databind.JsonNode;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * Mailpit, a test mail server that catches everything the application sends (https://mailpit.axllent.org).
 * Point the application's SMTP settings at it in the test environment and set {@code mail.provider=mailpit} and
 * {@code mail.mailpit.url} (default http://localhost:8025).
 */
public class MailpitMailbox implements Mailbox {

    private final String base = ConfigManager.get("mail.mailpit.url", "http://localhost:8025").replaceAll("/+$", "");

    @Override
    public List<Message> search(MailQuery query) {
        JsonNode list = Http.get(base + "/api/v1/messages?limit=" + ConfigManager.getInt("mail.search.limit", 50), null);
        List<Message> headers = new ArrayList<>();
        for (JsonNode m : list.path("messages")) {
            headers.add(new Message(m.path("ID").asText(), m.path("From").path("Address").asText(),
                    addresses(m.path("To")), m.path("Subject").asText(), m.path("Snippet").asText(), null,
                    Instant.parse(m.path("Created").asText())));
        }
        // Filter on the summary first (cheap), then read the full message of the candidates.
        MailQuery withoutBody = new MailQuery(query.to(), query.subject(), null, query.since());
        List<Message> full = new ArrayList<>();
        for (Message h : Mailbox.filter(headers, withoutBody)) {
            JsonNode m = Http.get(base + "/api/v1/message/" + h.id(), null);
            full.add(new Message(h.id(), h.from(), h.to(), h.subject(), m.path("Text").asText(null),
                    m.path("HTML").asText(null), h.received()));
        }
        return Mailbox.filter(full, query);
    }

    private static List<String> addresses(JsonNode list) {
        List<String> out = new ArrayList<>();
        list.forEach(a -> out.add(a.path("Address").asText()));
        return out;
    }
}
