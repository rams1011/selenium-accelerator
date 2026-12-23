package com.accelerator.api;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/** A response from {@link ApiClient}: status, headers and body, with JSON helpers. */
public record ApiResponse(String method, String url, int status, Map<String, List<String>> headers, String body) {

    private static final ObjectMapper JSON = new ObjectMapper()
            .findAndRegisterModules()
            .configure(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

    /** Fails with the response body if the status isn't one of {@code expected}. */
    public ApiResponse expectStatus(int... expected) {
        if (Arrays.stream(expected).noneMatch(s -> s == status)) {
            throw new AssertionError(method + " " + url + " returned " + status + ", expected "
                    + Arrays.toString(expected) + ". Body: " + abbreviate(body));
        }
        return this;
    }

    public boolean isSuccess() {
        return status >= 200 && status < 300;
    }

    public JsonNode json() {
        try {
            return JSON.readTree(body == null || body.isBlank() ? "null" : body);
        } catch (IOException e) {
            throw new IllegalStateException(method + " " + url + " did not return JSON: " + abbreviate(body), e);
        }
    }

    /**
     * A value by path: {@code "id"}, {@code "customer.address.city"}, {@code "items.0.sku"}, or a JSON pointer
     * {@code "/items/0/sku"}. Fails if missing.
     */
    public String field(String path) {
        String pointer = path.startsWith("/") ? path : "/" + path.replace('.', '/');
        JsonNode node = json().at(pointer);
        if (node.isMissingNode() || node.isNull()) {
            throw new AssertionError("No '" + path + "' in the response of " + method + " " + url + ": " + abbreviate(body));
        }
        return node.isValueNode() ? node.asText() : node.toString();
    }

    /** The body as a record or POJO (unknown properties are ignored). */
    public <T> T as(Class<T> type) {
        try {
            return JSON.readValue(body, type);
        } catch (IOException e) {
            throw new IllegalStateException("Could not read the response of " + method + " " + url + " as "
                    + type.getSimpleName() + ": " + e.getMessage(), e);
        }
    }

    public String header(String name) {
        return headers.entrySet().stream().filter(e -> e.getKey() != null && e.getKey().equalsIgnoreCase(name))
                .flatMap(e -> e.getValue().stream()).findFirst().orElse(null);
    }

    static String abbreviate(String s) {
        if (s == null) {
            return "";
        }
        return s.length() > 600 ? s.substring(0, 600) + "..." : s;
    }
}
