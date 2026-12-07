package com.accelerator.core;

import com.accelerator.data.FormData;
import com.accelerator.driver.DriverManager;

import com.accelerator.model.PageModel;
import io.qameta.allure.Allure;
import org.openqa.selenium.JavascriptExecutor;
import org.openqa.selenium.WebElement;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

/**
 * Checks that a form enforces what its page file's {@code rules:} say: each value of {@link FormData} that breaks a
 * rule is put into its field, and the field must then be invalid; the valid values must be accepted.
 *
 * <p>A field counts as invalid when the browser's constraint validation says so ({@code checkValidity()}) or the
 * app marks it {@code aria-invalid="true"} (checked after the field loses focus). A field with {@code maxLength}
 * also passes when it cuts the text at that length, as browsers do. The form is never submitted, and the fields
 * end with the valid values.
 */
public final class FormRules {

    private static final String INVALID = """
            const e = arguments[0];
            if (typeof e.blur === 'function') { e.blur(); }
            const native = typeof e.checkValidity === 'function' && !e.checkValidity();
            return native || e.getAttribute('aria-invalid') === 'true';
            """;

    private FormRules() {
    }

    /**
     * Fills the form with the valid values, then tries each broken value; returns what wasn't enforced.
     *
     * @param page    the page file
     * @param only    the element to check, or null for every field
     * @param lookup  builds the element for a name (as steps and page objects do)
     * @return one line per rule the form didn't enforce, and per valid value it rejected; empty if all is well
     */
    public static List<String> check(PageModel page, String only, Function<String, SmartElement> lookup) {
        FormData.Result data = FormData.rows(page);
        List<FormData.Field> fields = data.fields().stream()
                .filter(f -> only == null || f.element().equalsIgnoreCase(only)).toList();
        if (only != null && fields.isEmpty()) {
            throw new IllegalArgumentException("'" + only + "' is not a field of " + page.name()
                    + " (an element with a value kind, or with rules:)");
        }
        Map<String, String> valid = data.valid().byElement(data.fields());
        List<String> problems = new ArrayList<>();
        Allure.step("Fill " + page.name() + " with valid values", () ->
                data.fields().forEach(f -> put(lookup.apply(f.element()), f, valid.get(f.element()))));
        for (FormData.Row row : data.invalid()) {
            FormData.Field f = fields.stream().filter(x -> x.element().equals(row.element())).findFirst().orElse(null);
            if (f == null) {
                continue;
            }
            String bad = row.values().get(f.column());
            Allure.step("'" + f.element() + "' should reject " + show(bad) + " (" + row.rule() + ")", () -> {
                SmartElement el = lookup.apply(f.element());
                if (!put(el, f, bad)) {
                    return;   // e.g. a radio can't be unchosen, a dropdown without an empty option can't be emptied
                }
                boolean cut = f.rules().maxLength() != null && row.rule().endsWith("maxLength " + f.rules().maxLength())
                        && Optional.ofNullable(el.getValue()).orElse("").length() <= f.rules().maxLength();
                if (!cut && !invalid(el)) {
                    problems.add("'" + f.element() + "' accepts " + show(bad) + " (" + row.rule() + ")");
                }
                put(el, f, valid.get(f.element()));
            });
        }
        for (FormData.Field f : fields) {
            String v = valid.get(f.element());
            if (v != null && !v.isEmpty() && invalid(lookup.apply(f.element()))) {
                problems.add("'" + f.element() + "' rejects the valid value " + show(v));
            }
        }
        return problems;
    }

    /** As {@link #check}, failing with every problem found. */
    public static void assertEnforced(PageModel page, String only, Function<String, SmartElement> lookup) {
        List<String> problems = check(page, only, lookup);
        if (!problems.isEmpty()) {
            throw new AssertionError((only == null ? page.name() : "'" + only + "'") + " does not enforce its rules:\n  "
                    + String.join("\n  ", problems));
        }
    }

    /**
     * Sets a value. Empty clears a field, or picks a select's empty option ("Choose ..."). Returns false if the value
     * can't be put (a radio can't be unchosen; a dropdown without an empty option can't be emptied).
     */
    private static boolean put(SmartElement el, FormData.Field f, String value) {
        if (value != null && !value.isEmpty()) {
            FormFiller.set(el, value);   // a text field is typed into, so minlength and maxlength apply as for a person
            return true;
        }
        return switch (f.kind()) {
            case FIELD -> {
                el.clearAndType("");
                yield true;
            }
            case DROPDOWN -> Boolean.TRUE.equals(((JavascriptExecutor) DriverManager.getDriver()).executeScript(EMPTY_OPTION,
                    el.element()));
            default -> false;
        };
    }

    /** Picks a select's option with an empty value, if it has one. */
    private static final String EMPTY_OPTION = """
            const s = arguments[0];
            if (!s.options) { return false; }
            const i = Array.from(s.options).findIndex(o => o.value === '');
            if (i < 0) { return false; }
            s.selectedIndex = i;
            s.dispatchEvent(new Event('input', { bubbles: true }));
            s.dispatchEvent(new Event('change', { bubbles: true }));
            return true;
            """;

    private static boolean invalid(SmartElement el) {
        WebElement raw = el.element();
        return Boolean.TRUE.equals(((JavascriptExecutor) DriverManager.getDriver()).executeScript(INVALID, raw));
    }

    private static String show(String v) {
        return v == null || v.isEmpty() ? "an empty value" : "'" + v + "'";
    }
}
