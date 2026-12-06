package com.accelerator.secrets;

import com.accelerator.config.ConfigManager;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.ServiceLoader;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Reads secrets (passwords, API tokens, TOTP keys) from the configured stores, in order, and registers every value
 * with {@link SecretMasker} so it never shows in reports or logs.
 * <pre>
 *   String token = Secrets.get("api.token");          // in code
 *   When I enter the secret "${secret:app.password}" into "Password"     # in a feature
 * </pre>
 * {@code secrets.providers} (default {@code config,file}) lists the stores to try:
 * <ul>
 *   <li>{@code config}: {@code -Dapp.password=...}, the environment variable {@code UI_APP_PASSWORD}, or a property
 *       file (keep real secrets out of files).</li>
 *   <li>{@code file}: the file {@code <secrets.dir>/app.password}, e.g. a Docker or Kubernetes secret mount.</li>
 *   <li>{@code vault}: HashiCorp Vault KV v2, see {@link VaultSecretProvider}.</li>
 *   <li>your own {@link SecretProvider}, registered through ServiceLoader.</li>
 * </ul>
 */
public final class Secrets {

    private static final Map<String, String> CACHE = new ConcurrentHashMap<>();
    private static volatile List<SecretProvider> providers;

    private Secrets() {
    }

    /** The secret, from the first store that has it. */
    public static String get(String name) {
        return find(name).orElseThrow(() -> new IllegalStateException("No secret '" + name + "' in "
                + names() + ". Set it as an environment variable " + ConfigManager.envName(name)
                + ", in a file under secrets.dir, or in your secret store."));
    }

    /** The secret, or empty if no store has it. */
    public static Optional<String> find(String name) {
        String cached = CACHE.get(name);
        if (cached != null) {
            return Optional.of(cached);
        }
        for (SecretProvider provider : providers()) {
            Optional<String> value = provider.get(name).filter(v -> !v.isEmpty());
            if (value.isPresent()) {
                SecretMasker.register(value.get());
                CACHE.put(name, value.get());
                return value;
            }
        }
        return Optional.empty();
    }

    /** For tests of the framework itself. */
    static void reset() {
        CACHE.clear();
        providers = null;
    }

    private static List<String> names() {
        return providers().stream().map(SecretProvider::name).toList();
    }

    private static List<SecretProvider> providers() {
        List<SecretProvider> p = providers;
        if (p == null) {
            Map<String, SecretProvider> available = new LinkedHashMap<>();
            available.put("config", new ConfigProvider());
            available.put("file", new FileProvider());
            available.put("vault", new VaultSecretProvider());
            ServiceLoader.load(SecretProvider.class).forEach(sp -> available.put(sp.name(), sp));
            List<SecretProvider> chosen = new ArrayList<>();
            for (String n : Arrays.stream(ConfigManager.get("secrets.providers", "config,file").split(","))
                    .map(String::trim).filter(s -> !s.isEmpty()).toList()) {
                SecretProvider sp = available.get(n);
                if (sp == null) {
                    throw new IllegalStateException("Unknown secret provider '" + n + "' in secrets.providers. Known: "
                            + available.keySet());
                }
                chosen.add(sp);
            }
            providers = p = List.copyOf(chosen);
        }
        return p;
    }

    /** -Dname, UI_NAME, or a property file. */
    static final class ConfigProvider implements SecretProvider {
        @Override
        public String name() {
            return "config";
        }

        @Override
        public Optional<String> get(String name) {
            return Optional.ofNullable(ConfigManager.get(name));
        }
    }

    /** One file per secret: {@code <secrets.dir>/<name>}, trailing newline removed. */
    static final class FileProvider implements SecretProvider {
        @Override
        public String name() {
            return "file";
        }

        @Override
        public Optional<String> get(String name) {
            String dir = ConfigManager.get("secrets.dir", "");
            if (dir.isEmpty()) {
                return Optional.empty();
            }
            Path file = Path.of(dir).resolve(name).normalize();
            if (!file.startsWith(Path.of(dir).normalize()) || !Files.isRegularFile(file)) {
                return Optional.empty();
            }
            try {
                return Optional.of(Files.readString(file, StandardCharsets.UTF_8).strip());
            } catch (IOException e) {
                throw new IllegalStateException("Could not read secret file " + file, e);
            }
        }
    }
}
