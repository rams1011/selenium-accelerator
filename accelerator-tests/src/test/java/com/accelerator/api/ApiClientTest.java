package com.accelerator.api;

import com.accelerator.data.Cleanup;
import com.accelerator.secrets.SecretMasker;
import com.sun.net.httpserver.HttpServer;
import org.testng.Assert;
import org.testng.annotations.AfterClass;
import org.testng.annotations.BeforeClass;
import org.testng.annotations.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

/** ApiClient and Cleanup against a local HTTP server. */
public class ApiClientTest {

    private HttpServer server;
    private String base;
    private final List<String> requests = new CopyOnWriteArrayList<>();

    @BeforeClass
    public void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/customers", exchange -> {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            requests.add(exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath() + " "
                    + exchange.getRequestHeaders().getFirst("Authorization") + " " + body);
            String response;
            int status;
            switch (exchange.getRequestMethod()) {
                case "POST" -> {
                    status = 201;
                    response = "{\"id\":\"c-1\",\"address\":{\"city\":\"Pune\"},\"items\":[{\"sku\":\"A1\"}]}";
                }
                case "DELETE" -> {
                    status = exchange.getRequestURI().getPath().endsWith("broken") ? 500 : 204;
                    response = "";
                }
                default -> {
                    status = 404;
                    response = "{\"error\":\"not found\"}";
                }
            }
            byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
            if (bytes.length > 0) {
                exchange.getResponseBody().write(bytes);
            }
            exchange.close();
        });
        server.start();
        base = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterClass(alwaysRun = true)
    public void stop() {
        server.stop(0);
    }

    @Test
    public void postsJsonAndReadsFields() {
        ApiClient api = ApiClient.create(base).bearer("unit-bearer-token");
        ApiResponse r = api.post("/api/customers", Map.of("name", "Ada")).expectStatus(201);
        Assert.assertEquals(r.field("id"), "c-1");
        Assert.assertEquals(r.field("address.city"), "Pune");
        Assert.assertEquals(r.field("items.0.sku"), "A1");
        Assert.assertEquals(r.field("/items/0/sku"), "A1");
        Assert.assertTrue(requests.stream().anyMatch(q -> q.startsWith("POST /api/customers Bearer unit-bearer-token {\"name\":\"Ada\"}")));
        Assert.assertEquals(SecretMasker.mask("Bearer unit-bearer-token"), "Bearer " + SecretMasker.MASK);
    }

    @Test
    public void unexpectedStatusShowsTheBody() {
        AssertionError e = Assert.expectThrows(AssertionError.class,
                () -> ApiClient.create(base).get("/api/customers/x").expectStatus(200));
        Assert.assertTrue(e.getMessage().contains("returned 404") && e.getMessage().contains("not found"), e.getMessage());
    }

    @Test
    public void cleanupRunsNewestFirstAndSurvivesFailures() {
        ApiClient api = ApiClient.create(base);
        List<String> order = new ArrayList<>();
        Cleanup.register("first", () -> order.add("first"));
        Cleanup.register("broken delete", () -> api.delete("/api/customers/broken").expectStatus(204));
        Cleanup.register("last", () -> order.add("last"));
        Assert.assertEquals(Cleanup.pending(), 3);

        List<String> failed = Cleanup.runAll();

        Assert.assertEquals(order, List.of("last", "first"));
        Assert.assertEquals(failed, List.of("broken delete"));
        Assert.assertEquals(Cleanup.pending(), 0);
    }
}
