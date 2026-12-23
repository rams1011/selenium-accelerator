package com.accelerator.model;

import java.util.List;

/**
 * What a field accepts, as the page declares it ({@code required}, {@code maxlength}, {@code pattern}, the options of
 * a dropdown ...). Read by the data generator and by validation checks. Every part is optional; null = not declared.
 *
 * @param required  the field must be filled
 * @param minLength fewest characters
 * @param maxLength most characters
 * @param pattern   regular expression the whole value must match (HTML {@code pattern})
 * @param min       lowest value of a number, date or range field, as text
 * @param max       highest value of a number, date or range field, as text
 * @param options   the values a dropdown or radio group offers
 * @param readonly  the field can't be changed
 */
public record Rules(Boolean required, Integer minLength, Integer maxLength, String pattern, String min, String max,
                   List<String> options, Boolean readonly) {

    public static final Rules NONE = new Rules(null, null, null, null, null, null, List.of(), null);

    public Rules {
        options = options == null ? List.of() : List.copyOf(options);
        if (minLength != null && minLength < 0 || maxLength != null && maxLength < 0) {
            throw new IllegalArgumentException("minLength and maxLength can't be negative");
        }
        if (minLength != null && maxLength != null && minLength > maxLength) {
            throw new IllegalArgumentException("minLength (" + minLength + ") is more than maxLength (" + maxLength + ")");
        }
        if (pattern != null) {
            try {
                java.util.regex.Pattern.compile(pattern);
            } catch (java.util.regex.PatternSyntaxException e) {
                throw new IllegalArgumentException("pattern is not a valid regular expression: " + pattern);
            }
        }
    }

    public boolean isEmpty() {
        return required == null && minLength == null && maxLength == null && pattern == null && min == null
                && max == null && options.isEmpty() && readonly == null;
    }

    public boolean isRequired() {
        return Boolean.TRUE.equals(required);
    }

    public boolean isReadonly() {
        return Boolean.TRUE.equals(readonly);
    }
}
