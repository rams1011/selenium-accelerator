package com.accelerator.messages;

import com.accelerator.secrets.SecretMasker;
import com.icegreen.greenmail.util.GreenMail;
import com.icegreen.greenmail.util.GreenMailUtil;
import com.icegreen.greenmail.util.ServerSetup;
import com.sun.net.httpserver.HttpServer;
import org.testng.Assert;
import org.testng.annotations.AfterMethod;
import org.testng.annotations.Test;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/** Mailpit, Microsoft Graph and Twilio against local stand-ins; IMAP against GreenMail. */
public class MessagesTest {

    @AfterMethod(alwaysRun = true)
    public void clear() {
        for (String k : new String[]{"mail.provider", "mail.mailpit.url", "mail.graph.login.url", "mail.graph.api.url",
                "mail.graph.tenant", "mail.graph.client.id", "mail.graph.client.secret", "mail.graph.user",
                "mail.imap.host", "mail.imap.port", "mail.imap.ssl", "mail.imap.user", "mail.imap.password",
                "sms.twilio.url", "sms.twilio.account.sid", "sms.twilio.auth.token", "mail.timeout", "mail.poll.seconds"}) {
            System.clearProperty(k);
        }
    }

    @Test
    public void codesAndLinksAreFound() {
        Message m = new Message("1", "noreply@app.test", List.of("a@b.test"), "Your sign-in code",
                null, "<p>Use <b>482913</b> to sign in, or <a href=\"https://app.test/verify?t=x&amp;u=1\">verify</a>.</p>",
                Instant.now());
        Assert.assertEquals(m.code(), "482913");
        Assert.assertEquals(m.link("verify"), "https://app.test/verify?t=x&u=1");
        Assert.assertTrue(m.plain().contains("Use 482913 to sign in"));
        Assert.assertEquals(SecretMasker.mask("code 482913"), "code ******", "codes are masked once read");
        Assert.expectThrows(AssertionError.class, () -> m.link("/reset"));
    }

    @Test
    public void uniqueAddressesUsePlusAddressing() {
        System.setProperty("mail.address", "qa+{id}@example.org");
        try {
            String a = Mailbox.uniqueAddress();
            Assert.assertTrue(a.matches("qa\\+[\\w-]+@example\\.org"), a);
            Assert.assertNotEquals(a, Mailbox.uniqueAddress());
        } finally {
            System.clearProperty("mail.address");
        }
    }

    @Test
    public void mailpit() throws Exception {
        String created = Instant.now().toString();
        HttpServer server = server(Map.of(
                "/api/v1/messages", q -> "{\"messages\":[{\"ID\":\"m2\",\"From\":{\"Address\":\"app@x.test\"},"
                        + "\"To\":[{\"Address\":\"qa+1@example.org\"}],\"Subject\":\"Reset your password\",\"Snippet\":\"Hi\","
                        + "\"Created\":\"" + created + "\"},{\"ID\":\"m1\",\"From\":{\"Address\":\"app@x.test\"},"
                        + "\"To\":[{\"Address\":\"other@example.org\"}],\"Subject\":\"Reset your password\",\"Snippet\":\"Hi\","
                        + "\"Created\":\"" + created + "\"}]}",
                "/api/v1/message/m2", q -> "{\"Text\":\"Reset here: https://app.test/reset?token=abc\",\"HTML\":\"\"}"));
        try {
            System.setProperty("mail.provider", "mailpit");
            System.setProperty("mail.mailpit.url", "http://127.0.0.1:" + server.getAddress().getPort());
            Message m = Mailbox.get().waitFor(MailQuery.to("qa+1@example.org").subject("reset"));
            Assert.assertEquals(m.link("/reset"), "https://app.test/reset?token=abc");
        } finally {
            server.stop(0);
        }
    }

    @Test
    public void microsoftGraph() throws Exception {
        HttpServer server = server(Map.of(
                "/contoso/oauth2/v2.0/token", q -> "{\"access_token\":\"graph-token-1\",\"expires_in\":3600}",
                "/users/qa@contoso.com/messages", q -> q.contains("Bearer graph-token-1")
                        ? "{\"value\":[{\"id\":\"g1\",\"subject\":\"Your code\",\"from\":{\"emailAddress\":{\"address\":\"app@x.test\"}},"
                        + "\"toRecipients\":[{\"emailAddress\":{\"address\":\"qa@contoso.com\"}}],"
                        + "\"receivedDateTime\":\"" + Instant.now() + "\",\"body\":{\"contentType\":\"html\",\"content\":\"<p>Code: 731004</p>\"}}]}"
                        : "{\"value\":[]}"));
        try {
            String base = "http://127.0.0.1:" + server.getAddress().getPort();
            System.setProperty("mail.provider", "graph");
            System.setProperty("mail.graph.login.url", base);
            System.setProperty("mail.graph.api.url", base);
            System.setProperty("mail.graph.tenant", "contoso");
            System.setProperty("mail.graph.client.id", "app-1");
            System.setProperty("mail.graph.client.secret", "graph-secret-1");
            System.setProperty("mail.graph.user", "qa@contoso.com");
            Assert.assertEquals(Mailbox.get().waitFor(MailQuery.to("qa@contoso.com").subject("code")).code(), "731004");
            Assert.assertEquals(SecretMasker.mask("t graph-token-1"), "t ******");
        } finally {
            server.stop(0);
        }
    }

    @Test
    public void imap() {
        GreenMail mail = new GreenMail(new ServerSetup[]{
                new ServerSetup(0, "127.0.0.1", "smtp"), new ServerSetup(0, "127.0.0.1", "imap")});
        mail.start();
        try {
            mail.setUser("qa@example.org", "qa@example.org", "imap-pass-1");
            GreenMailUtil.sendTextEmail("qa@example.org", "app@x.test", "Welcome",
                    "Confirm: https://app.test/confirm?u=9 (code 554433)", mail.getSmtp().getServerSetup());
            System.setProperty("mail.provider", "imap");
            System.setProperty("mail.imap.host", "127.0.0.1");
            System.setProperty("mail.imap.port", String.valueOf(mail.getImap().getPort()));
            System.setProperty("mail.imap.ssl", "false");
            System.setProperty("mail.imap.user", "qa@example.org");
            System.setProperty("mail.imap.password", "imap-pass-1");
            Message m = Mailbox.get().waitFor(MailQuery.to("qa@example.org").subject("welcome"));
            Assert.assertEquals(m.link("/confirm"), "https://app.test/confirm?u=9");
            Assert.assertEquals(m.code(), "554433");
        } finally {
            mail.stop();
        }
    }

    @Test
    public void twilioSms() throws Exception {
        String now = DateTimeFormatter.RFC_1123_DATE_TIME.format(Instant.now().atOffset(ZoneOffset.UTC));
        HttpServer server = server(Map.of("/2010-04-01/Accounts/AC1/Messages.json", q ->
                "{\"messages\":[{\"sid\":\"SM1\",\"from\":\"+15550001\",\"to\":\"+15550100\","
                        + "\"body\":\"Your verification code is 908172\",\"date_created\":\"" + now + "\"}]}"));
        try {
            System.setProperty("sms.twilio.url", "http://127.0.0.1:" + server.getAddress().getPort());
            System.setProperty("sms.twilio.account.sid", "AC1");
            System.setProperty("sms.twilio.auth.token", "twilio-token-1");
            Assert.assertEquals(SmsInbox.waitFor("+15550100", "verification").code(), "908172");
        } finally {
            server.stop(0);
        }
    }

    /** Path -> body from the request (query string and Authorization header joined, for checks). */
    private static HttpServer server(Map<String, Function<String, String>> routes) throws Exception {
        HttpServer s = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        routes.forEach((path, body) -> s.createContext(path, ex -> {
            String req = ex.getRequestURI().getRawQuery() + " " + ex.getRequestHeaders().getFirst("Authorization");
            byte[] b = body.apply(req).getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(200, b.length);
            ex.getResponseBody().write(b);
            ex.close();
        }));
        s.start();
        return s;
    }
}
