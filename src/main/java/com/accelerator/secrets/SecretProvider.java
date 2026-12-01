package com.accelerator.secrets;

import java.util.Optional;

/**
 * A source of secrets, such as HashiCorp Vault, Azure Key Vault or AWS Secrets Manager.
 *
 * <p>Built in: {@code config} (system properties, {@code UI_*} environment variables, property files),
 * {@code file} (one file per secret in {@code secrets.dir}, as Docker and Kubernetes mount them) and
 * {@code vault} (HashiCorp Vault KV). To add another store, implement this interface, list the class in
 * {@code META-INF/services/com.accelerator.secrets.SecretProvider} and add its {@link #name()} to
 * {@code secrets.providers}.
 */
public interface SecretProvider {

    /** The name used in {@code secrets.providers}, e.g. "vault". */
    String name();

    /** The secret, or empty if this store doesn't have it (the next provider is tried). */
    Optional<String> get(String name);
}
