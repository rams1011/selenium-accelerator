package com.accelerator.generator;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * {@code --code}: a Java page object, and optionally a feature skeleton, from a page file, so a new page needs no
 * boilerplate. The kind of each element comes from the generator's naming (the last word: button, link, tab,
 * dropdown, checkbox, radio, heading, message, table; none for fields).
 * <pre>
 *   .\generate-page.ps1 --code src\test\resources\pages\login.yaml --package com.acme.pages --feature
 *   .\generate-page.ps1 --code src\test\resources\pages --package com.acme.pages        every page file
 * </pre>
 * Existing files are kept unless {@code --force}: rename and extend the generated code freely.
 */
public final class CodeGenerator {

    private static final ObjectMapper YAML = new ObjectMapper(new YAMLFactory());
    private static final Set<String> RESERVED = Set.of("abstract", "assert", "boolean", "break", "byte", "case", "catch",
            "char", "class", "const", "continue", "default", "do", "double", "else", "enum", "extends", "final", "finally",
            "float", "for", "goto", "if", "implements", "import", "instanceof", "int", "interface", "long", "native", "new",
            "package", "private", "protected", "public", "return", "short", "static", "strictfp", "super", "switch",
            "synchronized", "this", "throw", "throws", "transient", "try", "void", "volatile", "while", "var", "record",
            "yield", "driver", "element", "open", "title");
    private static final Pattern PLACEHOLDER = Pattern.compile("\\$\\{\\s*([A-Za-z_][\\w.]*)\\s*}");

    enum Kind { FIELD, CLICK, SELECT, CHECK, RADIO, READ }

    record Element(String name, String base, Kind kind, List<String> placeholders) {
    }

    record Page(String pageName, String fileName, String url, List<Element> elements) {
    }

    private CodeGenerator() {
    }

    static int run(String[] args) throws IOException {
        Path source = null;
        String pkg = "pages";
        Path javaOut = Path.of("src", "test", "java");
        Path featureOut = Path.of("src", "test", "resources", "features");
        boolean feature = false;
        boolean force = false;
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--code" -> source = Path.of(args[++i]);
                case "--package" -> pkg = args[++i];
                case "--java-out" -> javaOut = Path.of(args[++i]);
                case "--feature-out" -> featureOut = Path.of(args[++i]);
                case "--feature" -> feature = true;
                case "--force" -> force = true;
                default -> {
                    if (!args[i].startsWith("-D")) {
                        throw new IllegalArgumentException("Unknown option with --code: " + args[i]);
                    }
                }
            }
        }
        if (source == null || !Files.exists(source)) {
            throw new IllegalArgumentException("--code needs a page file or a folder of page files: " + source);
        }
        List<Path> files;
        if (Files.isDirectory(source)) {
            try (Stream<Path> s = Files.list(source)) {
                files = s.filter(p -> p.toString().endsWith(".yaml") && !p.getFileName().toString().equals("common.yaml"))
                        .sorted().toList();
            }
        } else {
            files = List.of(source);
        }
        for (Path f : files) {
            Page page = read(f);
            Path java = javaOut.resolve(pkg.replace('.', '/')).resolve(className(page) + ".java");
            write(java, javaClass(page, pkg), force);
            if (feature) {
                write(featureOut.resolve(page.fileName() + ".feature"), feature(page), force);
            }
        }
        return 0;
    }

    private static void write(Path file, String content, boolean force) throws IOException {
        if (Files.exists(file) && !force) {
            System.out.println("  kept     " + file + " (exists; --force to overwrite)");
            return;
        }
        Files.createDirectories(file.getParent());
        Files.writeString(file, content, StandardCharsets.UTF_8);
        System.out.println("  written  " + file);
    }

    @SuppressWarnings("unchecked")
    static Page read(Path file) throws IOException {
        Map<String, Object> root = YAML.readValue(Files.readString(file, StandardCharsets.UTF_8), Map.class);
        String fileName = file.getFileName().toString().replaceAll("\\.ya?ml$", "");
        String pageName = titleCase(fileName.replace('-', ' '));
        List<Element> elements = new ArrayList<>();
        Map<String, Object> raw = (Map<String, Object>) (root == null ? Map.of() : root.getOrDefault("elements", Map.of()));
        for (Map.Entry<String, Object> e : raw.entrySet()) {
            List<String> locators = e.getValue() instanceof List<?> l ? l.stream().map(String::valueOf).toList()
                    : List.of(String.valueOf(e.getValue()));
            Set<String> placeholders = new LinkedHashSet<>();
            for (String loc : locators) {
                Matcher m = PLACEHOLDER.matcher(loc);
                while (m.find()) {
                    if (!m.group(1).contains(":") && !m.group(1).contains(".")) {
                        placeholders.add(m.group(1));
                    }
                }
            }
            String[] split = kind(e.getKey());
            elements.add(new Element(e.getKey(), split[0], Kind.valueOf(split[1]), List.copyOf(placeholders)));
        }
        return new Page(pageName, fileName, root == null ? null : (String) root.get("url"), elements);
    }

    /** "Login button" -> {"Login", CLICK}; "Username" -> {"Username", FIELD}. */
    static String[] kind(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        String[][] suffixes = {
                {" button", "CLICK"}, {" link", "CLICK"}, {" tab", "CLICK"}, {" step", "CLICK"}, {" menu", "CLICK"},
                {" dropdown", "SELECT"}, {" select", "SELECT"}, {" checkbox", "CHECK"}, {" radio", "RADIO"},
                {" heading", "READ"}, {" message", "READ"}, {" table", "READ"}, {" error", "READ"}, {" results", "READ"},
                {" text", "READ"}, {" label", "READ"}, {" title", "READ"}, {" preview", "READ"}};
        for (String[] s : suffixes) {
            if (lower.endsWith(s[0])) {
                boolean keepSuffix = s[1].equals("READ") && (s[0].equals(" error") || s[0].equals(" results"));
                return new String[]{keepSuffix ? name : name.substring(0, name.length() - s[0].length()), s[1]};
            }
        }
        return new String[]{name, "FIELD"};
    }

    static String javaClass(Page page, String pkg) {
        String cls = className(page);
        StringBuilder sb = new StringBuilder();
        sb.append("package ").append(pkg).append(";\n\n");
        sb.append("import com.accelerator.base.BasePage;\n");
        sb.append("import com.accelerator.core.SmartElement;\n\n");
        sb.append("/**\n * The ").append(page.pageName()).append(" page. Elements and url: pages/").append(page.fileName())
                .append(".yaml.\n * Generated on ").append(LocalDate.now())
                .append(" by the page generator (--code): rename and extend freely.\n */\n");
        sb.append("public class ").append(cls).append(" extends BasePage {\n\n");
        Map<Element, String> fields = new LinkedHashMap<>();
        Set<String> taken = new LinkedHashSet<>();
        for (Element e : page.elements()) {
            String field = unique(identifier(e.name(), false), taken);
            fields.put(e, field);
            if (e.placeholders().isEmpty()) {
                sb.append("    private final SmartElement ").append(field).append(" = element(\"").append(escape(e.name())).append("\");\n");
            }
        }
        sb.append("\n    @Override\n    protected String pageFile() {\n        return \"").append(escape(page.pageName())).append("\";\n    }\n");
        Set<String> methods = new LinkedHashSet<>();
        for (Map.Entry<Element, String> entry : fields.entrySet()) {
            Element e = entry.getKey();
            String f = entry.getValue();
            String base = identifier(e.base(), true);
            if (!e.placeholders().isEmpty()) {
                String params = String.join(", ", e.placeholders().stream().map(p -> "String " + identifier(p, false)).toList());
                String pairs = String.join(", ", e.placeholders().stream().map(p -> "\"" + p + "\", " + identifier(p, false)).toList());
                method(sb, methods, f, "    /** " + e.name() + ", for the given " + String.join(", ", e.placeholders()) + ". */\n"
                        + "    public SmartElement " + f + "(" + params + ") {\n        return element(\"" + escape(e.name()) + "\", "
                        + pairs + ");\n    }\n");
                continue;
            }
            switch (e.kind()) {
                case FIELD -> method(sb, methods, "enter" + base, "    public " + cls + " enter" + base + "(String value) {\n        "
                        + f + ".type(value);\n        return this;\n    }\n");
                case CLICK -> method(sb, methods, "click" + base, "    public " + cls + " click" + base + "() {\n        "
                        + f + ".click();\n        return this;\n    }\n");
                case SELECT -> method(sb, methods, "select" + base, "    /** Picks the first option containing the text. */\n"
                        + "    public " + cls + " select" + base + "(String option) {\n        "
                        + f + ".selectContaining(option);\n        return this;\n    }\n");
                case CHECK -> method(sb, methods, "set" + base, "    public " + cls + " set" + base + "(boolean ticked) {\n        if (ticked) {\n            "
                        + f + ".check();\n        } else {\n            " + f + ".uncheck();\n        }\n        return this;\n    }\n");
                case RADIO -> method(sb, methods, "choose" + base, "    public " + cls + " choose" + base + "() {\n        "
                        + f + ".check();\n        return this;\n    }\n");
                case READ -> method(sb, methods, Character.toLowerCase(base.charAt(0)) + base.substring(1) + "Text",
                        "    public String " + Character.toLowerCase(base.charAt(0)) + base.substring(1) + "Text() {\n        return "
                                + f + ".getText();\n    }\n");
            }
        }
        sb.append("}\n");
        return sb.toString();
    }

    static String feature(Page page) {
        StringBuilder sb = new StringBuilder();
        sb.append("Feature: ").append(page.pageName()).append("\n");
        sb.append("  # Generated on ").append(LocalDate.now()).append(" from pages/").append(page.fileName())
                .append(".yaml. Replace the <values>, keep the steps you need and add the checks that matter.\n\n");
        sb.append("  Scenario: Use the ").append(page.pageName()).append(" page\n");
        sb.append(page.url() != null ? "    Given I am on the \"" : "    Given I am working on the \"").append(page.pageName()).append("\" page\n");
        List<Element> fields = page.elements().stream().filter(e -> e.kind() == Kind.FIELD && e.placeholders().isEmpty()).toList();
        if (!fields.isEmpty()) {
            sb.append("    When I fill in the following:\n");
            int width = fields.stream().mapToInt(e -> e.name().length()).max().orElse(10);
            for (Element e : fields) {
                sb.append("      | ").append(pad(e.name(), width)).append(" | <").append(e.base().toLowerCase(Locale.ROOT)).append("> |\n");
            }
        }
        for (Element e : page.elements()) {
            if (!e.placeholders().isEmpty()) {
                continue;
            }
            switch (e.kind()) {
                case SELECT -> sb.append("    And I select \"<").append(e.base().toLowerCase(Locale.ROOT)).append(">\" from \"").append(e.name()).append("\"\n");
                case CHECK -> sb.append("    And I check \"").append(e.name()).append("\"\n");
                default -> {
                }
            }
        }
        page.elements().stream().filter(e -> e.kind() == Kind.CLICK && e.placeholders().isEmpty()).findFirst()
                .ifPresent(e -> sb.append("    And I click \"").append(e.name()).append("\"\n"));
        page.elements().stream().filter(e -> e.kind() == Kind.READ && e.placeholders().isEmpty()).findFirst()
                .ifPresentOrElse(e -> sb.append("    Then \"").append(e.name()).append("\" should contain the text \"<expected>\"\n"),
                        () -> sb.append("    Then the page should contain \"<expected>\"\n"));
        return sb.toString();
    }

    private static void method(StringBuilder sb, Set<String> methods, String name, String code) {
        if (methods.add(name)) {
            sb.append('\n').append(code);
        }
    }

    static String className(Page page) {
        String base = identifier(page.pageName(), true);
        return base.endsWith("Page") ? base : base + "Page";
    }

    /** "Travel billable to client?" -> "travelBillableToClient" (or "TravelBillableToClient"). */
    static String identifier(String text, boolean upperFirst) {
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

    private static String unique(String name, Set<String> taken) {
        String n = name;
        for (int i = 2; !taken.add(n); i++) {
            n = name + i;
        }
        return n;
    }

    private static String titleCase(String s) {
        return Stream.of(s.trim().split("\\s+")).filter(w -> !w.isEmpty())
                .map(w -> Character.toUpperCase(w.charAt(0)) + w.substring(1)).reduce((a, b) -> a + " " + b).orElse(s);
    }

    private static String pad(String s, int width) {
        return s + " ".repeat(Math.max(0, width - s.length()));
    }

    private static String escape(String s) {
        return s.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
