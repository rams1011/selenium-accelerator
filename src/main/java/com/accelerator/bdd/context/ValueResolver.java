package com.accelerator.bdd.context;

/**
 * Moved to {@link com.accelerator.data.ValueResolver}; this name is kept for projects that use it.
 * <p>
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
@Deprecated(since = "1.1")
public final class ValueResolver {

    private ValueResolver() {
    }

    /** See {@link com.accelerator.data.ValueResolver#resolve(String)}. */
    public static String resolve(String input) {
        return com.accelerator.data.ValueResolver.resolve(input);
    }
}
