package com.accelerator.driver;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Waits until a Selenium Grid reports "ready" (hub up and at least one node registered).
 * In CI the Grid containers and the test JVM start at the same time; without this the first
 * tests fail with connection errors. Checked once per Grid URL per JVM.
 */
public final class GridStatus {

    private static final Logger LOG = LoggerFactory.getLogger(GridStatus.class);
    private static final Set<String> READY = ConcurrentHashMap.newKeySet();
    private static final ObjectMapper JSON = new ObjectMapper();

    private GridStatus() {
    }

    public static void waitUntilReady(String gridUrl, int timeoutSeconds) {
        if (READY.contains(gridUrl)) {
            return;
        }
        synchronized (GridStatus.class) {
            if (READY.contains(gridUrl)) {
                return;
            }
            String statusUrl = gridUrl.replaceAll("/+$", "") + "/status";
            HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
            long deadline = System.currentTimeMillis() + timeoutSeconds * 1000L;
            String last = "no response";
            boolean logged = false;
            while (System.currentTimeMillis() < deadline) {
                try {
                    HttpResponse<String> r = http.send(
                            HttpRequest.newBuilder(URI.create(statusUrl)).timeout(Duration.ofSeconds(5)).GET().build(),
                            HttpResponse.BodyHandlers.ofString());
                    JsonNode value = JSON.readTree(r.body()).path("value");
                    if (value.path("ready").asBoolean(false)) {
                        LOG.info("Selenium Grid ready at {} ({} node(s))", gridUrl, value.path("nodes").size());
                        READY.add(gridUrl);
                        return;
                    }
                    last = value.path("message").asText("not ready");
                } catch (Exception e) {
                    last = e.getClass().getSimpleName() + ": " + e.getMessage();
                }
                if (!logged) {
                    LOG.info("Waiting up to {}s for Selenium Grid at {} ...", timeoutSeconds, gridUrl);
                    logged = true;
                }
                sleep(2000);
            }
            throw new IllegalStateException("Selenium Grid at " + gridUrl + " not ready after " + timeoutSeconds
                    + "s (last status: " + last + "). Start it with: docker compose -f docker/docker-compose.grid.yml up -d");
        }
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
