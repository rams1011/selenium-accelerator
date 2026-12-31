package com.accelerator.discovery.support;

import java.util.Locale;
import java.util.Set;
import java.util.stream.Stream;

/** Names and text for the Java and feature files the tools write: identifiers, unique names, escaped strings. */
public final class JavaNames {

    private static final Set<String> RESERVED = Set.of("abstract", "assert", "boolean", "break", "byte", "case", "catch",
            "char", "class", "const", "continue", "default", "do", "double", "else", "enum", "extends", "final", "finally",
            "float", "for", "goto", "if", "implements", "import", "instanceof", "int", "interface", "long", "native", "new",
            "package", "private", "protected", "public", "return", "short", "static", "strictfp", "super", "switch",
            "synchronized", "this", "throw", "throws", "transient", "try", "void", "volatile", "while", "var", "record",
            "yield", "driver", "element", "open", "title");

    private JavaNames() {
    }

    /** "Travel billable to client?" -> "travelBillableToClient" (or "TravelBillableToClient"). */
    public static String identifier(String text, boolean upperFirst) {
        String[] words = text.replaceAll("[^A-Za-z0-9]+", " ").trim().split(" ");
        StringBuilder sb = new StringBuilder();
        for (String w : words) {
            if (w.isEmpty()) {
                continue;
            }
            sb.append(sb.isEmpty() && !upperFirst ? w.substring(0, 1).toLowerCase(Locale.ROOT) : w.substring(0, 1).toUpperCase(Locale.ROOT));
            sb.append(w.length() > 1 && w.equals(w.toUpperCase(Locale.ROOT)) ? w.substring(1).toLowerCase(Locale.ROOT) : w.substring(1));
        }
        String id = sb.isEmpty() ? "element" : sb.toString();
        if (Character.isDigit(id.charAt(0))) {
            id = (upperFirst ? "E" : "e") + id;
        }
        return !upperFirst && RESERVED.contains(id) ? id + "Element" : id;
    }

    /** "Login button" -> {"Login", CLICK}; "Username" -> {"Username", FIELD}. */
    public static String[] kind(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        String[][] suffixes = {
                {" button", "CLICK"}, {" link", "CLICK"}, {" tab", "CLICK"}, {" step", "CLICK"}, {" menu", "CLICK"},
                {" dropdown", "SELECT"}, {" select", "SELECT"}, {" checkbox", "CHECK"}, {" radio", "RADIO"},
                {" heading", "READ"}, {" message", "READ"}, {" table", "READ"}, {" error", "READ"}, {" results", "READ"},
                {" text", "READ"}, {" label", "READ"}, {" title", "READ"}, {" preview", "READ"}};
        for (String[] s : suffixes) {
            if (lower.equals(s[0].trim())) {
                return new String[]{name, s[1]};   // just "Table" or "Button": the word is the name
            }
            if (lower.endsWith(s[0])) {
                boolean keepSuffix = s[1].equals("READ") && (s[0].equals(" error") || s[0].equals(" results"));
                return new String[]{keepSuffix ? name : name.substring(0, name.length() - s[0].length()), s[1]};
            }
        }
        return new String[]{name, "FIELD"};
    }

    /** The name, or with the first free number after it ("open2"); it is added to {@code taken}. */
    public static String unique(String name, Set<String> taken) {
        String n = name;
        for (int i = 2; !taken.add(n); i++) {
            n = name + i;
        }
        return n;
    }

    /** "travel request" -> "Travel Request". */
    public static String titleCase(String s) {
        return Stream.of(s.trim().split("\\s+")).filter(w -> !w.isEmpty())
                .map(w -> Character.toUpperCase(w.charAt(0)) + w.substring(1)).reduce((a, b) -> a + " " + b).orElse(s);
    }

    /** For between the quotes of a Java string or a feature file's. */
    public static String escape(String s) {
        return s.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
