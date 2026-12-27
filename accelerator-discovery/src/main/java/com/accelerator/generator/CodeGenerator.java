package com.accelerator.generator;

import com.accelerator.config.ConfigManager;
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
 * Each page gets two classes: {@code LoginPageBase} with the elements and generated methods, rewritten on every
 * run so it follows the page file, and {@code LoginPage extends LoginPageBase}, written once, for your own methods.
 * {@code --single-file} writes one class instead (kept unless {@code --force}).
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

    /** {@code attrs}: what the fingerprint recorded (href, type ...) plus "tag", when there is a fingerprint. */
    record Element(String name, String base, Kind kind, List<String> placeholders, List<String> locators,
                   Map<String, String> attrs) {
        Element(String name, String base, Kind kind, List<String> placeholders, List<String> locators) {
            this(name, base, kind, placeholders, locators, Map.of());
        }

        String attr(String key) {
            return attrs.getOrDefault(key, "");
        }
    }

    /**
     * {@code links}: element name -> page object class it leads to (from the fingerprint's href and the other page
     * files' urls). {@code common}: whether pages/common.yaml exists, for a {@code common()} accessor.
     * {@code addedLater}: elements added to the file after its first scan ("# Added by PageGenerator" blocks: Capture,
     * --explore, --merge). They were seen after something was clicked (a dialog, a selected row, a form step), so a
     * test that only opens the page doesn't expect them. {@code loaded}: the element that shows the page has loaded,
     * chosen knowing the other page files; null when they weren't read.
     */
    record Page(String pageName, String fileName, String url, List<Element> elements, Map<String, String> links,
                boolean common, Set<String> addedLater, Element loaded) {
        Page(String pageName, String fileName, String url, List<Element> elements) {
            this(pageName, fileName, url, elements, Map.of(), false, Set.of(), null);
        }

        Page(String pageName, String fileName, String url, List<Element> elements, Map<String, String> links,
             boolean common) {
            this(pageName, fileName, url, elements, links, common, Set.of(), null);
        }

        Page {
            addedLater = Set.copyOf(addedLater);
        }

        boolean onOpen(Element e) {
            return !addedLater.contains(e.name());
        }

        boolean isCommon() {
            return fileName.equals("common");
        }

        /** This page with the element its isLoaded() checks, told apart from the other page files' elements. */
        Page loadedBy(java.util.Collection<Page> pages, SignIn signIn) {
            return new Page(pageName, fileName, url, elements, links, common, addedLater, anchor(this, pages, signIn));
        }
    }

    /**
     * The application's sign-in page among the page files, with the element names the auth.* settings give for its
     * form; {@code page} is null when the application has no sign-in page (then every test extends BaseTest).
     */
    record SignIn(Page page, String username, String password, String submit) {

        static final SignIn NONE = new SignIn(null, "", "", "");

        /** The page named by auth.page, or else the first page file with a password field. */
        static SignIn of(java.util.Collection<Page> pages) {
            String name = ConfigManager.get("auth.page", "Login");
            Page found = pages.stream().filter(p -> !p.isCommon() && p.pageName().equalsIgnoreCase(name)).findFirst()
                    .or(() -> pages.stream().filter(p -> !p.isCommon() && p.elements().stream().anyMatch(CodeGenerator::isPassword)).findFirst())
                    .orElse(null);
            if (found == null) {
                return NONE;
            }
            return new SignIn(found, ConfigManager.get("auth.username", "Username"),
                    ConfigManager.get("auth.password", "Password"), ConfigManager.get("auth.submit", "Sign in button"));
        }

        /** Tests of {@code p} sign in first: there is a sign-in page and {@code p} isn't it. */
        boolean needed(Page p) {
            return page != null && !page.fileName().equals(p.fileName());
        }

        boolean isSignInPage(Page p) {
            return page != null && page.fileName().equals(p.fileName());
        }
    }

    /** A password field: by the type its fingerprint recorded, or a locator that says so. */
    static boolean isPassword(Element e) {
        return e.kind() == Kind.FIELD && (e.attr("type").equals("password")
                || e.locators().stream().anyMatch(l -> l.contains("type='password'") || l.contains("type=\"password\"")
                || l.contains("@type='password'")));
    }

    private CodeGenerator() {
    }

    /** The page files codegen reads when none are given. */
    private static final Path DEFAULT_PAGES = Path.of("src", "test", "resources", "pages");

    static int run(String[] args) throws IOException {
        Path source = null;
        String pkg = "pages";
        Path javaOut = Path.of("src", "test", "java");
        Path featureOut = Path.of("src", "test", "resources", "features");
        boolean feature = false;
        boolean force = false;
        boolean single = false;
        boolean test = false;
        String testPkg = null;
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--code" -> source = i + 1 < args.length && !args[i + 1].startsWith("-") ? Path.of(args[++i]) : DEFAULT_PAGES;
                case "--package" -> pkg = Options.value(args, ++i, "--package");
                case "--java-out" -> javaOut = Path.of(Options.value(args, ++i, "--java-out"));
                case "--feature-out" -> featureOut = Path.of(Options.value(args, ++i, "--feature-out"));
                case "--feature" -> feature = true;
                case "--force" -> force = true;
                case "--single-file" -> single = true;
                case "--test" -> test = true;
                case "--test-package" -> testPkg = Options.value(args, ++i, "--test-package");
                default -> {
                    if (!args[i].startsWith("-D")) {
                        throw new IllegalArgumentException("Unknown option with --code: " + args[i]);
                    }
                }
            }
        }
        if (source == null || !Files.exists(source)) {
            throw new IllegalArgumentException("codegen needs a page file or a folder of page files, and there is no " + source);
        }
        // Every page file of the folder is read, also for one file: links are resolved to the page they lead to
        Path pagesDir = Files.isDirectory(source) ? source : source.toAbsolutePath().getParent();
        List<Path> all;
        try (Stream<Path> s = Files.list(pagesDir)) {
            all = s.filter(p -> p.toString().endsWith(".yaml")).sorted().toList();
        }
        boolean common = all.stream().anyMatch(p -> p.getFileName().toString().equals("common.yaml"));
        Map<Path, Page> read = new LinkedHashMap<>();
        for (Path f : all) {
            read.put(f, read(f));
        }
        Path one = source;
        List<Path> files = Files.isDirectory(source) ? all
                : List.of(all.stream().filter(p -> sameFile(p, one)).findFirst().orElse(one));
        if (testPkg == null) {
            testPkg = pkg.endsWith(".pages") ? pkg.substring(0, pkg.length() - ".pages".length()) + ".tests" : pkg + ".tests";
        }
        // A link or common() may only name a class that exists or is written now
        Path pkgDir = javaOut.resolve(pkg.replace('.', '/'));
        Set<String> available = new java.util.HashSet<>();
        for (Path f : files) {
            available.add(className(read.containsKey(f) ? read.get(f) : read(f)));
        }
        for (Page p : read.values()) {
            if (Files.exists(pkgDir.resolve(className(p) + ".java"))) {
                available.add(className(p));
            }
        }
        SignIn signIn = SignIn.of(read.values());
        for (Path f : files) {
            Page page = withLinks(read.containsKey(f) ? read.get(f) : read(f), read.values(), common, available::contains)
                    .loadedBy(read.values(), signIn);
            Path dir = pkgDir;
            String cls = className(page);
            if (single) {
                write(dir.resolve(cls + ".java"), javaClass(page, pkg), force);
            } else {
                write(dir.resolve(cls + "Base.java"), javaClass(page, pkg, cls + "Base", cls), true);
                Path own = dir.resolve(cls + ".java");
                if (Files.exists(own) && !force && !Files.readString(own, StandardCharsets.UTF_8).contains("extends " + cls + "Base")) {
                    System.out.println("  note     " + own + " does not extend " + cls + "Base: move your own methods into a class"
                            + " that does, or run again with --force (overwrites it) or --single-file");
                }
                write(own, ownClass(page, pkg, cls), force);
            }
            if (feature && !page.isCommon()) {
                write(featureOut.resolve(page.fileName() + ".feature"), feature(page), force);
            }
            if (test && !page.isCommon()) {
                String testCls = testClassName(page);
                write(javaOut.resolve(testPkg.replace('.', '/')).resolve(testCls + ".java"), testClass(page, pkg, testPkg, signIn), force);
            }
        }
        return 0;
    }

    private static boolean sameFile(Path a, Path b) {
        try {
            return Files.isSameFile(a, b);
        } catch (IOException e) {
            return a.toAbsolutePath().normalize().equals(b.toAbsolutePath().normalize());
        }
    }

    /** The page with the pages its links lead to (fingerprint href matched to the page files' urls). */
    static Page withLinks(Page page, java.util.Collection<Page> pages, boolean common,
                          java.util.function.Predicate<String> available) {
        Map<String, String> links = new LinkedHashMap<>();
        for (Element e : page.elements()) {
            String href = e.attr("href");
            if (e.kind() != Kind.CLICK || href.isBlank() || !e.placeholders().isEmpty()) {
                continue;
            }
            for (Page target : pages) {
                if (target.url() != null && !target.isCommon() && samePage(href, target.url())
                        && available.test(className(target))) {
                    links.put(e.name(), className(target));
                    break;
                }
            }
        }
        return new Page(page.pageName(), page.fileName(), page.url(), page.elements(), links,
                common && !page.isCommon() && available.test("CommonPage"), page.addedLater(), page.loaded());
    }

    /** /admin/people and /admin/people/ are one page; so are /orders/17 and /orders/18. */
    static boolean samePage(String href, String url) {
        String a = href.replaceFirst("^https?://[^/]+", "");
        String b = url.replaceFirst("^https?://[^/]+", "");
        try {
            return Urls.key("http://x" + (a.startsWith("/") ? a : "/" + a))
                    .equals(Urls.key("http://x" + (b.startsWith("/") ? b : "/" + b)));
        } catch (IllegalArgumentException e) {
            return false;   // not a url we can read (spaces, javascript: ...)
        }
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
        String text = Files.readString(file, StandardCharsets.UTF_8);
        Map<String, Object> root = YAML.readValue(text, Map.class);
        String fileName = file.getFileName().toString().replaceAll("\\.ya?ml$", "");
        String pageName = titleCase(fileName.replace('-', ' '));
        List<Element> elements = new ArrayList<>();
        Map<String, Object> raw = (Map<String, Object>) (root == null ? Map.of() : root.getOrDefault("elements", Map.of()));
        Map<String, Map<String, String>> fingerprints = fingerprints(file, fileName);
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
            Map<String, String> attrs = fingerprints.getOrDefault(e.getKey(), Map.of());
            Kind kind = Kind.valueOf(split[1]);
            if (kind == Kind.FIELD) {
                kind = byTag(attrs.getOrDefault("tag", tagOf(locators.get(0))), attrs);
            }
            elements.add(new Element(e.getKey(), split[0], kind, List.copyOf(placeholders), locators, attrs));
        }
        return new Page(pageName, fileName, root == null ? null : (String) root.get("url"), elements, Map.of(), false,
                addedLater(text, raw.keySet()), null);
    }

    private static final Pattern ADDED_BY = Pattern.compile("^\\s*#\\s*Added by PageGenerator\\b.*");

    /**
     * The elements written below the file's first "# Added by PageGenerator" comment: added after the first scan.
     * An element's line is "  Name:" (or the name quoted) at the elements' indent.
     */
    static Set<String> addedLater(String text, Set<String> names) {
        String[] lines = text.split("\\R");
        int marker = -1;
        for (int i = 0; i < lines.length && marker < 0; i++) {
            if (ADDED_BY.matcher(lines[i]).matches()) {
                marker = i;
            }
        }
        if (marker < 0) {
            return Set.of();
        }
        Set<String> later = new LinkedHashSet<>();
        for (int i = marker + 1; i < lines.length; i++) {
            String line = lines[i];
            if (!line.startsWith("  ") || line.startsWith("   ")) {
                continue;
            }
            String key = line.substring(2);
            for (String name : names) {
                if (key.startsWith(name + ":") || key.startsWith("'" + name.replace("'", "''") + "':")
                        || key.startsWith("\"" + name.replace("\\", "\\\\").replace("\"", "\\\"") + "\":")) {
                    later.add(name);
                }
            }
        }
        return later;
    }

    /**
     * What the page generator recorded about each element in {@code fingerprints/<page>.json} next to the pages
     * folder: its attributes (href, type ...) and "tag". Empty when there is no fingerprint file.
     */
    @SuppressWarnings("unchecked")
    private static Map<String, Map<String, String>> fingerprints(Path pageFile, String fileName) {
        Path parent = pageFile.toAbsolutePath().getParent();
        Path json = parent == null || parent.getParent() == null ? null
                : parent.getParent().resolve("fingerprints").resolve(fileName + ".json");
        if (json == null || !Files.exists(json)) {
            return Map.of();
        }
        Map<String, Map<String, String>> out = new LinkedHashMap<>();
        try {
            Map<String, Object> all = new ObjectMapper().readValue(json.toFile(), Map.class);
            for (Map.Entry<String, Object> e : all.entrySet()) {
                if (e.getValue() instanceof Map<?, ?> fp) {
                    Map<String, String> attrs = new LinkedHashMap<>();
                    if (fp.get("attrs") instanceof Map<?, ?> a) {
                        a.forEach((k, v) -> attrs.put(String.valueOf(k), String.valueOf(v)));
                    }
                    if (fp.get("tag") != null) {
                        attrs.put("tag", String.valueOf(fp.get("tag")));
                    }
                    out.put(e.getKey(), attrs);
                }
            }
        } catch (IOException | RuntimeException e) {
            System.out.println("  note     " + json + " could not be read (" + e.getMessage() + "): links and input types are not used");
        }
        return out;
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

    private static final Pattern TAG_ONLY = Pattern.compile("^(?:tag=|css=)?([a-zA-Z][a-zA-Z0-9]*)$");

    /** The tag a locator names on its own ({@code tag=body}, {@code css=main}), or "". */
    static String tagOf(String locator) {
        Matcher m = TAG_ONLY.matcher(locator.trim());
        return m.matches() ? m.group(1).toLowerCase(Locale.ROOT) : "";
    }

    /**
     * A name without a kind word ("Page body"): a field when its tag takes input or the tag is unknown,
     * a dropdown for select, otherwise text to read.
     */
    static Kind byTag(String tag, Map<String, String> attrs) {
        String role = attrs.getOrDefault("role", "");
        if (attrs.containsKey("contenteditable") || role.matches("textbox|searchbox|combobox|spinbutton")) {
            return Kind.FIELD;
        }
        return switch (tag == null ? "" : tag) {
            case "", "input", "textarea" -> Kind.FIELD;
            case "select" -> Kind.SELECT;
            default -> Kind.READ;
        };
    }

    /** One class with everything ({@code --single-file}). */
    static String javaClass(Page page, String pkg) {
        String cls = className(page);
        return javaClass(page, pkg, cls, cls);
    }

    /** The class for your own methods: written once, extends the generated base. */
    static String ownClass(Page page, String pkg, String cls) {
        return "package " + pkg + ";\n\n"
                + "/**\n * The " + page.pageName() + " page: add your own methods and checks here.\n"
                + " * Elements and generated methods are in {@link " + cls + "Base}, which --code rewrites from pages/"
                + page.fileName() + ".yaml.\n */\n"
                + "public class " + cls + " extends " + cls + "Base {\n}\n";
    }

    /**
     * The page object code. {@code cls} is the class written; {@code self} the page class methods return: the same
     * class for {@code --single-file}, otherwise the class that extends this generated base.
     */
    static String javaClass(Page page, String pkg, String cls, String self) {
        boolean base = !cls.equals(self);
        String me = base ? "self()" : "this";
        Element anchor = anchor(page);
        StringBuilder sb = new StringBuilder();
        sb.append("package ").append(pkg).append(";\n\n");
        sb.append("import com.accelerator.base.BasePage;\n");
        if (page.elements().stream().anyMatch(e -> isTable(e) && e.placeholders().isEmpty())) {
            sb.append("import com.accelerator.components.WebTable;\n");
        }
        if (anchor != null) {
            sb.append("import com.accelerator.config.ConfigManager;\n");
        }
        sb.append("import com.accelerator.core.PageElement;\n");
        boolean dates = page.elements().stream().anyMatch(e -> e.kind() == Kind.FIELD && e.attr("type").equals("date"));
        boolean files = page.elements().stream().anyMatch(e -> e.kind() == Kind.FIELD && e.attr("type").equals("file"));
        if (files) {
            sb.append("\nimport java.nio.file.Path;\n");
        }
        if (dates) {
            sb.append(files ? "" : "\n").append("import java.time.LocalDate;\n");
        }
        sb.append('\n');
        sb.append("/**\n * The ").append(page.pageName()).append(" page. Elements and url: pages/").append(page.fileName())
                .append(".yaml.\n * Generated on ").append(LocalDate.now());
        if (base) {
            sb.append(" by the page generator (--code), which rewrites this file:\n * add your own methods to {@link ")
                    .append(self).append("}.\n */\n");
            sb.append("public abstract class ").append(cls).append(" extends BasePage {\n\n");
        } else {
            sb.append(" by the page generator (--code): rename and extend freely.\n */\n");
            sb.append("public class ").append(cls).append(" extends BasePage {\n\n");
        }
        Map<Element, String> fields = new LinkedHashMap<>();
        Set<String> taken = new LinkedHashSet<>();
        for (Element e : page.elements()) {
            String field = unique(identifier(e.name(), false), taken);
            fields.put(e, field);
            if (e.placeholders().isEmpty()) {
                sb.append(base ? "    protected" : "    private").append(" final PageElement ").append(field)
                        .append(" = element(\"").append(escape(e.name())).append("\");\n");
            }
        }
        sb.append("\n    @Override\n    protected String pageFile() {\n        return \"").append(escape(page.pageName())).append("\";\n    }\n");
        if (base) {
            sb.append("\n    private ").append(self).append(" self() {\n        return (").append(self).append(") this;\n    }\n");
        }
        Set<String> methods = new LinkedHashSet<>(List.of("open", "isLoaded", "waitUntilLoaded", "self", "pageFile",
                "common", "whenLoaded", "openPath", "onOpened", "currentUrl", "refresh", "fillFrom"));
        openFor(sb, page, self);
        if (page.common()) {
            sb.append("\n    /** The header, menu and other parts every page has: pages/common.yaml. */\n")
                    .append("    public CommonPage common() {\n        return new CommonPage();\n    }\n");
        }
        if (anchor != null) {
            String f = fields.get(anchor);
            String what = escape(anchor.name()).replace("*/", "*\\/");
            sb.append("\n    /** True when \"").append(what).append("\" shows: the page has loaded. */\n")
                    .append("    public boolean isLoaded() {\n        return ").append(f).append(".isVisible();\n    }\n");
            sb.append("\n    /** Waits up to timeout.explicit for \"").append(what).append("\"; fails if the page does not load. */\n")
                    .append("    public ").append(self).append(" waitUntilLoaded() {\n")
                    .append("        if (!").append(f).append(".becomesVisible(ConfigManager.explicitTimeout())) {\n")
                    .append("            throw new AssertionError(\"").append(escape(page.pageName()))
                    .append(" page did not load: '").append(escape(anchor.name())).append("' is not visible at \" + currentUrl());\n")
                    .append("        }\n        return ").append(me).append(";\n    }\n");
            sb.append("\n    @Override\n    protected void onOpened() {\n        waitUntilLoaded();\n    }\n");
        }
        for (Map.Entry<Element, String> entry : fields.entrySet()) {
            Element e = entry.getKey();
            String f = entry.getValue();
            String b = identifier(e.base(), true);
            String lower = Character.toLowerCase(b.charAt(0)) + b.substring(1);
            if (!e.placeholders().isEmpty()) {
                placeholderMethods(sb, methods, e, f, b, lower, self, me);
                continue;
            }
            String type = e.attr("type");
            switch (e.kind()) {
                case FIELD -> {
                    if (type.equals("file")) {
                        method(sb, methods, "upload" + b, "    public " + self + " upload" + b + "(Path file) {\n        "
                                + "this." + f + ".upload(file);\n        return " + me + ";\n    }\n");
                        break;
                    }
                    if (DATE_TYPES.contains(type)) {
                        // typed keys depend on the browser's locale: set the value the way the input stores it
                        method(sb, methods, "fill" + b, "    /** The value as the " + type + " input stores it"
                                + (type.equals("date") ? ", e.g. 2026-12-31" : "") + ". */\n"
                                + "    public " + self + " fill" + b + "(String value) {\n        "
                                + "this." + f + ".fill(value);\n        return " + me + ";\n    }\n");
                        if (type.equals("date")) {
                            sb.append("\n    public ").append(self).append(" fill").append(b).append("(LocalDate date) {\n        ")
                                    .append("this.").append(f).append(".fill(date.toString());\n        return ").append(me).append(";\n    }\n");
                        }
                    } else {
                        method(sb, methods, "fill" + b, "    public " + self + " fill" + b + "(String value) {\n        "
                                + "this." + f + ".fill(value);\n        return " + me + ";\n    }\n");
                    }
                    method(sb, methods, lower + "Value", "    /** The value in the field now. */\n    public String " + lower
                            + "Value() {\n        return " + f + ".value();\n    }\n");
                }
                case CLICK -> {
                    String target = page.links().get(e.name());
                    if (target != null && !target.equals(self)) {
                        method(sb, methods, "click" + b, "    /** Opens the " + target.replaceAll("Page$", "") + " page. */\n"
                                + "    public " + target + " click" + b + "() {\n        "
                                + f + ".click();\n        return new " + target + "().whenLoaded();\n    }\n");
                    } else {
                        method(sb, methods, "click" + b, "    public " + self + " click" + b + "() {\n        "
                                + f + ".click();\n        return " + me + ";\n    }\n");
                    }
                }
                case SELECT -> {
                    method(sb, methods, "select" + b, "    /** Picks the first option containing the text. */\n"
                            + "    public " + self + " select" + b + "(String option) {\n        "
                            + "this." + f + ".selectContaining(option);\n        return " + me + ";\n    }\n");
                    method(sb, methods, lower + "Value", "    /** The text of the selected option. */\n    public String " + lower
                            + "Value() {\n        return " + f + ".selectedText();\n    }\n");
                }
                case CHECK -> {
                    method(sb, methods, "set" + b, "    public " + self + " set" + b + "(boolean ticked) {\n        if (ticked) {\n            "
                            + "this." + f + ".check();\n        } else {\n            " + "this." + f + ".uncheck();\n        }\n        return " + me + ";\n    }\n");
                    method(sb, methods, "is" + b, "    /** True when ticked. */\n    public boolean is" + b + "() {\n        return "
                            + f + ".isChecked();\n    }\n");
                }
                case RADIO -> {
                    method(sb, methods, "choose" + b, "    public " + self + " choose" + b + "() {\n        "
                            + f + ".check();\n        return " + me + ";\n    }\n");
                    method(sb, methods, "is" + b, "    /** True when chosen. */\n    public boolean is" + b + "() {\n        return "
                            + f + ".isChecked();\n    }\n");
                }
                case READ -> {
                    method(sb, methods, lower + "Text",
                            "    public String " + lower + "Text() {\n        return " + f + ".text();\n    }\n");
                    if (isTable(e)) {
                        method(sb, methods, lower + "Table", "    /** Rows and cells, by column header. */\n    public WebTable "
                                + lower + "Table() {\n        return new WebTable(" + f + ");\n    }\n");
                    }
                    if (isMessage(e)) {
                        method(sb, methods, "is" + b + "Visible", "    /** True when it shows now (messages appear after an action). */\n"
                                + "    public boolean is" + b + "Visible() {\n        return " + f + ".isVisible();\n    }\n");
                    }
                }
            }
        }
        sb.append("}\n");
        return sb.toString();
    }

    private static final Set<String> DATE_TYPES = Set.of("date", "datetime-local", "time", "month", "week");

    static boolean isTable(Element e) {
        return e.kind() == Kind.READ && (e.attr("tag").equals("table") || e.name().toLowerCase(Locale.ROOT).matches("(.*\\s)?table"));
    }

    static boolean isMessage(Element e) {
        return e.kind() == Kind.READ && e.name().toLowerCase(Locale.ROOT).matches("(.*\\s)?(message|error|toast|alert)");
    }

    /** An element with {@code ${...}} in its locators: the element itself, and its action, for the given values. */
    private static void placeholderMethods(StringBuilder sb, Set<String> methods, Element e, String f, String b, String lower,
                                           String self, String me) {
        List<String> names = e.placeholders().stream().map(p -> identifier(p, false)).toList();
        String params = String.join(", ", names.stream().map(p -> "String " + p).toList());
        String pairs = String.join(", ", e.placeholders().stream().map(p -> "\"" + p + "\", " + identifier(p, false)).toList());
        String call = f + "(" + String.join(", ", names) + ")";
        String forWhat = ", for the given " + String.join(", ", e.placeholders());
        method(sb, methods, f, "    /** " + e.name() + forWhat + ". */\n"
                + "    public PageElement " + f + "(" + params + ") {\n        return element(\"" + escape(e.name()) + "\", "
                + pairs + ");\n    }\n");
        switch (e.kind()) {
            case CLICK -> method(sb, methods, "click" + b, "    public " + self + " click" + b + "(" + params + ") {\n        "
                    + call + ".click();\n        return " + me + ";\n    }\n");
            case FIELD -> method(sb, methods, "fill" + b, "    public " + self + " fill" + b + "(" + params + ", String value) {\n        "
                    + call + ".fill(value);\n        return " + me + ";\n    }\n");
            case SELECT -> method(sb, methods, "select" + b, "    public " + self + " select" + b + "(" + params + ", String option) {\n        "
                    + call + ".selectContaining(option);\n        return " + me + ";\n    }\n");
            case CHECK, RADIO -> {
                method(sb, methods, "set" + b, "    public " + self + " set" + b + "(" + params + ", boolean ticked) {\n        if (ticked) {\n            "
                        + call + ".check();\n        } else {\n            " + call + ".uncheck();\n        }\n        return " + me + ";\n    }\n");
                method(sb, methods, "is" + b, "    public boolean is" + b + "(" + params + ") {\n        return " + call + ".isChecked();\n    }\n");
            }
            case READ -> method(sb, methods, lower + "Text", "    public String " + lower + "Text(" + params + ") {\n        return "
                    + call + ".text();\n    }\n");
        }
    }

    /**
     * The element whose presence shows the page has loaded: the first one in the page file with a stable locator,
     * usually the page's own heading. Elements merged later from dialogs and tabs come further down the file, so
     * they are not chosen. Positional locators, text with a record number in it (Order 17, EC-2026-00002), messages
     * (empty until an action), checkboxes and radios (often hidden behind a styled box) and elements with
     * placeholders don't count.
     */
    static Element anchor(Page page) {
        return page.loaded() != null ? page.loaded() : first(stable(page));
    }

    /**
     * As {@link #anchor(Page)}, but first among the elements no other page file finds the same way: a logo, a menu or
     * {@code css=main h1} shows on other pages too, so it can't tell that this one opened. On the sign-in page, the
     * user name field.
     */
    static Element anchor(Page page, java.util.Collection<Page> pages, SignIn signIn) {
        List<Element> stable = stable(page);
        if (signIn.isSignInPage(page)) {
            Element user = userField(stable, signIn);
            if (user != null) {
                return user;
            }
        }
        Set<String> elsewhere = new java.util.HashSet<>();
        for (Page p : pages) {
            if (!p.fileName().equals(page.fileName())) {
                p.elements().stream().filter(e -> !e.locators().isEmpty()).forEach(e -> elsewhere.add(e.locators().get(0)));
            }
        }
        List<Element> own = stable.stream().filter(e -> !pageWide(e) && !elsewhere.contains(e.locators().get(0))).toList();
        return first(own.isEmpty() ? stable : own);
    }

    /** The user name field: named by auth.username, else the last field before the password. */
    private static Element userField(List<Element> stable, SignIn signIn) {
        Element before = null;
        for (Element e : stable) {
            if (e.kind() == Kind.FIELD && e.name().equalsIgnoreCase(signIn.username())) {
                return e;
            }
        }
        for (Element e : stable) {
            if (isPassword(e)) {
                return before;
            }
            before = e.kind() == Kind.FIELD ? e : before;
        }
        return null;
    }

    /** Shown when the page opens: not an element added later (a dialog's or a form step's), unless there is no other. */
    private static List<Element> stable(Page page) {
        List<Element> all = page.elements().stream().filter(CodeGenerator::stableAnchor).toList();
        List<Element> onOpen = all.stream().filter(page::onOpen).toList();
        return onOpen.isEmpty() ? all : onOpen;
    }

    private static Element first(List<Element> stable) {
        // the page's own h1 first: header links, the menu and <body> are on every page, also on a sign-in screen
        return stable.stream().filter(CodeGenerator::isH1).findFirst()
                .or(() -> stable.stream().filter(e -> !pageWide(e)).findFirst())
                .or(() -> stable.stream().findFirst())
                .orElse(null);
    }

    private static boolean stableAnchor(Element e) {
        if (!e.placeholders().isEmpty() || e.locators().isEmpty() || e.kind() == Kind.CHECK || e.kind() == Kind.RADIO
                || e.name().toLowerCase(Locale.ROOT).matches(".*\\b(message|error|results|toast|preview)$")) {
            return false;
        }
        String first = e.locators().get(0);
        return !first.contains("nth-of-type") && !first.contains("nth-child") && !recordText(first);
    }

    /** The element is an h1: by its fingerprint's tag, or a locator that names h1. */
    static boolean isH1(Element e) {
        return e.attr("tag").equals("h1") || e.locators().stream().anyMatch(l -> l.matches("(?i).*(//h1\\b|(^css=|[\\s>])h1\\b).*"));
    }

    /** Found on every page, so it can't tell which page is open: {@code tag=body}, {@code css=main}. */
    static boolean pageWide(Element e) {
        return e.locators().stream().allMatch(l -> tagOf(l).matches("html|body|main|header|nav|footer"));
    }

    /** A text locator whose text has a record number (Order 17, EC-2026-00002) or a count stuck to a word (New13). */
    static boolean recordText(String locator) {
        if (!locator.startsWith("text=") && !locator.contains("normalize-space()=")) {
            return false;
        }
        return java.util.Arrays.stream(locator.replaceAll("^text=|^xpath=", "").split("[\\s'\"()\\[\\]=]+"))
                .anyMatch(w -> !w.isEmpty() && (Urls.ID.matcher(w).matches() || w.matches("[A-Za-z]+\\d+")));
    }

    /**
     * {@code open(String id)} when the page file's url names one record: {@code ${name}} placeholders become
     * parameters, and so do path segments that look like ids (17, a UUID, TR-2026-00123).
     */
    private static void openFor(StringBuilder sb, Page page, String self) {
        String url = page.url();
        if (url == null || url.isBlank()) {
            return;
        }
        List<String> params = new ArrayList<>();
        String expr;
        Matcher m = PLACEHOLDER.matcher(url);
        if (m.find()) {
            m.reset();
            StringBuilder e = new StringBuilder("path()");
            while (m.find()) {
                String p = identifier(m.group(1), false);
                if (!params.contains(p)) {
                    params.add(p);
                    e.append(".replace(\"").append(escape(m.group())).append("\", ").append(p).append(")");
                }
            }
            expr = e.toString();
        } else {
            int q = indexOfAny(url, '?', '#');
            String path = q < 0 ? url : url.substring(0, q);
            String rest = q < 0 ? "" : url.substring(q);
            // a hash route keeps its own path: /#/orders/17
            String prefix = "";
            if (rest.startsWith("#/") || rest.startsWith("#!/")) {
                prefix = path + rest.substring(0, rest.indexOf('/'));
                int q2 = rest.indexOf('?');
                path = q2 < 0 ? rest.substring(rest.indexOf('/')) : rest.substring(rest.indexOf('/'), q2);
                rest = q2 < 0 ? "" : rest.substring(q2);
            }
            List<String> parts = new ArrayList<>();
            StringBuilder literal = new StringBuilder(prefix);
            String[] segments = path.split("/", -1);
            for (int i = 0; i < segments.length; i++) {
                String seg = segments[i];
                if (i > 0) {
                    literal.append('/');
                }
                boolean named = seg.matches("\\{\\w+}");   // a url pattern's parameter: /orders/{id}
                if (!seg.isEmpty() && (named || Urls.ID.matcher(seg).matches())) {
                    String p = named ? identifier(seg.substring(1, seg.length() - 1), false)
                            : params.isEmpty() ? "id" : "id" + (params.size() + 1);
                    params.add(p);
                    parts.add("\"" + escape(literal.toString()) + "\"");
                    parts.add(p);
                    literal.setLength(0);
                } else {
                    literal.append(seg);
                }
            }
            if (params.isEmpty()) {
                return;
            }
            literal.append(rest);
            if (!literal.isEmpty()) {
                parts.add("\"" + escape(literal.toString()) + "\"");
            }
            expr = String.join(" + ", parts);
        }
        String args = String.join(", ", params.stream().map(p -> "String " + p).toList());
        sb.append("\n    /** Opens the page for another record. {@code open()} opens the one in the page file: ")
                .append(escape(url).replace("*/", "*\\/").replace("@", "{@literal @}")).append(" */\n")
                .append("    public ").append(self).append(" open(").append(args).append(") {\n")
                .append("        return openPath(").append(expr).append(");\n    }\n");
    }

    private static int indexOfAny(String s, char... chars) {
        int best = -1;
        for (char c : chars) {
            int i = s.indexOf(c);
            if (i >= 0 && (best < 0 || i < best)) {
                best = i;
            }
        }
        return best;
    }

    static String feature(Page page) {
        StringBuilder sb = new StringBuilder();
        sb.append("Feature: ").append(page.pageName()).append("\n");
        sb.append("  # Generated on ").append(LocalDate.now()).append(" from pages/").append(page.fileName())
                .append(".yaml. Replace the <values>, keep the steps you need and add the checks that matter.\n\n");
        // a url pattern (/orders/{id}) needs a record to open: the feature starts on the page instead
        String given = (page.url() != null && !com.accelerator.model.UrlPattern.isPattern(page.url())
                ? "    Given I am on the \"" : "    Given I am working on the \"") + page.pageName() + "\" page\n";
        List<Element> plain = page.elements().stream().filter(e -> e.placeholders().isEmpty()).toList();

        // What the page shows: its headings (by being there: the text may be styled in capitals)
        List<Element> headings = plain.stream().filter(e -> e.kind() == Kind.READ && !isMessage(e) && !isTable(e)
                && e.name().toLowerCase(Locale.ROOT).endsWith("heading")).limit(4).toList();
        sb.append("  Scenario: The ").append(page.pageName()).append(" page shows what it should\n").append(given);
        if (headings.isEmpty()) {
            sb.append("    Then the page should contain \"<expected>\"\n");
        }
        for (int i = 0; i < headings.size(); i++) {
            sb.append(i == 0 ? "    Then \"" : "    And \"").append(headings.get(i).name()).append("\" should be visible\n");
        }

        // The form: every field, dropdown, checkbox and radio, then the button that sends it
        List<Element> fields = plain.stream().filter(e -> e.kind() == Kind.FIELD && !e.attr("type").equals("file")
                && !DATE_TYPES.contains(e.attr("type"))).toList();
        List<Element> others = plain.stream().filter(e -> e.kind() == Kind.SELECT || e.kind() == Kind.CHECK || e.kind() == Kind.RADIO
                || (e.kind() == Kind.FIELD && (e.attr("type").equals("file") || DATE_TYPES.contains(e.attr("type"))))).toList();
        if (fields.isEmpty() && others.isEmpty()) {
            return sb.toString();
        }
        sb.append("\n  Scenario: Fill in the ").append(page.pageName()).append(" form\n").append(given);
        String when = "    When ";
        if (!fields.isEmpty()) {
            sb.append(when).append("I fill in the following:\n");
            when = "    And ";
            int width = fields.stream().mapToInt(e -> e.name().length()).max().orElse(10);
            for (Element e : fields) {
                sb.append("      | ").append(pad(e.name(), width)).append(" | <").append(e.base().toLowerCase(Locale.ROOT)).append("> |\n");
            }
        }
        boolean radioDone = false;
        for (Element e : others) {
            String value = e.base().toLowerCase(Locale.ROOT);
            switch (e.kind()) {
                case SELECT -> sb.append(when).append("I select \"<").append(value).append(">\" from \"").append(e.name()).append("\"\n");
                case CHECK -> sb.append(when).append("I check \"").append(e.name()).append("\"\n");
                case RADIO -> {
                    if (radioDone) {
                        continue;   // one choice per group is enough for a start
                    }
                    radioDone = true;
                    sb.append(when).append("I click \"").append(e.name()).append("\"\n");
                }
                default -> sb.append(when).append("I set the value \"<")
                        .append(e.attr("type").equals("date") ? "yyyy-mm-dd" : value).append(">\" into \"").append(e.name()).append("\"\n");
            }
            when = "    And ";
        }
        plain.stream().filter(e -> e.kind() == Kind.CLICK && !e.name().toLowerCase(Locale.ROOT).endsWith(" link"))
                .filter(e -> e.base().toLowerCase(Locale.ROOT).matches(".*\\b(save|submit|send|create|add|continue|next|confirm|apply"
                        + "|search|sign in|log in|login|register|book|update|request)\\b.*"))
                .findFirst()
                .or(() -> plain.stream().filter(e -> e.kind() == Kind.CLICK && e.name().toLowerCase(Locale.ROOT).endsWith("button")).findFirst())
                .ifPresent(e -> sb.append("    And I click \"").append(e.name()).append("\"\n"));
        plain.stream().filter(CodeGenerator::isMessage).findFirst()
                .ifPresentOrElse(e -> sb.append("    Then \"").append(e.name()).append("\" should contain the text \"<expected>\"\n"),
                        () -> sb.append("    Then the page should contain \"<expected>\"\n"));
        return sb.toString();
    }

    /**
     * {@code validCredentialsSignIn()} for the sign-in page: fills the form named by auth.username, auth.password
     * and auth.submit with the test user, then checks the sign-in worked the way Auth checks it. When one of those
     * names isn't an element of the page, a comment saying which one instead.
     */
    static String signInTest(Page page, SignIn signIn) {
        Map<String, Element> byName = new LinkedHashMap<>();
        page.elements().forEach(e -> byName.put(e.name(), e));
        List<String> missing = new ArrayList<>();
        for (String n : List.of(signIn.username(), signIn.password(), signIn.submit())) {
            if (!byName.containsKey(n)) {
                missing.add(n);
            }
        }
        if (!missing.isEmpty()) {
            return "\n    // No validCredentialsSignIn test: auth.username, auth.password and auth.submit name elements this page"
                    + "\n    // doesn't have (" + String.join(", ", missing) + "). Set them to names in pages/" + page.fileName()
                    + ".yaml and generate again.\n";
        }
        String cls = className(page);
        String user = "fill" + identifier(byName.get(signIn.username()).base(), true);
        String pass = "fill" + identifier(byName.get(signIn.password()).base(), true);
        String submit = "click" + identifier(byName.get(signIn.submit()).base(), true);
        boolean marker = !ConfigManager.get("auth.signed.in", "").isEmpty();
        StringBuilder sb = new StringBuilder();
        sb.append("\n    @Test(description = \"Valid credentials sign in\")\n");
        sb.append("    public void validCredentialsSignIn() {\n");
        sb.append("        // The test user SignedInTest uses: users.<alias>.username and the secret users.<alias>.password\n");
        sb.append("        String alias = ConfigManager.get(\"auth.default.user\", \"user\");\n");
        sb.append("        if (ConfigManager.get(\"users.\" + alias + \".username\", \"\").isBlank()) {\n");
        sb.append("            throw new SkipException(\"No test user '\" + alias + \"': set \"\n");
        sb.append("                    + ConfigManager.envName(\"users.\" + alias + \".username\") + \" and \"\n");
        sb.append("                    + ConfigManager.envName(\"users.\" + alias + \".password\"));\n");
        sb.append("        }\n");
        sb.append("        Credentials user = Credentials.of(alias);\n");
        sb.append("        ").append(cls).append(" page = new ").append(cls).append("().open();\n");
        sb.append("        page.").append(user).append("(user.username())\n");
        sb.append("                .").append(pass).append("(user.password())\n");
        sb.append("                .").append(submit).append("();\n\n");
        if (marker) {
            sb.append("        // As Auth checks it: auth.signed.in is shown and the sign-in form has gone\n");
            sb.append("        Verify.isTrue(\"Signed in\", () -> new com.accelerator.auth.FormSignIn().isSignedIn(driver()));\n");
        } else {
            sb.append("        // auth.signed.in isn't set: checks only that the sign-in form has gone. Set it to an element that is\n");
            sb.append("        // only shown when signed in (\"Page > Element\") for a stronger check.\n");
            sb.append("        Verify.isTrue(\"Sign-in form gone\", () -> !page.isLoaded());\n");
        }
        sb.append("    }\n");
        return sb.toString();
    }

    /** "Admin People Details" -> AdminPeopleDetailsTest. */
    static String testClassName(Page page) {
        return className(page).replaceAll("Page$", "") + "Test";
    }

    /**
     * {@code --test}: a TestNG class per page that opens it and checks it loaded, with its headings, and a start for
     * filling in its form. Written once: make it yours.
     */
    static String testClass(Page page, String pkg, String testPkg) {
        return testClass(page, pkg, testPkg, SignIn.NONE);
    }

    /**
     * As {@link #testClass(Page, String, String)}; pages behind the sign-in extend SignedInTest, and the sign-in
     * page gets a test that signs in with the test user.
     */
    static String testClass(Page page, String pkg, String testPkg, SignIn signIn) {
        boolean signedIn = signIn.needed(page);
        String signInTest = signIn.isSignInPage(page) ? signInTest(page, signIn) : "";
        String cls = className(page);
        String test = testClassName(page);
        Element anchor = anchor(page);
        List<Element> plain = page.elements().stream().filter(e -> e.placeholders().isEmpty()).toList();
        // a record's page (orders/{id}): open() needs the values, which only the test can know
        List<String> urlValues = page.url() == null || !com.accelerator.model.UrlPattern.isPattern(page.url()) ? List.of()
                : com.accelerator.model.UrlPattern.names(page.url());
        StringBuilder sb = new StringBuilder();
        sb.append("package ").append(testPkg).append(";\n\n");
        if (signInTest.startsWith("\n    @Test")) {
            sb.append("import com.accelerator.auth.Credentials;\n");
        }
        sb.append(signedIn ? "import com.accelerator.base.SignedInTest;\n" : "import com.accelerator.base.BaseTest;\n");
        if (signInTest.startsWith("\n    @Test")) {
            sb.append("import com.accelerator.config.ConfigManager;\n");
        }
        sb.append("import com.accelerator.core.Verify;\n");
        if (!urlValues.isEmpty()) {
            sb.append("import com.accelerator.data.Variables;\n");
        }
        if (!testPkg.equals(pkg)) {
            sb.append("import ").append(pkg).append('.').append(cls).append(";\n");
        }
        if (signInTest.startsWith("\n    @Test") || !urlValues.isEmpty()) {
            sb.append("import org.testng.SkipException;\n");
        }
        sb.append("import org.testng.annotations.Test;\n\n");
        sb.append("/**\n * The ").append(page.pageName()).append(" page (pages/").append(page.fileName())
                .append(".yaml). Written by the page generator (--code --test) on ").append(LocalDate.now())
                .append(":\n * a start, kept from now on. ")
                .append(signedIn ? "Each test signs in as the test user first (SignedInTest: auth.default.user)."
                        : signIn.isSignInPage(page) ? "The sign-in page: its tests start signed out."
                        : "No sign-in page was found, so tests start signed out.")
                .append("\n */\n");
        sb.append("public class ").append(test).append(signedIn ? " extends SignedInTest {\n\n" : " extends BaseTest {\n\n");
        sb.append("    @Test(description = \"The ").append(escape(page.pageName())).append(" page opens\")\n");
        sb.append("    public void opens() {\n");
        if (!urlValues.isEmpty()) {
            String example = urlValues.stream().map(n -> "Variables.put(\"" + escape(n) + "\", \"17\");")
                    .collect(java.util.stream.Collectors.joining(" "));
            sb.append("        // ").append(page.url()).append(" is one record's page: give it a record the test user can see, e.g.\n")
                    .append("        //   ").append(example).append('\n');
            sb.append("        if (").append(urlValues.stream().map(n -> "!Variables.has(\"" + escape(n) + "\")")
                            .collect(java.util.stream.Collectors.joining(" || "))).append(") {\n")
                    .append("            throw new SkipException(\"").append(escape(page.pageName())).append(": ")
                    .append(escape(page.url())).append(" needs a value for each of ").append(escape(String.join(", ", urlValues)))
                    .append(": set it first, e.g. ").append(escape(example)).append("\");\n")
                    .append("        }\n");
        }
        sb.append("        ").append(cls).append(" page = new ").append(cls).append("().open();\n");
        if (anchor != null) {
            sb.append("\n        Verify.isTrue(\"").append(escape(page.pageName())).append(" page loaded\", page::isLoaded);\n");
        }
        List<String> notChecked = new ArrayList<>();
        for (Element e : plain) {
            if (e.kind() != Kind.READ || isMessage(e) || isTable(e) || !e.name().toLowerCase(Locale.ROOT).endsWith("heading")) {
                continue;
            }
            String first = e.locators().get(0);
            if (!first.startsWith("text=") || recordText(first)) {
                continue;
            }
            String text = first.substring("text=".length()).trim();
            if (!page.onOpen(e)) {
                notChecked.add(e.name());
                continue;
            }
            String b = identifier(e.base(), true);
            String getter = Character.toLowerCase(b.charAt(0)) + b.substring(1) + "Text";
            // the heading may be styled in capitals: compare without case
            sb.append("        Verify.isTrue(\"").append(escape(e.name())).append(" says ").append(escape(text))
                    .append("\", () -> page.").append(getter).append("().equalsIgnoreCase(\"").append(escape(text)).append("\"));\n");
        }
        if (!notChecked.isEmpty()) {
            sb.append("        // Not checked here: added to the page file after its first scan (Capture, --explore), so shown only\n")
                    .append("        // after a click (a dialog, a selected row, a form step). Click first, then check:\n")
                    .append("        //   ").append(String.join(", ", notChecked)).append('\n');
        }
        sb.append("    }\n");
        sb.append(signInTest);
        List<String> steps = new ArrayList<>();
        for (Element e : plain) {
            String b = identifier(e.base(), true);
            switch (e.kind()) {
                case FIELD -> {
                    if (!e.attr("type").equals("file")) {
                        steps.add("fill" + b + "(\"" + (e.attr("type").equals("date") ? "2026-12-31" : "...") + "\")");
                    }
                }
                case SELECT -> steps.add("select" + b + "(\"...\")");
                case CHECK -> steps.add("set" + b + "(true)");
                default -> {
                }
            }
            if (steps.size() == 3) {
                break;
            }
        }
        plain.stream().filter(e -> e.kind() == Kind.CLICK && e.name().toLowerCase(Locale.ROOT).endsWith("button")).findFirst()
                .ifPresent(e -> steps.add("click" + identifier(e.base(), true) + "()"));
        if (!steps.isEmpty()) {
            sb.append("\n    // Next: fill in the form and check the result, e.g.\n");
            sb.append("    //   new ").append(cls).append("().open()\n");
            for (String s : steps) {
                sb.append("    //           .").append(s).append('\n');
            }
        }
        sb.append("}\n");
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
