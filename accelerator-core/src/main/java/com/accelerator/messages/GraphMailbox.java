package com.accelerator.messages;

import com.accelerator.config.ConfigManager;
import com.accelerator.secrets.SecretMasker;
import com.accelerator.secrets.Secrets;
import com.fasterxml.jackson.databind.JsonNode;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * A Microsoft 365 mailbox, read through Microsoft Graph with an app registration that has the application permission
 * Mail.Read (restricted to the test mailbox with an application access policy).
 * <pre>
 *   mail.provider=graph
 *   mail.graph.tenant=contoso.onmicrosoft.com        (or the tenant id)
 *   mail.graph.client.id=...
 *   mail.graph.client.secret                         secret
 *   mail.graph.user=qa-inbox@contoso.com             the mailbox to read
 * </pre>
 */
public class GraphMailbox implements Mailbox {

    private final String login = ConfigManager.get("mail.graph.login.url", "https://login.microsoftonline.com").replaceAll("/+$", "");
    private final String api = ConfigManager.get("mail.graph.api.url", "https://graph.microsoft.com/v1.0").replaceAll("/+$", "");
    private String token;
    private Instant tokenExpires = Instant.EPOCH;

    @Override
    public List<Message> search(MailQuery query) {
        String user = required("mail.graph.user");
        String url = api + "/users/" + enc(user) + "/messages?$top=" + ConfigManager.getInt("mail.search.limit", 25)
                + "&$orderby=receivedDateTime%20desc&$select=id,subject,from,toRecipients,receivedDateTime,body";
        JsonNode list = Http.get(url, "Bearer " + token());
        List<Message> out = new ArrayList<>();
        for (JsonNode m : list.path("value")) {
            List<String> to = new ArrayList<>();
            m.path("toRecipients").forEach(r -> to.add(r.path("emailAddress").path("address").asText()));
            JsonNode body = m.path("body");
            boolean html = "html".equalsIgnoreCase(body.path("contentType").asText());
            out.add(new Message(m.path("id").asText(), m.path("from").path("emailAddress").path("address").asText(), to,
                    m.path("subject").asText(), html ? null : body.path("content").asText(),
                    html ? body.path("content").asText() : null, Instant.parse(m.path("receivedDateTime").asText())));
        }
        return Mailbox.filter(out, query);
    }

    private synchronized String token() {
        if (token == null || Instant.now().isAfter(tokenExpires)) {
            String secret = Secrets.get("mail.graph.client.secret");
            JsonNode r = Http.postForm(login + "/" + enc(required("mail.graph.tenant")) + "/oauth2/v2.0/token",
                    "grant_type=client_credentials&client_id=" + enc(required("mail.graph.client.id"))
                            + "&client_secret=" + enc(secret) + "&scope=" + enc("https://graph.microsoft.com/.default"));
            token = r.path("access_token").asText();
            SecretMasker.register(token);
            tokenExpires = Instant.now().plusSeconds(Math.max(60, r.path("expires_in").asLong(3600) - 120));
        }
        return token;
    }

    private static String required(String key) {
        String v = ConfigManager.get(key);
        if (v == null || v.isBlank()) {
            throw new IllegalStateException("mail.provider=graph needs " + key);
        }
        return v;
    }

    private static String enc(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }
}
