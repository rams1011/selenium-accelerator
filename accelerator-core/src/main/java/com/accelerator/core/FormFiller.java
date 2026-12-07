package com.accelerator.core;

import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.accelerator.model.Kind;
import io.qameta.allure.Allure;
import org.openqa.selenium.By;
import org.openqa.selenium.WebElement;
import org.openqa.selenium.support.ui.Select;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.regex.Pattern;

/**
 * Fills a form from one row of test data, so a test with dozens of fields stays one line:
 * <pre>
 *   record Booking(String project, String purpose, String fromCity, LocalDate departOn, boolean hotelNeeded) {}
 *   page.fillFrom(booking);                       // or a Map, or DataSource.row(...)
 * </pre>
 * Each column (or record field) is matched to an element of the page file by name, ignoring case, spaces and
 * punctuation, and the generator's kind words: {@code fromCity}, {@code from_city} and {@code From city} all fill
 * the element "From city", and {@code hotelNeeded} fills "Hotel needed checkbox". Nested values such as
 * {@code itinerary: {from: Pune}} match "Itinerary from" first, then "From".
 *
 * <p>How a value is set depends on the element: a select picks the option with that text (waiting for options
 * that load later), a checkbox is ticked for true/yes/1 and unticked for false/no/0, a radio is clicked for
 * true, date/time/range inputs are set directly, a file input uploads the path, anything else is typed over.
 *
 * <p>Empty values are left alone, so a row only needs the fields it cares about. Columns that match no element
 * (a row key, an expected message) are ignored and listed in the report.
 */
public final class FormFiller {

    private static final Logger LOG = LoggerFactory.getLogger(FormFiller.class);

    /** Kind words the page generator appends to names; "Hotel needed checkbox" also matches "hotelNeeded". */
    private static final Pattern KIND_SUFFIX = Pattern.compile(
            "\\s+(dropdown|select|checkbox|radio|radio button|file input|field|input|text box|textbox|combobox)$",
            Pattern.CASE_INSENSITIVE);
    /** Kinds that can't take a value; never filled even if a column has the same name. */
    private static final Pattern NOT_FILLABLE = Pattern.compile(
            "\\s+(button|link|tab|table|heading|message|step)$", Pattern.CASE_INSENSITIVE);
    private static final Pattern DIRECT_VALUE_TYPES = Pattern.compile("date|time|datetime-local|month|week|color|range");
    private static final Pattern TRUE = Pattern.compile("true|yes|y|1|on|checked", Pattern.CASE_INSENSITIVE);
    private static final Pattern FALSE = Pattern.compile("false|no|n|0|off|unchecked", Pattern.CASE_INSENSITIVE);

    /** Records and POJOs become maps; dates become ISO text (2026-12-03), which date inputs accept. */
    private static final JsonMapper TO_MAP = JsonMapper.builder()
            .addModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
            .build();

    private FormFiller() {
    }

    /** What was filled (element names) and which columns matched no element. */
    public record Result(List<String> filled, List<String> ignored) {
    }

    /**
     * Fills the elements named in {@code elementNames} from {@code data}.
     *
     * @param data         a Map (a data row), a record or a POJO; nested maps and records are allowed
     * @param elementNames the page's element names, page first and then shared ones (order breaks ties)
     * @param lookup       builds the element for a name, e.g. {@code name -> element(name)} in a page object
     * @throws IllegalArgumentException if no column matches any element (usually the wrong page)
     */
    public static Result fill(Object data, Collection<String> elementNames, Function<String, SmartElement> lookup) {
        return fill(data, elementNames, Map.of(), lookup);
    }

    /**
     * As {@link #fill(Object, Collection, Function)}, where {@code columns} also names elements by their test data
     * column (an element's {@code data:} in the page file): column -> element name. These matches come first.
     */
    public static Result fill(Object data, Collection<String> elementNames, Map<String, String> columns,
                              Function<String, SmartElement> lookup) {
        Map<String, String> index = new LinkedHashMap<>();
        columns.forEach((column, element) -> index.putIfAbsent(normalize(column), element));
        index(elementNames).forEach(index::putIfAbsent);
        Map<String, String> plan = new LinkedHashMap<>();   // element -> value, in data order
        List<String> ignored = new ArrayList<>();
        boolean[] anyMatch = {false};
        flatten("", toMap(data), (path, leaf, value) -> {
            String element = Optional.ofNullable(index.get(normalize(path))).orElse(index.get(normalize(leaf)));
            if (element == null) {
                ignored.add(path);
                return;
            }
            anyMatch[0] = true;
            if (value != null && !value.isEmpty()) {
                plan.put(element, value);
            }
        });
        if (!anyMatch[0] && !ignored.isEmpty()) {
            throw new IllegalArgumentException("None of the columns " + ignored + " matches an element of this page."
                    + " Known elements: " + elementNames);
        }
        Allure.step("Fill " + plan.size() + " fields from test data"
                + (ignored.isEmpty() ? "" : " (not form fields: " + String.join(", ", ignored) + ")"), () -> {
            plan.forEach((element, value) -> set(lookup.apply(element), value));
        });
        if (!ignored.isEmpty()) {
            LOG.info("Columns with no matching element, not filled: {}", ignored);
        }
        return new Result(List.copyOf(plan.keySet()), List.copyOf(ignored));
    }

    /**
     * Sets one value the way the element expects it. An element with a {@code kind:} in its page file is set by that
     * kind: a dropdown picks the option (a {@code <select>}, or a custom list it opens), a checkbox is ticked or
     * unticked, a radio is clicked for true, a file input uploads the path, a field is typed over (or set directly
     * for date-like inputs). Without a kind the element itself decides: select, checkbox, radio, date-like input,
     * file input or typing. Used by "I set ... to ...", "I fill in the following:" and {@code fillFrom}.
     *
     * @throws IllegalArgumentException for a kind that takes no value (a button, a link ...)
     */
    public static void set(SmartElement field, String value) {
        Kind kind = field.kind();
        if (kind != null && !kind.takesValue() && kind != Kind.OTHER) {
            throw new IllegalArgumentException("'" + field.name() + "' is a " + kind.label() + " and takes no value"
                    + (kind == Kind.BUTTON || kind == Kind.LINK || kind == Kind.TAB || kind == Kind.MENU
                    ? ": use 'I click \"" + field.name() + "\"'" : ""));
        }
        if (kind == Kind.DROPDOWN && !field.element().getTagName().equalsIgnoreCase("select")) {
            pickFromList(field, value);
            return;
        }
        if (kind == Kind.FILE) {
            field.uploadFile(Paths.get(value).toAbsolutePath().toString());
            return;
        }
        if (kind == Kind.CHECKBOX || kind == Kind.RADIO) {
            setTicked(field, kind, value);
            return;
        }
        WebElement raw = field.element();
        String tag = raw.getTagName().toLowerCase(Locale.ROOT);
        String type = Optional.ofNullable(raw.getDomAttribute("type")).orElse("").toLowerCase(Locale.ROOT);
        if (tag.equals("select")) {
            select(field, value);
        } else if (type.equals("checkbox")) {
            setTicked(field, Kind.CHECKBOX, value);
        } else if (type.equals("radio")) {
            setTicked(field, Kind.RADIO, value);
        } else if (type.equals("file")) {
            field.uploadFile(Paths.get(value).toAbsolutePath().toString());
        } else if (DIRECT_VALUE_TYPES.matcher(type).matches()) {
            field.setValue(value);
        } else {
            field.type(value);
        }
    }

    // ------------------------------------------------------------------ values

    private static void setTicked(SmartElement field, Kind kind, String value) {
        if (bool(field, value)) {
            field.check();
        } else if (kind == Kind.CHECKBOX) {
            field.uncheck();
        }
    }

    /**
     * A dropdown that isn't a {@code <select>}: clicks it, then the option with that text in the list it opens
     * (role=option, a list item or anything else showing exactly the text).
     */
    private static void pickFromList(SmartElement field, String wanted) {
        String w = wanted.trim();
        String literal = w.contains("'") ? "concat('" + w.replace("'", "', \"'\", '") + "')" : "'" + w + "'";
        field.click();
        field.alongside("option '" + w + "' of " + field.name(), By.xpath(
                "(//*[@role='option' or self::li][normalize-space()=" + literal + "]"
                        + " | //*[not(*)][normalize-space()=" + literal + "])[1]")).click();
    }

    /**
     * Picks an option by its text, its value, its text in any case, then text containing the value; waits for
     * options that arrive from an API.
     */
    private static void select(SmartElement field, String wanted) {
        String w = wanted.trim();
        String[] pick = new String[1];
        Verify.eventually("'" + field.name() + "' should have an option '" + w + "'", () -> {
            List<WebElement> options = new Select(field.element()).getOptions();
            for (int tier = 0; tier < 4; tier++) {
                for (WebElement o : options) {
                    String text = o.getText().trim();
                    String value = Optional.ofNullable(o.getDomAttribute("value")).orElse("");
                    boolean hit = switch (tier) {
                        case 0 -> text.equals(w);
                        case 1 -> value.equals(w);
                        case 2 -> text.equalsIgnoreCase(w);
                        default -> text.toLowerCase(Locale.ROOT).contains(w.toLowerCase(Locale.ROOT));
                    };
                    if (hit) {
                        return text;
                    }
                }
            }
            return null;
        }, found -> (pick[0] = found) != null);
        field.selectByText(pick[0]);
    }

    private static boolean bool(SmartElement field, String value) {
        if (TRUE.matcher(value.trim()).matches()) {
            return true;
        }
        if (FALSE.matcher(value.trim()).matches()) {
            return false;
        }
        throw new IllegalArgumentException("'" + field.name() + "' is a checkbox or radio: use true or false, not '" + value + "'");
    }

    // ------------------------------------------------------------------ names

    /** "From city", "fromCity", "from_city" and "FROM-CITY" all become "fromcity". */
    static String normalize(String name) {
        return name.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]", "");
    }

    /** Normalized name -> element name. Full names win over names without their kind word. */
    static Map<String, String> index(Collection<String> elementNames) {
        Map<String, String> index = new LinkedHashMap<>();
        List<String> fillable = elementNames.stream().filter(n -> !NOT_FILLABLE.matcher(n.trim()).find()).toList();
        fillable.forEach(n -> index.putIfAbsent(normalize(n), n));
        fillable.forEach(n -> index.putIfAbsent(normalize(KIND_SUFFIX.matcher(n.trim()).replaceFirst("")), n));
        return index;
    }

    // ------------------------------------------------------------------ data

    @SuppressWarnings("unchecked")
    private static Map<String, Object> toMap(Object data) {
        if (data instanceof Map<?, ?> map) {
            return (Map<String, Object>) map;
        }
        return TO_MAP.convertValue(data, LinkedHashMap.class);
    }

    private interface Leaf {
        void accept(String path, String leaf, String value);
    }

    /** Walks nested maps; a leaf's path is "itinerary from", its leaf name "from". */
    @SuppressWarnings("unchecked")
    private static void flatten(String prefix, Map<String, Object> map, Leaf out) {
        for (Map.Entry<String, Object> e : map.entrySet()) {
            String path = prefix.isEmpty() ? e.getKey() : prefix + " " + e.getKey();
            Object v = e.getValue();
            if (v instanceof Optional<?> o) {
                v = o.orElse(null);
            }
            if (v instanceof Map<?, ?> nested) {
                flatten(path, (Map<String, Object>) nested, out);
            } else if (v != null && !(v instanceof CharSequence) && !(v instanceof Number) && !(v instanceof Boolean)
                    && !(v instanceof Collection<?>) && !v.getClass().isEnum() && !v.getClass().getName().startsWith("java.")) {
                flatten(path, toMap(v), out);
            } else {
                out.accept(path, e.getKey(), v == null ? null : String.valueOf(v));
            }
        }
    }
}
