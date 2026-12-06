package com.accelerator.secrets;

import com.accelerator.config.ConfigManager;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * HashiCorp Vault, KV secrets engine version 2. Add {@code vault} to {@code secrets.providers} and set:
 * <pre>
 *   vault.url=https://vault.example.com      (or VAULT_ADDR)
 *   vault.token=...                          (or VAULT_TOKEN; from CI, never from a file)
 *   vault.mount=secret                       (KV mount, default "secret")
 *   vault.path=ui-tests/qa                   (the secret holding the values)
 *   vault.namespace=...                      (Vault Enterprise only, optional)
 * </pre>
 * {@code Secrets.get("app.password")} then returns the {@code app.password} key of {@code secret/ui-tests/qa}.
 * The secret is read once per run.
 */
public class VaultSecretProvider implements SecretProvider {

    private static final ObjectMapper JSON = new ObjectMapper();
    private final Map<String, JsonNode> documents = new ConcurrentHashMap<>();

    @Override
    public String name() {
        return "vault";
    }

    @Override
    public Optional<String> get(String name) {
        String path = ConfigManager.get("vault.path", "");
        if (path.isEmpty()) {
            throw new IllegalStateException("vault is in secrets.providers but vault.path is not set");
        }
        JsonNode data = documents.computeIfAbsent(path, this::read);
        JsonNode value = data.get(name);
        return value == null || value.isNull() ? Optional.empty() : Optional.of(value.asText());
    }

    private JsonNode read(String path) {
        String url = firstNonEmpty(ConfigManager.get("vault.url"), System.getenv("VAULT_ADDR"));
        String token = firstNonEmpty(ConfigManager.get("vault.token"), System.getenv("VAULT_TOKEN"));
        if (url == null || token == null) {
            throw new IllegalStateException("Vault needs vault.url (or VAULT_ADDR) and vault.token (or VAULT_TOKEN)");
        }
        SecretMasker.register(token);
        String mount = ConfigManager.get("vault.mount", "secret");
        URI uri = URI.create(url.replaceAll("/+$", "") + "/v1/" + mount + "/data/" + path.replaceAll("^/+", ""));
        HttpRequest.Builder request = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(20))
                .header("X-Vault-Token", token).GET();
        String namespace = ConfigManager.get("vault.namespace", "");
        if (!namespace.isEmpty()) {
            request.header("X-Vault-Namespace", namespace);
        }
        try {
            HttpResponse<String> response = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build()
                    .send(request.build(), HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                throw new IllegalStateException("Vault returned " + response.statusCode() + " for " + uri);
            }
            JsonNode data = JSON.readTree(response.body()).path("data").path("data");
            if (!data.isObject()) {
                throw new IllegalStateException("Vault secret " + uri + " has no data (is it a KV v2 mount?)");
            }
            return data;
        } catch (IOException e) {
            throw new IllegalStateException("Could not read Vault secret " + uri + ": " + e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while reading Vault secret " + uri, e);
        }
    }

    private static String firstNonEmpty(String a, String b) {
        return a != null && !a.isBlank() ? a : (b != null && !b.isBlank() ? b : null);
    }
}
