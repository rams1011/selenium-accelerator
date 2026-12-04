package com.accelerator.bdd.repository;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;

import javax.xml.xpath.XPathExpressionException;
import javax.xml.xpath.XPathFactory;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Checks page files before a test runs into them: YAML errors, duplicate element names, unknown keys, misspelled
 * locator prefixes ({@code ccs=}), invalid XPath, unclosed placeholders, two names for the same locator, and names
 * that common.yaml also defines.
 * <pre>
 *   .\generate-page.ps1 --validate                      all files in src/test/resources/pages
 *   PageFileValidator.assertValid(Path.of("src/test/resources/pages"));    in a test, so CI checks them
 * </pre>
 */
public final class PageFileValidator {

    private static final ObjectMapper YAML = new ObjectMapper(new YAMLFactory())
            .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION);
    private static final Set<String> PREFIXES = Set.of("id", "name", "css", "xpath", "link", "partiallink", "class",
            "tag", "text", "contains", "shadow");

    public enum Severity { ERROR, WARNING }

    public record Problem(Path file, Severity severity, String element, String message) {
        @Override
        public String toString() {
            return severity + " " + file.getFileName() + (element == null ? "" : " > " + element) + ": " + message;
        }
    }

    private PageFileValidator() {
    }

    /** Every problem in every .yaml file of the folder. */
    public static List<Problem> validate(Path pagesDir) throws IOException {
        List<Problem> problems = new ArrayList<>();
        Path common = pagesDir.resolve("common.yaml");
        Map<String, List<String>> commonElements = Files.exists(common) ? elements(common, new ArrayList<>()) : Map.of();
        try (Stream<Path> files = Files.list(pagesDir)) {
            for (Path f : files.filter(p -> p.toString().endsWith(".yaml") || p.toString().endsWith(".yml")).sorted().toList()) {
                problems.addAll(validateFile(f, f.equals(common) ? Map.of() : commonElements));
            }
        }
        return problems;
    }

    /** Fails with every error (warnings are listed but don't fail). For a test in the project's suite. */
    public static void assertValid(Path pagesDir) throws IOException {
        List<Problem> problems = validate(pagesDir);
        List<Problem> errors = problems.stream().filter(p -> p.severity() == Severity.ERROR).toList();
        if (!errors.isEmpty()) {
            throw new AssertionError(errors.size() + " problem(s) in the page files:\n"
                    + String.join("\n", problems.stream().map(Problem::toString).toList()));
        }
    }

    /** Record numbers in visible text: TR-2026-00123, a UUID; plain numbers (17) only on a page for one record. */
    private static final Pattern RECORD_WORD = Pattern.compile("[A-Z]{2,}-\\d[\\d-]*|[0-9a-fA-F]{8}-[0-9a-fA-F-]{8,}");
    private static final Pattern NUMBER = Pattern.compile("\\d+");
    private static final Pattern EXACT_TEXT = Pattern.compile("^text=(.+)$|normalize-space\\(\\)\\s*=\\s*'([^']+)'");

    public static List<Problem> validateFile(Path file, Map<String, List<String>> commonElements) throws IOException {
        List<Problem> problems = new ArrayList<>();
        Map<String, List<String>> elements = elements(file, problems);
        Map<String, String> byLocator = new HashMap<>();
        boolean recordPage = recordPage(file);
        for (Map.Entry<String, List<String>> e : elements.entrySet()) {
            String name = e.getKey();
            recordText(name, e.getValue(), recordPage).ifPresent(word -> problems.add(new Problem(file, Severity.WARNING, name,
                    "the text has a record number (" + word + "): it only finds this record; find it by the part that"
                            + " stays, e.g. xpath=//h1[contains(normalize-space(), '...')], and rename it")));
            stateWarning(file, name, e.getValue()).ifPresent(m -> problems.add(new Problem(file, Severity.WARNING, name, m)));
            if (commonElements.containsKey(name)) {
                problems.add(new Problem(file, Severity.WARNING, name,
                        "common.yaml has an element with the same name; this page's one is used here"));
            }
            for (String locator : e.getValue()) {
                check(file, name, locator, problems);
                String other = byLocator.putIfAbsent(locator.trim(), name);
                if (other != null && !other.equals(name)) {
                    problems.add(new Problem(file, Severity.WARNING, name, "same locator as '" + other + "': " + locator));
                }
            }
        }
        return problems;
    }

    private static final Pattern PAGE_WIDE = Pattern.compile("^(?:tag=|css=)?(html|body|main|header|nav|footer)$");
    private static final Pattern BUSY = Pattern.compile("^\\S+ing\\b.*(…|\\.\\.\\.)(\\s+\\w+)?$");

    /**
     * Elements that only look right: on every page ({@code tag=body}: a loaded check would pass anywhere), caught
     * in the middle of an action ("Signing in… button"), or a password field in a page other than the sign-in page.
     */
    static java.util.Optional<String> stateWarning(Path file, String name, List<String> locators) {
        if (locators.stream().allMatch(l -> PAGE_WIDE.matcher(l.trim()).matches()) && !locators.isEmpty() && !placeholder(file)) {
            return java.util.Optional.of("found on every page, so it can't show which page is open; if it comes first,"
                    + " --code's isLoaded() checks it: put the page's own heading first or delete it");
        }
        if (BUSY.matcher(name).matches()) {
            return java.util.Optional.of("looks like a control caught in the middle of an action; it changes back"
                    + " in a moment, so delete it");
        }
        String signIn = ObjectRepository.fileName(com.accelerator.config.ConfigManager.get("auth.page", "Login")) + ".yaml";
        boolean password = locators.stream().anyMatch(l -> l.contains("type='password'") || l.contains("type=\"password\"")
                || l.contains("type=password"));
        String fileName = file.getFileName().toString();
        if (password && !fileName.equals(signIn) && !fileName.equals("login.yaml")) {
            return java.util.Optional.of("a password field: if the app showed its sign-in form here, move the form's"
                    + " elements to " + signIn + " (auth.page)");
        }
        return java.util.Optional.empty();
    }

    private static boolean placeholder(Path file) {
        try {
            return Files.readAllLines(file).stream().anyMatch(l -> l.startsWith("# placeholder:"));
        } catch (IOException e) {
            return false;
        }
    }

    /** The first locator's exact text, if it holds a record number. */
    static java.util.Optional<String> recordText(String name, List<String> locators, boolean recordPage) {
        if (locators.isEmpty()) {
            return java.util.Optional.empty();
        }
        Matcher m = EXACT_TEXT.matcher(locators.get(0).trim());
        if (!m.find()) {
            return java.util.Optional.empty();
        }
        String text = m.group(1) != null ? m.group(1) : m.group(2);
        for (String word : text.split("[\\s,;:()]+")) {
            if (RECORD_WORD.matcher(word).matches() || (recordPage && NUMBER.matcher(word).matches())) {
                return java.util.Optional.of(word);
            }
        }
        return java.util.Optional.empty();
    }

    /** True when the page file's url names one record: /orders/17, /people/&lt;uuid&gt;, /trips/TR-2026-00123. */
    @SuppressWarnings("unchecked")
    private static boolean recordPage(Path file) {
        try {
            Map<String, Object> root = YAML.readValue(Files.readString(file, StandardCharsets.UTF_8), Map.class);
            Object url = root == null ? null : root.get("url");
            if (url == null) {
                return false;
            }
            for (String seg : String.valueOf(url).replaceAll("[?].*$", "").split("[/#!]+")) {
                if (NUMBER.matcher(seg).matches() || RECORD_WORD.matcher(seg).matches() || seg.matches("[0-9a-fA-F-]{16,}")) {
                    return true;
                }
            }
            return false;
        } catch (IOException | RuntimeException e) {
            return false;
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, List<String>> elements(Path file, List<Problem> problems) throws IOException {
        Map<String, List<String>> out = new java.util.LinkedHashMap<>();
        Map<String, Object> root;
        try {
            root = YAML.readValue(Files.readString(file, StandardCharsets.UTF_8), Map.class);
        } catch (JsonProcessingException e) {
            String msg = e.getOriginalMessage();
            problems.add(new Problem(file, Severity.ERROR, null, (msg != null && msg.startsWith("Duplicate field")
                    ? "duplicate element name " + msg.substring(msg.indexOf('\'')) : "not valid YAML: " + msg)
                    + (e.getLocation() == null ? "" : " (line " + e.getLocation().getLineNr() + ")")));
            return out;
        }
        if (root == null) {
            problems.add(new Problem(file, Severity.ERROR, null, "the file is empty"));
            return out;
        }
        for (String key : root.keySet()) {
            if (!key.equals("url") && !key.equals("elements")) {
                problems.add(new Problem(file, Severity.WARNING, null, "unknown key '" + key + "' (only url and elements are read)"));
            }
        }
        Object url = root.get("url");
        if (url != null && !String.valueOf(url).matches("^(/|https?://|file:).*")) {
            problems.add(new Problem(file, Severity.WARNING, null, "url should start with / or http(s)://: " + url));
        }
        Object raw = root.get("elements");
        if (raw == null) {
            problems.add(new Problem(file, Severity.WARNING, null, "no elements"));
            return out;
        }
        if (!(raw instanceof Map<?, ?> map)) {
            problems.add(new Problem(file, Severity.ERROR, null, "'elements' must be a map of name: locator"));
            return out;
        }
        for (Map.Entry<String, Object> e : ((Map<String, Object>) map).entrySet()) {
            Object v = e.getValue();
            if (v instanceof String s) {
                out.put(e.getKey(), List.of(s));
            } else if (v instanceof List<?> list && !list.isEmpty() && list.stream().allMatch(x -> x instanceof String)) {
                out.put(e.getKey(), list.stream().map(String::valueOf).toList());
            } else {
                problems.add(new Problem(file, Severity.ERROR, e.getKey(),
                        "needs a locator or a list of locators, not " + (v == null ? "nothing" : v)));
            }
        }
        return out;
    }

    private static void check(Path file, String name, String locator, List<Problem> problems) {
        String l = locator.trim();
        if (l.isEmpty()) {
            problems.add(new Problem(file, Severity.ERROR, name, "empty locator"));
            return;
        }
        int open = l.indexOf("${");
        if (open >= 0 && l.indexOf('}', open) < 0) {
            problems.add(new Problem(file, Severity.ERROR, name, "unclosed placeholder in " + l));
        }
        int eq = l.indexOf('=');
        String prefix = eq > 0 ? l.substring(0, eq).trim().toLowerCase(Locale.ROOT) : "";
        if (eq > 0 && prefix.matches("[a-z]+") && !PREFIXES.contains(prefix)) {
            String guess = PREFIXES.stream().filter(p -> distance(p, prefix) <= 2).findFirst().orElse(null);
            problems.add(new Problem(file, guess == null ? Severity.WARNING : Severity.ERROR, name,
                    "unknown locator prefix '" + prefix + "='" + (guess == null ? " (read as a CSS selector)" : ", did you mean '" + guess + "='?")));
        }
        String xpath = prefix.equals("xpath") ? l.substring(eq + 1).trim() : (l.startsWith("/") || l.startsWith("(") ? l : null);
        if (xpath != null) {
            try {
                // placeholders are filled in at run time; use a stand-in value to check the rest
                XPathFactory.newInstance().newXPath().compile(xpath.replaceAll("\\$\\{[^}]*}", "x"));
            } catch (XPathExpressionException e) {
                problems.add(new Problem(file, Severity.ERROR, name, "invalid XPath: " + xpath));
            }
        }
        if (prefix.equals("shadow") && !l.contains(">>")) {
            problems.add(new Problem(file, Severity.ERROR, name, "shadow= needs host >> selector"));
        }
    }

    static int distance(String a, String b) {
        int[] prev = new int[b.length() + 1];
        int[] cur = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) {
            prev[j] = j;
        }
        for (int i = 1; i <= a.length(); i++) {
            cur[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                cur[j] = Math.min(Math.min(cur[j - 1] + 1, prev[j] + 1), prev[j - 1] + (a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1));
            }
            int[] t = prev;
            prev = cur;
            cur = t;
        }
        return prev[b.length()];
    }
}
