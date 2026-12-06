package com.accelerator.auth;

import com.accelerator.config.ConfigManager;
import com.accelerator.secrets.SecretMasker;
import com.accelerator.secrets.Secrets;

import java.util.Optional;

/**
 * A test user, looked up by a short alias so tests never contain account names or passwords:
 * <pre>
 *   users.admin.username=qa-admin@example.com        (config; not a secret)
 *   users.admin.password                             (secret: UI_USERS_ADMIN_PASSWORD, secrets.dir or Vault)
 *   users.admin.totp                                 (secret, optional: Base32 key for one-time codes)
 * </pre>
 * The alias is part of the key, so {@code Credentials.of("admin")} reads {@code users.admin.*}.
 */
public record Credentials(String alias, String username, String password, String totpSecret) {

    public Credentials {
        SecretMasker.register(password);
        SecretMasker.register(totpSecret);
    }

    public static Credentials of(String alias) {
        String prefix = "users." + alias + ".";
        String username = ConfigManager.get(prefix + "username");
        if (username == null || username.isEmpty()) {
            throw new IllegalStateException("No test user '" + alias + "': set " + prefix + "username in the config"
                    + " and the secret " + prefix + "password (e.g. environment variable "
                    + ConfigManager.envName(prefix + "password") + ")");
        }
        return new Credentials(alias, username, Secrets.get(prefix + "password"),
                Secrets.find(prefix + "totp").orElse(null));
    }

    public Optional<String> oneTimeCode() {
        return totpSecret == null ? Optional.empty() : Optional.of(Totp.freshCode(totpSecret, 5));
    }

    @Override
    public String toString() {
        return "Credentials[" + alias + ", " + username + "]";   // never the password
    }
}
