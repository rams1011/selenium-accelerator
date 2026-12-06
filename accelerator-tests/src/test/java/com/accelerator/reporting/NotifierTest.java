package com.accelerator.reporting;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.testng.Assert;
import org.testng.annotations.AfterMethod;
import org.testng.annotations.Test;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

public class NotifierTest {

    @AfterMethod
    public void clear() {
        for (String p : new String[]{"notify.webhook.url", "notify.on", "summary.dir", "notify.format"}) {
            System.clearProperty(p);
        }
    }

    @Test
    public void formatIsChosenFromTheUrl() {
        Assert.assertEquals(Notifier.formatFor("https://hooks.slack.com/services/T/B/x"), "slack");
        Assert.assertEquals(Notifier.formatFor("https://prod-12.westeurope.logic.azure.com/workflows/x"), "teams");
        Assert.assertEquals(Notifier.formatFor("https://chat.example/hook"), "generic");
    }

    @Test
    @SuppressWarnings("unchecked")
    public void teamsGetsAnAdaptiveCard() {
        Map<String, Object> p = (Map<String, Object>) Notifier.payload("teams", "UI tests", "## x\n\nbody",
                RunSummary.get(), "https://ci/report");
        Map<String, Object> card = (Map<String, Object>) ((List<Map<String, Object>>) p.get("attachments")).get(0).get("content");
        Assert.assertEquals(card.get("type"), "AdaptiveCard");
        Assert.assertFalse(((List<?>) card.get("actions")).isEmpty(), "report link button");
    }

    @Test
    public void summaryIsWrittenAndPosted() throws Exception {
        List<String> received = new CopyOnWriteArrayList<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/hook", exchange -> {
            received.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
        });
        server.start();
        Path dir = Files.createTempDirectory("summary");
        try {
            System.setProperty("notify.webhook.url", "http://127.0.0.1:" + server.getAddress().getPort() + "/hook");
            System.setProperty("notify.on", "always");
            System.setProperty("summary.dir", dir.toString());

            Notifier.finish(RunSummary.get());

            Assert.assertTrue(Files.readString(dir.resolve("run-summary.md")).contains("passed,"));
            Map<?, ?> json = new ObjectMapper().readValue(dir.resolve("run-summary.json").toFile(), Map.class);
            Assert.assertTrue(json.containsKey("failures") && json.containsKey("flaky"), json.keySet().toString());
            Assert.assertEquals(received.size(), 1);
            Assert.assertTrue(received.get(0).contains("\"title\""), "generic format: " + received.get(0));
        } finally {
            server.stop(0);
        }
    }
}
