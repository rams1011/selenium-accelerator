package com.accelerator.model;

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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Checks page files before a test runs into them: YAML errors, duplicate names, unknown keys, misspelled locator
 * prefixes ({@code ccs=}), locators that don't compile (invalid XPath, {@code role=} without a role, {@code shadow=}
 * without a host), unclosed placeholders, frames and ready entries that point nowhere, {@code extends} of a missing
 * file, two names for the same locator, and names that common.yaml also defines.
 * <pre>
 *   java -jar accelerator-cli.jar validate              all files in src/test/resources/pages
 *   PageFileValidator.assertValid(Path.of("src/test/resources/pages"));    in a test, so CI checks them
 * </pre>
 * The sign-in page (for the "password field outside the sign-in page" warning) is the {@code auth.page} system
 * property, "Login" by default; the accelerator's own commands pass the configured value.
 */
public final class PageFileValidator {

    private static final ObjectMapper YAML = new ObjectMapper(new YAMLFactory())
            .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION);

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
        return validate(pagesDir, System.getProperty("auth.page", "Login"));
    }

    /** Every problem in every .yaml file of the folder; {@code signInPage} is the page name of the sign-in form. */
    public static List<Problem> validate(Path pagesDir, String signInPage) throws IOException {
        List<Problem> problems = new ArrayList<>();
        Path common = pagesDir.resolve("common.yaml");
        Map<String, List<String>> commonElements = Files.exists(common)
                ? elements(common, raw(common, new ArrayList<>()), new ArrayList<>()) : Map.of();
        try (Stream<Path> files = Files.list(pagesDir)) {
            for (Path f : files.filter(p -> p.toString().endsWith(".yaml") || p.toString().endsWith(".yml")).sorted().toList()) {
                problems.addAll(validateFile(f, f.equals(common) ? Map.of() : commonElements, signInPage));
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
        return validateFile(file, commonElements, System.getProperty("auth.page", "Login"));
    }

    @SuppressWarnings("unchecked")
    public static List<Problem> validateFile(Path file, Map<String, List<String>> commonElements, String signInPage)
            throws IOException {
        List<Problem> problems = new ArrayList<>();
        Map<String, Object> root = raw(file, problems);
        if (root == null) {
            return problems;
        }
        String source = file.getFileName().toString();
        for (String key : root.keySet()) {
            if (!PageFileReader.PAGE_KEYS.contains(key)) {
                problems.add(new Problem(file, Severity.ERROR, null, "unknown key '" + key + "'; a page file has "
                        + PageFileReader.PAGE_KEYS.stream().sorted().toList()));
            }
        }
        Object version = root.get("schemaVersion");
        if (version == null) {
            problems.add(new Problem(file, Severity.WARNING, null, "no schemaVersion; add 'schemaVersion: "
                    + PageModel.CURRENT_VERSION + "' (java -jar accelerator-cli.jar migrate does it for every file)"));
        } else if (!(version instanceof Integer v) || v < 1 || v > PageModel.CURRENT_VERSION) {
            problems.add(new Problem(file, Severity.ERROR, null, "schemaVersion must be 1.." + PageModel.CURRENT_VERSION
                    + ", not " + version));
        }
        Object url = root.get("url");
        if (url != null && !String.valueOf(url).matches("^(/|https?://|file:).*")) {
            problems.add(new Problem(file, Severity.WARNING, null, "url should start with / or http(s)://: " + url));
        }
        Map<String, String> frames = Map.of();
        Ready ready = Ready.NONE;
        List<String> extendsPages = List.of();
        try {
            // the page-level parts, without elements (checked one by one below)
            Map<String, Object> pageOnly = new LinkedHashMap<>(root);
            pageOnly.remove("elements");
            pageOnly.keySet().retainAll(PageFileReader.PAGE_KEYS);
            pageOnly.remove("schemaVersion");
            PageModel page = PageFileReader.fromMap(file.getFileName().toString(), pageOnly, source);
            frames = page.frames();
            ready = page.ready();
            extendsPages = page.extendsPages();
        } catch (IllegalArgumentException e) {
            problems.add(new Problem(file, Severity.ERROR, null, stripSource(e.getMessage(), source)));
        }
        for (Map.Entry<String, String> frame : frames.entrySet()) {
            check(file, "frame " + frame.getKey(), frame.getValue(), problems);
        }
        for (String other : extendsPages) {
            String f = PageModel.fileName(other);
            if (!Files.exists(file.resolveSibling(f + ".yaml")) && !Files.exists(file.resolveSibling(f + ".yml"))) {
                problems.add(new Problem(file, Severity.ERROR, null, "extends '" + other + "', but there is no " + f + ".yaml"));
            }
        }

        Map<String, List<String>> elements = elements(file, root, problems);
        Map<String, ElementModel> models = models(file, root, frames, problems);
        for (String entry : ready.visible()) {
            readyEntry(file, entry, elements, "ready.visible", problems);
        }
        for (String entry : ready.gone()) {
            readyEntry(file, entry, elements, "ready.gone", problems);
        }

        Map<String, String> byLocator = new HashMap<>();
        boolean recordPage = recordPage(url);
        for (Map.Entry<String, List<String>> e : elements.entrySet()) {
            String name = e.getKey();
            recordText(name, e.getValue(), recordPage).ifPresent(word -> problems.add(new Problem(file, Severity.WARNING, name,
                    "the text has a record number (" + word + "): it only finds this record; find it by the part that"
                            + " stays, e.g. xpath=//h1[contains(normalize-space(), '...')], and rename it")));
            stateWarning(file, name, e.getValue(), signInPage).ifPresent(m -> problems.add(new Problem(file, Severity.WARNING, name, m)));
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
            ElementModel model = models.get(name);
            if (model != null && model.kind() != null && !model.kind().takesValue()) {
                if (!model.rules().isEmpty()) {
                    problems.add(new Problem(file, Severity.WARNING, name, "rules on a " + model.kind().label()
                            + " are not used: only fields, dropdowns, checkboxes and radio buttons take values"));
                }
                if (model.data() != null) {
                    problems.add(new Problem(file, Severity.WARNING, name, "data: on a " + model.kind().label()
                            + " is not used: only fields, dropdowns, checkboxes and radio buttons take values"));
                }
            }
            if (model != null && model.waitFor() != null) {
                try {
                    WaitFor w = WaitFor.parse(model.waitFor());
                    if (w.type() == WaitFor.Type.VISIBLE || w.type() == WaitFor.Type.GONE) {
                        readyEntry(file, w.target(), elements, name + ": waitFor", problems);
                    }
                } catch (IllegalArgumentException ex) {
                    problems.add(new Problem(file, Severity.ERROR, name, ex.getMessage()));
                }
            }
        }
        return problems;
    }

    private static void readyEntry(Path file, String entry, Map<String, List<String>> elements, String where,
                                   List<Problem> problems) {
        if (elements.containsKey(entry)) {
            return;
        }
        if (Locator.isExplicit(entry)) {
            check(file, where, entry, problems);
        } else {
            problems.add(new Problem(file, Severity.ERROR, null, where + ": '" + entry
                    + "' is not an element of this page; use an element name or a locator such as css=.spinner"));
        }
    }

    private static String stripSource(String message, String source) {
        return message.startsWith(source + ": ") ? message.substring(source.length() + 2) : message;
    }

    private static final Pattern PAGE_WIDE = Pattern.compile("^(?:tag=|css=)?(html|body|main|header|nav|footer)$");
    private static final Pattern BUSY = Pattern.compile("^\\S+ing\\b.*(…|\\.\\.\\.)(\\s+\\w+)?$");

    /**
     * Elements that only look right: on every page ({@code tag=body}: a loaded check would pass anywhere), caught
     * in the middle of an action ("Signing in… button"), or a password field in a page other than the sign-in page.
     */
    static Optional<String> stateWarning(Path file, String name, List<String> locators, String signInPage) {
        if (locators.stream().allMatch(l -> PAGE_WIDE.matcher(l.trim()).matches()) && !locators.isEmpty() && !placeholder(file)) {
            return Optional.of("found on every page, so it can't show which page is open; if it comes first,"
                    + " codegen's isLoaded() checks it: put the page's own heading first or delete it");
        }
        if (BUSY.matcher(name).matches()) {
            return Optional.of("looks like a control caught in the middle of an action; it changes back"
                    + " in a moment, so delete it");
        }
        String signIn = PageModel.fileName(signInPage) + ".yaml";
        boolean password = locators.stream().anyMatch(l -> l.contains("type='password'") || l.contains("type=\"password\"")
                || l.contains("type=password"));
        String fileName = file.getFileName().toString();
        if (password && !fileName.equals(signIn) && !fileName.equals("login.yaml")) {
            return Optional.of("a password field: if the app showed its sign-in form here, move the form's"
                    + " elements to " + signIn + " (auth.page)");
        }
        return Optional.empty();
    }

    private static boolean placeholder(Path file) {
        try {
            return Files.readAllLines(file).stream().anyMatch(l -> l.startsWith("# placeholder:"));
        } catch (IOException e) {
            return false;
        }
    }

    /** The first locator's exact text, if it holds a record number. */
    static Optional<String> recordText(String name, List<String> locators, boolean recordPage) {
        if (locators.isEmpty()) {
            return Optional.empty();
        }
        Matcher m = EXACT_TEXT.matcher(locators.get(0).trim());
        if (!m.find()) {
            return Optional.empty();
        }
        String text = m.group(1) != null ? m.group(1) : m.group(2);
        for (String word : text.split("[\\s,;:()]+")) {
            if (RECORD_WORD.matcher(word).matches() || (recordPage && NUMBER.matcher(word).matches())) {
                return Optional.of(word);
            }
        }
        return Optional.empty();
    }

    /** True when the page's url names one record: /orders/17, /people/&lt;uuid&gt;, /trips/TR-2026-00123. */
    private static boolean recordPage(Object url) {
        if (url == null) {
            return false;
        }
        for (String seg : String.valueOf(url).replaceAll("[?].*$", "").split("[/#!]+")) {
            if (NUMBER.matcher(seg).matches() || RECORD_WORD.matcher(seg).matches() || seg.matches("[0-9a-fA-F-]{16,}")) {
                return true;
            }
        }
        return false;
    }

    /** The file as maps, or null (with a problem) if it isn't valid YAML or is empty. */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> raw(Path file, List<Problem> problems) throws IOException {
        Object root;
        try {
            root = YAML.readValue(Files.readString(file, StandardCharsets.UTF_8), Object.class);
        } catch (JsonProcessingException e) {
            String msg = e.getOriginalMessage();
            problems.add(new Problem(file, Severity.ERROR, null, (msg != null && msg.startsWith("Duplicate field")
                    ? "duplicate name " + msg.substring(msg.indexOf('\'')) : "not valid YAML: " + msg)
                    + (e.getLocation() == null ? "" : " (line " + e.getLocation().getLineNr() + ")")));
            return null;
        }
        if (root == null) {
            problems.add(new Problem(file, Severity.ERROR, null, "the file is empty"));
            return null;
        }
        if (!(root instanceof Map<?, ?>)) {
            problems.add(new Problem(file, Severity.ERROR, null, "a page file is a map with url, elements, ..."));
            return null;
        }
        return (Map<String, Object>) root;
    }

    /** Element name -> locators, for every element whose locators can be read. */
    @SuppressWarnings("unchecked")
    private static Map<String, List<String>> elements(Path file, Map<String, Object> root, List<Problem> problems) {
        Map<String, List<String>> out = new LinkedHashMap<>();
        if (root == null) {
            return out;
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
            Object locators = v instanceof Map<?, ?> m ? m.get("locators") : v;
            if (locators instanceof String s) {
                out.put(e.getKey(), List.of(s));
            } else if (locators instanceof List<?> list && !list.isEmpty() && list.stream().allMatch(x -> x instanceof String)) {
                out.put(e.getKey(), list.stream().map(String::valueOf).toList());
            } else if (!(v instanceof Map<?, ?>)) {
                problems.add(new Problem(file, Severity.ERROR, e.getKey(),
                        "needs a locator, a list of locators or a map with locators:, not " + (v == null ? "nothing" : v)));
            }
        }
        return out;
    }

    /** The long-form parts (kind, frame, rules ...) of each element; problems for the ones that can't be read. */
    @SuppressWarnings("unchecked")
    private static Map<String, ElementModel> models(Path file, Map<String, Object> root, Map<String, String> frames,
                                                    List<Problem> problems) {
        Map<String, ElementModel> out = new LinkedHashMap<>();
        if (!(root.get("elements") instanceof Map<?, ?> map)) {
            return out;
        }
        String source = file.getFileName().toString();
        for (Map.Entry<String, Object> e : ((Map<String, Object>) map).entrySet()) {
            if (!(e.getValue() instanceof Map<?, ?>)) {
                continue;   // short form: its locators are checked with the others
            }
            try {
                ElementModel model = PageFileReader.element(e.getKey(), e.getValue(), source);
                if (model.frame() != null && !frames.containsKey(model.frame())) {
                    problems.add(new Problem(file, Severity.ERROR, e.getKey(), "frame '" + model.frame()
                            + "' is not in this page's frames: " + frames.keySet()));
                }
                out.put(e.getKey(), model);
            } catch (IllegalArgumentException ex) {
                String prefix = source + " > " + e.getKey() + ": ";
                String msg = ex.getMessage();
                problems.add(new Problem(file, Severity.ERROR, e.getKey(), msg.startsWith(prefix) ? msg.substring(prefix.length()) : msg));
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
            return;
        }
        int eq = l.indexOf('=');
        String prefix = eq > 0 ? l.substring(0, eq).trim().toLowerCase(Locale.ROOT) : "";
        if (eq > 0 && prefix.matches("[a-z]+") && Locator.Strategy.ofPrefix(prefix).isEmpty()) {
            String guess = java.util.Arrays.stream(Locator.Strategy.values()).map(Locator.Strategy::prefix)
                    .filter(p -> distance(p.toLowerCase(Locale.ROOT), prefix) <= 2).findFirst().orElse(null);
            problems.add(new Problem(file, guess == null ? Severity.WARNING : Severity.ERROR, name,
                    "unknown locator prefix '" + prefix + "='" + (guess == null ? " (read as a CSS selector)" : ", did you mean '" + guess + "='?")));
            if (guess != null) {
                return;
            }
        }
        // placeholders are filled in at run time; use a stand-in value to check the rest
        String filled = l.replaceAll("\\$\\{[^}]*}", "x");
        Locator.Compiled compiled;
        try {
            compiled = Locator.parse(filled).compile();
        } catch (IllegalArgumentException e) {
            problems.add(new Problem(file, Severity.ERROR, name, e.getMessage()));
            return;
        }
        if (compiled.kind() == Locator.Compiled.Kind.XPATH) {
            try {
                XPathFactory.newInstance().newXPath().compile(compiled.expression());
            } catch (XPathExpressionException e) {
                problems.add(new Problem(file, Severity.ERROR, name, "invalid XPath: " + l));
            }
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
