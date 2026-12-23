package com.accelerator.data;

import com.accelerator.model.ElementModel;
import com.accelerator.model.Kind;
import com.accelerator.model.PageModel;
import com.accelerator.model.Rules;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Test data made from a page file's {@code rules:}: one valid row, and one row per rule that breaks just that rule
 * (the other fields keep their valid values).
 * <pre>
 *   key                 expect   rule
 *   valid               valid
 *   Email empty         invalid  Email: required
 *   Username too short  invalid  Username: minLength 3
 *   Zip wrong format    invalid  Zip: pattern [0-9]{6}
 *   Age below min       invalid  Age: min 18
 * </pre>
 * The fields are the page's own elements that take a value ({@code kind} field, dropdown, checkbox, radio; an
 * element with rules but no kind counts as a field). A column is named by the element's {@code data:}, or the
 * element's name. Values are guessed from the name ("Email" gets an e-mail address), then made to fit the rules.
 * Read-only fields and file inputs are left out.
 *
 * <p>Used by {@code accelerator data} (writes {@code testdata/<page>.csv}), "I fill in the form with valid data"
 * and the "should enforce its rules" checks.
 */
public final class FormData {

    /** The columns before the fields': the row's key, valid or invalid, and the rule a row breaks. */
    public static final List<String> INFO_COLUMNS = List.of("key", "expect", "rule");

    private static final Pattern ISO_DATE = Pattern.compile("\\d{4}-\\d{2}-\\d{2}");
    /** Tried in order for a value that breaks a pattern; the first the pattern rejects is used. */
    private static final List<String> WRONG_FORMATS = List.of("x", "-", "abc", "123", "a b", "!@#", "x1", "1x");

    private FormData() {
    }

    /** One field: its element and the column its value goes in. */
    public record Field(String element, String column, Kind kind, Rules rules) {
    }

    /**
     * One row.
     *
     * @param key     "valid", or the field and the rule broken ("Email empty")
     * @param valid   true for the valid row
     * @param rule    the rule this row breaks ("Email: required"); "" for the valid row
     * @param element the element whose value breaks the rule; null for the valid row
     * @param values  column -> value; an empty value leaves the field as it is (or empty, for a new form)
     */
    public record Row(String key, boolean valid, String rule, String element, Map<String, String> values) {

        /** The row as a CSV line's cells: key, expect, rule, then the values in column order. */
        public List<String> cells(List<Field> fields) {
            List<String> out = new ArrayList<>(List.of(key, valid ? "valid" : "invalid", rule));
            fields.forEach(f -> out.add(values.getOrDefault(f.column(), "")));
            return out;
        }

        /** The same values keyed by element name, for filling the form directly. */
        public Map<String, String> byElement(List<Field> fields) {
            Map<String, String> out = new LinkedHashMap<>();
            fields.forEach(f -> out.put(f.element(), values.getOrDefault(f.column(), "")));
            return out;
        }
    }

    /** The rows, and what couldn't be made (a pattern too hard to fill, for example). */
    public record Result(List<Field> fields, List<Row> rows, List<String> notes) {

        public Row valid() {
            return rows.get(0);
        }

        public List<Row> invalid() {
            return rows.subList(1, rows.size());
        }

        /** The rows as CSV text, with a comment line on top. */
        public String csv(String comment) {
            StringBuilder sb = new StringBuilder();
            if (comment != null && !comment.isBlank()) {
                comment.lines().forEach(l -> sb.append("# ").append(l).append('\n'));
            }
            List<String> header = new ArrayList<>(INFO_COLUMNS);
            fields.forEach(f -> header.add(f.column()));
            sb.append(csvLine(header));
            rows.forEach(r -> sb.append(csvLine(r.cells(fields))));
            return sb.toString();
        }
    }

    /** The page's fields, in file order. */
    public static List<Field> fields(PageModel page) {
        List<Field> out = new ArrayList<>();
        page.elements().forEach((name, e) -> {
            Kind kind = kindOf(e);
            if (kind != null && kind != Kind.FILE && !e.rules().isReadonly()) {
                out.add(new Field(name, e.data() != null ? e.data() : name, kind, e.rules()));
            }
        });
        return out;
    }

    /** The valid row and one row per rule. */
    public static Result rows(PageModel page) {
        List<Field> fields = fields(page);
        List<String> notes = new ArrayList<>();
        Map<String, String> valid = new LinkedHashMap<>();
        for (Field f : fields) {
            String v = validValue(f, notes);
            valid.put(f.column(), v == null ? "" : v);
        }
        List<Row> rows = new ArrayList<>();
        rows.add(new Row("valid", true, "", null, valid));
        for (Field f : fields) {
            for (Broken b : broken(f, valid.get(f.column()))) {
                Map<String, String> values = new LinkedHashMap<>(valid);
                values.put(f.column(), b.value);
                rows.add(new Row(f.column() + " " + b.what, false, f.column() + ": " + b.rule, f.element(), values));
            }
        }
        return new Result(fields, rows, notes);
    }

    // ------------------------------------------------------------------ valid values

    private static Kind kindOf(ElementModel e) {
        if (e.kind() != null) {
            return e.kind().takesValue() ? e.kind() : null;
        }
        if (e.rules().isEmpty()) {
            return null;   // a plain element: not known to be a field
        }
        return e.rules().options().isEmpty() ? Kind.FIELD : Kind.DROPDOWN;
    }

    static String validValue(Field f, List<String> notes) {
        Rules r = f.rules();
        return switch (f.kind()) {
            case DROPDOWN -> r.options().isEmpty() ? null : r.options().get(0);
            // every radio of a required group is clicked in turn: the last stays chosen
            case CHECKBOX, RADIO -> r.isRequired() ? "true" : null;
            default -> fieldValue(f, notes);
        };
    }

    private static String fieldValue(Field f, List<String> notes) {
        Rules r = f.rules();
        BigDecimal min = number(r.min());
        BigDecimal max = number(r.max());
        if (min != null || max != null) {
            return between(min, max).toPlainString();
        }
        LocalDate from = date(r.min());
        LocalDate to = date(r.max());
        if (from != null || to != null) {
            if (from != null && to != null) {
                return from.plusDays((to.toEpochDay() - from.toEpochDay()) / 2).toString();
            }
            return from != null ? from.plusDays(1).toString() : to.minusDays(1).toString();
        }
        String hint = f.column().equals(f.element()) ? f.element() : f.column() + " " + f.element();
        String v = String.valueOf(Fake.guess(hint, String.class, String.class));
        if (fits(v, r)) {
            return v;
        }
        if (r.pattern() != null) {
            for (int i = 0; i < 50; i++) {
                String candidate;
                try {
                    candidate = Fake.faker().regexify(i < 25 ? bounded(r.pattern()) : r.pattern());
                } catch (RuntimeException e) {
                    break;   // a pattern Datafaker can't fill (look-arounds, ...)
                }
                if (fits(candidate, r)) {
                    return candidate;
                }
            }
            notes.add(f.element() + ": no value found that matches the pattern " + r.pattern() + "; fill in the valid row by hand");
            return null;
        }
        return fitLength(v, r);
    }

    /** The pattern with {@code +} and {@code *} limited to 8 repeats, so a generated value stays short. */
    static String bounded(String pattern) {
        StringBuilder sb = new StringBuilder();
        boolean inClass = false;
        for (int i = 0; i < pattern.length(); i++) {
            char c = pattern.charAt(i);
            if (c == '\\' && i + 1 < pattern.length()) {
                sb.append(c).append(pattern.charAt(++i));
                continue;
            }
            if (c == '[') {
                inClass = true;
            } else if (c == ']') {
                inClass = false;
            }
            if (!inClass && c == '+') {
                sb.append("{1,8}");
            } else if (!inClass && c == '*') {
                sb.append("{0,8}");
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    private static boolean fits(String v, Rules r) {
        return (r.pattern() == null || v.matches(r.pattern()))
                && (r.minLength() == null || v.length() >= r.minLength())
                && (r.maxLength() == null || v.length() <= r.maxLength());
    }

    /** Pads with letters or cuts the text to fit minLength and maxLength. */
    private static String fitLength(String v, Rules r) {
        StringBuilder sb = new StringBuilder(v);
        int min = r.minLength() == null ? 0 : r.minLength();
        while (sb.length() < min) {
            sb.append((char) ('a' + sb.length() % 26));
        }
        String out = sb.toString();
        return r.maxLength() != null && out.length() > r.maxLength() ? out.substring(0, r.maxLength()) : out;
    }

    private static BigDecimal between(BigDecimal min, BigDecimal max) {
        if (min != null && max != null) {
            BigDecimal mid = min.add(max).divide(BigDecimal.valueOf(2), 0, RoundingMode.FLOOR);
            return mid.compareTo(min) >= 0 ? mid : min;
        }
        return min != null ? min.add(BigDecimal.ONE) : max.subtract(BigDecimal.ONE);
    }

    // ------------------------------------------------------------------ broken values

    private record Broken(String what, String rule, String value) {
    }

    private static List<Broken> broken(Field f, String valid) {
        Rules r = f.rules();
        List<Broken> out = new ArrayList<>();
        if (r.isRequired()) {
            out.add(new Broken(f.kind() == Kind.CHECKBOX ? "not ticked" : "empty", "required",
                    f.kind() == Kind.CHECKBOX ? "false" : ""));
        }
        if (f.kind() != Kind.FIELD) {
            return out;
        }
        String base = valid == null || valid.isEmpty() ? "abcdefghij" : valid;
        if (r.minLength() != null && r.minLength() > 1) {
            out.add(new Broken("too short", "minLength " + r.minLength(), repeat(base, r.minLength() - 1)));
        }
        if (r.maxLength() != null) {
            out.add(new Broken("too long", "maxLength " + r.maxLength(), repeat(base, r.maxLength() + 1)));
        }
        if (r.pattern() != null) {
            WRONG_FORMATS.stream().filter(w -> !w.matches(r.pattern())).findFirst()
                    .ifPresent(w -> out.add(new Broken("wrong format", "pattern " + r.pattern(), w)));
        }
        BigDecimal min = number(r.min());
        BigDecimal max = number(r.max());
        LocalDate from = date(r.min());
        LocalDate to = date(r.max());
        if (min != null) {
            out.add(new Broken("below min", "min " + r.min(), min.subtract(BigDecimal.ONE).toPlainString()));
        } else if (from != null) {
            out.add(new Broken("before min", "min " + r.min(), from.minusDays(1).toString()));
        }
        if (max != null) {
            out.add(new Broken("above max", "max " + r.max(), max.add(BigDecimal.ONE).toPlainString()));
        } else if (to != null) {
            out.add(new Broken("after max", "max " + r.max(), to.plusDays(1).toString()));
        }
        return out;
    }

    /** {@code text} repeated and cut to exactly {@code length} characters. */
    private static String repeat(String text, int length) {
        StringBuilder sb = new StringBuilder();
        while (sb.length() < length) {
            sb.append(text);
        }
        return sb.substring(0, length);
    }

    private static BigDecimal number(String s) {
        if (s == null || s.isBlank()) {
            return null;
        }
        try {
            return new BigDecimal(s.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static LocalDate date(String s) {
        if (s == null || !ISO_DATE.matcher(s.trim()).matches()) {
            return null;
        }
        try {
            return LocalDate.parse(s.trim());
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    // ------------------------------------------------------------------ CSV

    static String csvLine(List<String> cells) {
        List<String> out = new ArrayList<>();
        for (String c : cells) {
            String v = c == null ? "" : c;
            boolean quote = v.contains(",") || v.contains("\"") || v.contains("\n") || v.contains("\r")
                    || v.startsWith("#") || v.startsWith(" ") || v.endsWith(" ");
            out.add(quote ? "\"" + v.replace("\"", "\"\"") + "\"" : v);
        }
        return String.join(",", out) + "\n";
    }
}
