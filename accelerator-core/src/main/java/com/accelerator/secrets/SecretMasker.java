package com.accelerator.secrets;

import com.accelerator.config.ConfigManager;

import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Keeps secrets out of reports and logs. Two rules:
 * <ul>
 *   <li><b>By value</b>: every secret the framework handles is registered (values from {@link Secrets}, config keys
 *       that look like secrets, {@code typeSecret} text, data columns named like secrets) and replaced by
 *       {@value #MASK} wherever it appears: Allure steps, parameters and attachments, page sources and log lines.</li>
 *   <li><b>By name</b>: a parameter, column or config key whose name contains one of {@code report.mask.keys}
 *       (default: password, passwd, pwd, secret, token, apikey, api_key, authorization, credential, otp, totp)
 *       is masked whatever its value.</li>
 * </ul>
 */
public final class SecretMasker {

    public static final String MASK = "******";
    private static final String DEFAULT_KEYS =
            "password,passwd,pwd,secret,token,apikey,api_key,api.key,authorization,credential,otp,totp,private.key";
    /** Shorter values are not masked by value: masking "1" or "ab" everywhere would destroy reports. */
    private static final int MIN_LENGTH = 4;

    private static final Set<String> VALUES = ConcurrentHashMap.newKeySet();
    private static volatile List<String> keys;
    private static volatile Pattern keyValuePattern;

    private SecretMasker() {
    }

    /** Registers a secret value so it is masked everywhere from now on. */
    public static void register(String value) {
        if (value != null && value.trim().length() >= MIN_LENGTH) {
            VALUES.add(value.trim());
        }
    }

    /** Registers {@code value} if {@code name} looks like a secret (password, token, ...). */
    public static void registerIfSecret(String name, String value) {
        // auth.* settings hold element names ("auth.password=Password"), not secrets: masking them would hide the
        // word "Password" in every step, log line and test name
        if (name != null && !name.equals("report.mask.keys") && !name.startsWith("auth.") && isSecretName(name)) {
            register(value);
        }
    }

    /** True if the name contains one of the configured secret words (case-insensitive). */
    public static boolean isSecretName(String name) {
        if (name == null) {
            return false;
        }
        String n = name.toLowerCase(Locale.ROOT);
        return keys().stream().anyMatch(n::contains);
    }

    /** Masks registered secret values and {@code secretName=value} / {@code "secretName": "value"} pairs. */
    public static String mask(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        String out = text;
        // Longest first, so a secret containing another secret is masked whole.
        for (String secret : VALUES.stream().sorted(Comparator.comparingInt(String::length).reversed()).toList()) {
            if (out.contains(secret)) {
                out = out.replace(secret, MASK);
            }
        }
        Matcher m = keyValuePattern().matcher(out);
        if (m.find()) {
            out = m.replaceAll(r -> Matcher.quoteReplacement(r.group(1) + MASK));
        }
        return out;
    }

    /** The value to show for a named parameter: fully masked if the name is a secret name, else {@link #mask}. */
    public static String maskNamed(String name, String value) {
        if (value == null) {
            return null;
        }
        return isSecretName(name) && !value.isEmpty() ? MASK : mask(value);
    }

    /** For tests of the framework itself. */
    static void reset() {
        VALUES.clear();
        keys = null;
        keyValuePattern = null;
    }

    private static List<String> keys() {
        List<String> k = keys;
        if (k == null) {
            String configured = ConfigManager.get("report.mask.keys", DEFAULT_KEYS);
            k = Arrays.stream(configured.split(","))
                    .map(s -> s.trim().toLowerCase(Locale.ROOT)).filter(s -> !s.isEmpty()).toList();
            keys = k;
        }
        return k;
    }

    /**
     * name=value (in "{user=x, password=y}" or "password=y&amp;x=1") and "name": "value" (JSON), where name contains a
     * secret word. Group 1 is everything up to the value.
     */
    private static Pattern keyValuePattern() {
        Pattern p = keyValuePattern;
        if (p == null) {
            String words = String.join("|", keys().stream().map(Pattern::quote).toList());
            p = Pattern.compile(
                    "(\"?[\\w.-]*(?:" + words + ")[\\w.-]*\"?\\s*(?:=|:)\\s*\"?)(?!\\*{6})[^\",}&\\s\\]]+",
                    Pattern.CASE_INSENSITIVE);
            keyValuePattern = p;
        }
        return p;
    }
}
