package com.accelerator.model;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A page file's url with parameters: {@code /orders/{id}} is every order's page. {@code {name}} is a parameter;
 * {@code ${name}} is not (that is a value resolved when the step runs, as anywhere else).
 * <pre>
 *   UrlPattern.isPattern("/orders/{id}")                          true
 *   UrlPattern.fill("/orders/{id}", Map.of("id", "17")::get)      /orders/17
 *   UrlPattern.matches("/orders/{id}", "https://app.test/orders/17?tab=2")   true
 * </pre>
 */
public final class UrlPattern {

    private static final Pattern PARAM = Pattern.compile("(?<!\\$)\\{(\\w+)}");

    private UrlPattern() {
    }

    /** True if the url has a {@code {name}} parameter. */
    public static boolean isPattern(String url) {
        return url != null && PARAM.matcher(url).find();
    }

    /** The parameters' names in order, each once. */
    public static List<String> names(String url) {
        List<String> out = new ArrayList<>();
        Matcher m = PARAM.matcher(url);
        while (m.find()) {
            if (!out.contains(m.group(1))) {
                out.add(m.group(1));
            }
        }
        return out;
    }

    /**
     * The url with each {@code {name}} replaced by {@code values.apply(name)}. Throws IllegalArgumentException
     * naming the parameters that have no value.
     */
    public static String fill(String url, Function<String, String> values) {
        List<String> missing = new ArrayList<>();
        Matcher m = PARAM.matcher(url);
        StringBuilder out = new StringBuilder();
        while (m.find()) {
            String v = values.apply(m.group(1));
            if (v == null) {
                missing.add(m.group(1));
                v = m.group();
            }
            m.appendReplacement(out, Matcher.quoteReplacement(v));
        }
        m.appendTail(out);
        if (!missing.isEmpty()) {
            throw new IllegalArgumentException("no value for " + String.join(", ", missing.stream().map(n -> "{" + n + "}").toList())
                    + " in " + url);
        }
        return out.toString();
    }

    /**
     * True if {@code actualUrl} is a page of this url: its path (the part before {@code ?}) is in the actual url,
     * with any value where a parameter is. A url without parameters works too.
     */
    public static boolean matches(String url, String actualUrl) {
        if (url == null || actualUrl == null) {
            return false;
        }
        String path = url.startsWith("http") ? url : url.split("\\?")[0];
        if (!isPattern(path)) {
            return actualUrl.contains(path);
        }
        StringBuilder regex = new StringBuilder();
        Matcher m = PARAM.matcher(path);
        int at = 0;
        while (m.find()) {
            regex.append(Pattern.quote(path.substring(at, m.start()))).append("[^/?#]+");
            at = m.end();
        }
        regex.append(Pattern.quote(path.substring(at)));
        // a parameter or literal ends where a path segment ends: /orders/{id}/items is not /orders/17/items-archive
        regex.append("(?=$|[/?#])");
        return Pattern.compile(regex.toString()).matcher(actualUrl).find();
    }
}
