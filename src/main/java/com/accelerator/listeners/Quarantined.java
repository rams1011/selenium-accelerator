package com.accelerator.listeners;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * A known-flaky or known-broken test that should keep running but must not fail the build while it is being
 * fixed. A failure is reported as skipped with the reason; a pass is reported normally. After {@link #until()}
 * the quarantine ends and failures count again, so it can't be forgotten.
 * <pre>
 *   &#64;Quarantined(reason = "JIRA-123: export times out on the shared environment", until = "2027-01-31")
 *   &#64;Test public void exportsOrders() { ... }
 * </pre>
 * Without code changes: list tests in {@code quarantine.tests} ({@code LoginTest#lockout,ReportsTest}), or tag a
 * scenario {@code @quarantine}.
 */
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.METHOD, ElementType.TYPE})
public @interface Quarantined {

    /** Why, with a ticket reference. Shown in the report and the run summary. */
    String reason();

    /** Last day of the quarantine, yyyy-MM-dd. Empty means no end date (not recommended). */
    String until() default "";
}
