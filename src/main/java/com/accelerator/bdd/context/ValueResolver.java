package com.accelerator.bdd.context;

import com.accelerator.config.ConfigManager;

import java.security.SecureRandom;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Expands placeholders in any step argument:
 * <pre>
 *   ${orderId}              variable stored earlier with "I store ... as "orderId""
 *   ${config:base.url}      value from configuration
 *   ${env:USER_PASSWORD}    environment variable (keep secrets out of feature files)
 *   ${secret:app.password}  from the secret stores in secrets.providers; masked in reports and logs
 *   ${run.id}               the same id for the whole run, e.g. for naming and cleaning up test data
 *   ${fake:fullName}        realistic fake data: fullName, email (unique), phone, city, iban, sentence, number:6,
 *                           or a Datafaker expression such as ${fake:Address.streetName} (see Fake)
 *   ${random.email}         unique e-mail address
 *   ${random.uuid}          UUID
 *   ${random.alpha:8}       8 random letters
 *   ${random.number:5}      5 random digits
 *   ${today}                today's date, yyyy-MM-dd
 *   ${today:dd/MM/yyyy}     today's date in a custom format
 *   ${today+7:dd/MM/yyyy}   date offset in days (also today-3)
 * </pre>
 */
public final class ValueResolver {

    private static final Pattern PLACEHOLDER = Pattern.compile("\\$\\{([^}]+)}");
    private static final Pattern TODAY = Pattern.compile("today([+-]\\d+)?(?::(.+))?");
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String LETTERS = "abcdefghijklmnopqrstuvwxyz";

    private ValueResolver() {
    }

    public static String resolve(String input) {
        if (input == null || !input.contains("${")) {
            return input;
        }
        Matcher m = PLACEHOLDER.matcher(input);
        StringBuilder out = new StringBuilder();
        while (m.find()) {
            m.appendReplacement(out, Matcher.quoteReplacement(expand(m.group(1).trim())));
        }
        m.appendTail(out);
        return out.toString();
    }

    private static String expand(String token) {
        ScenarioContext ctx = ScenarioContext.get();
        if (ctx.hasVar(token)) {
            return ctx.var(token);
        }
        if (token.startsWith("config:")) {
            return required(ConfigManager.get(token.substring(7)), token);
        }
        if (token.startsWith("env:")) {
            String value = required(System.getenv(token.substring(4)), token);
            com.accelerator.secrets.SecretMasker.registerIfSecret(token, value);
            return value;
        }
        if (token.startsWith("secret:")) {
            return com.accelerator.secrets.Secrets.get(token.substring(7).trim());
        }
        if (token.startsWith("fake:")) {
            return com.accelerator.data.Fake.value(token.substring(5).trim());
        }
        if (token.equals("run.id")) {
            return com.accelerator.data.RunContext.id();
        }
        switch (token) {
            case "random.email":
                return "user." + System.currentTimeMillis() + "." + alpha(4) + "@example.com";
            case "random.uuid":
                return UUID.randomUUID().toString();
            default:
                break;
        }
        if (token.startsWith("random.alpha")) {
            return alpha(length(token, 8));
        }
        if (token.startsWith("random.number")) {
            return digits(length(token, 6));
        }
        Matcher t = TODAY.matcher(token);
        if (t.matches()) {
            LocalDate date = LocalDate.now();
            if (t.group(1) != null) {
                date = date.plusDays(Long.parseLong(t.group(1)));
            }
            String pattern = t.group(2) == null ? "yyyy-MM-dd" : t.group(2);
            return date.format(DateTimeFormatter.ofPattern(pattern));
        }
        throw new IllegalArgumentException("Unknown placeholder ${" + token + "}. "
                + "Store it first with 'I store the text of \"...\" as \"" + token + "\"'.");
    }

    private static String required(String value, String token) {
        if (value == null) {
            throw new IllegalArgumentException("Placeholder ${" + token + "} has no value");
        }
        return value;
    }

    private static int length(String token, int def) {
        int colon = token.indexOf(':');
        return colon < 0 ? def : Integer.parseInt(token.substring(colon + 1).trim());
    }

    private static String alpha(int n) {
        StringBuilder sb = new StringBuilder(n);
        for (int i = 0; i < n; i++) {
            sb.append(LETTERS.charAt(RANDOM.nextInt(LETTERS.length())));
        }
        return sb.toString();
    }

    private static String digits(int n) {
        StringBuilder sb = new StringBuilder(n);
        sb.append(1 + RANDOM.nextInt(9)); // no leading zero
        for (int i = 1; i < n; i++) {
            sb.append(RANDOM.nextInt(10));
        }
        return sb.toString();
    }
}
