package com.accelerator.api;

import com.accelerator.config.ConfigManager;
import com.accelerator.secrets.SecretMasker;
import com.accelerator.secrets.Secrets;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import io.qameta.allure.Allure;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * A small HTTP client for preparing and removing test data through the application's API, which is faster and
 * steadier than doing it through the UI. Every call is an Allure step with the request and response attached
 * (secrets masked).
 * <pre>
 *   ApiClient api = ApiClient.create().bearer(Secrets.get("api.token"));
 *   String id = api.post("/api/customers", Map.of("name", RunContext.uniqueName("UI customer")))
 *                  .expectStatus(201).field("id");
 *   Cleanup.register("Delete customer " + id, () -> api.delete("/api/customers/" + id).expectStatus(204, 404));
 * </pre>
 * Settings: {@code api.base.url} (default {@code base.url}), {@code api.timeout.seconds} (30),
 * {@code api.token} read from the secret stores when set ({@code bearer} added automatically), and
 * {@code api.header.<Name>=value} for fixed headers.
 */
public final class ApiClient {

    private static final ObjectMapper JSON = new ObjectMapper().findAndRegisterModules()
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(15))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    private final String baseUrl;
    private final Map<String, String> headers = new LinkedHashMap<>();
    private Duration timeout = Duration.ofSeconds(ConfigManager.getInt("api.timeout.seconds", 30));

    private ApiClient(String baseUrl) {
        this.baseUrl = baseUrl == null ? "" : baseUrl.replaceAll("/+$", "");
        headers.put("Accept", "application/json");
        ConfigManager.withPrefix("api.header.").forEach(headers::put);
        Secrets.find("api.token").ifPresent(this::bearer);
    }

    /** A client for {@code api.base.url}, or {@code base.url} if that isn't set. */
    public static ApiClient create() {
        return new ApiClient(ConfigManager.get("api.base.url", ConfigManager.baseUrl()));
    }

    public static ApiClient create(String baseUrl) {
        return new ApiClient(baseUrl);
    }

    public ApiClient header(String name, String value) {
        headers.put(name, value);
        if (SecretMasker.isSecretName(name)) {
            SecretMasker.register(value);
        }
        return this;
    }

    public ApiClient bearer(String token) {
        SecretMasker.register(token);
        headers.put("Authorization", "Bearer " + token);
        return this;
    }

    public ApiClient basic(String user, String password) {
        SecretMasker.register(password);
        String encoded = Base64.getEncoder().encodeToString((user + ":" + password).getBytes(StandardCharsets.UTF_8));
        SecretMasker.register(encoded);
        headers.put("Authorization", "Basic " + encoded);
        return this;
    }

    public ApiClient timeout(Duration value) {
        this.timeout = value;
        return this;
    }

    public ApiResponse get(String path) {
        return send("GET", path, null);
    }

    public ApiResponse delete(String path) {
        return send("DELETE", path, null);
    }

    /** {@code body}: a String (sent as is) or any object (sent as JSON). */
    public ApiResponse post(String path, Object body) {
        return send("POST", path, body);
    }

    public ApiResponse put(String path, Object body) {
        return send("PUT", path, body);
    }

    public ApiResponse patch(String path, Object body) {
        return send("PATCH", path, body);
    }

    public ApiResponse send(String method, String path, Object body) {
        String url = path.matches("^https?://.*") ? path : baseUrl + (path.startsWith("/") ? path : "/" + path);
        String payload = body == null ? null : body instanceof String s ? s : toJson(body);
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(url)).timeout(timeout)
                .method(method, payload == null ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofString(payload, StandardCharsets.UTF_8));
        headers.forEach(request::header);
        if (payload != null && headers.keySet().stream().noneMatch("Content-Type"::equalsIgnoreCase)) {
            request.header("Content-Type", "application/json");
        }
        ApiResponse[] result = new ApiResponse[1];
        Allure.step(method + " " + url, () -> {
            if (payload != null) {
                Allure.addAttachment("Request body", "application/json", SecretMasker.mask(payload));
            }
            HttpResponse<String> response;
            try {
                response = HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            } catch (IOException e) {
                throw new IllegalStateException(method + " " + url + " failed: " + e.getMessage(), e);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(method + " " + url + " was interrupted", e);
            }
            result[0] = new ApiResponse(method, url, response.statusCode(), response.headers().map(), response.body());
            Allure.addAttachment("Response " + response.statusCode(), "application/json",
                    SecretMasker.mask(ApiResponse.abbreviate(response.body())));
        });
        return result[0];
    }

    private static String toJson(Object body) {
        try {
            return JSON.writeValueAsString(body);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Could not write the request body as JSON: " + e.getMessage(), e);
        }
    }
}
