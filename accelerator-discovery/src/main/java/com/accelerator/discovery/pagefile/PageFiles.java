package com.accelerator.discovery.pagefile;


import com.accelerator.discovery.scan.ScannedElement;
import com.accelerator.discovery.scan.Scanner;
import com.accelerator.discovery.support.TextFile;
import com.accelerator.discovery.support.Urls;
import com.accelerator.model.PageFileReader;
import com.accelerator.model.PageModel;
import com.accelerator.repository.ObjectRepository;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

/**
 * The one place that reads and writes page files (src/test/resources/pages/*.yaml) for the generator, the recorder,
 * the record comparison and --heal.
 * <p>
 * Page files are edited as text, never parsed and written back: that is how a person's renames, comments and order
 * survive every change the tools make. YAML is parsed only to read the url and the elements.
 */
public final class PageFiles {

    /** Marks a sample page file (the project template's home.yaml) that the first scan of its page replaces. */
    static final String PLACEHOLDER = "# placeholder:";

    /** What a page file says: its url (null if it has none) and each element's locators, in the file's order. */
    public record Contents(Object url, Map<String, List<String>> elements) {
    }

    private PageFiles() {
    }

    // ---------------------------------------------------------------- reading

    /** The url and elements of a page file's text. */
    public static Contents read(String yaml) throws IOException {
        com.accelerator.model.PageModel page = com.accelerator.model.PageFileReader.read("page", yaml, "page file");
        Map<String, List<String>> elements = new LinkedHashMap<>();
        page.elements().forEach((name, e) -> elements.put(name, e.locators()));
        return new Contents(page.url(), elements);
    }

    /**
     * What the page at {@code url} is called in the project: after the page file in {@code dir} that has its address
     * already, whatever that is called, else {@link Urls#pageName}. Several files can have one address (the states
     * --explore finds): the shortest name is the page's. Not login.yaml, whose form can be shown at any address.
     */
    public static String nameFor(Path dir, String url) {
        String usual = Urls.pageName(url);
        if (!Files.isDirectory(dir) || Files.exists(dir.resolve(ObjectRepository.fileName(usual) + ".yaml"))) {
            return usual;
        }
        String address = address(Urls.pattern(url));
        return byAddress(dir).entrySet().stream().filter(e -> address(e.getKey()).equals(address))
                .map(Map.Entry::getValue).findFirst().orElse(usual);
    }

    /** The project's page files: url as written in the file -> the page's name. */
    public static Map<String, String> byAddress(Path dir) {
        Map<String, String> out = new LinkedHashMap<>();
        if (!Files.isDirectory(dir)) {
            return out;
        }
        try (java.util.stream.Stream<Path> files = Files.list(dir)) {
            for (Path f : files.filter(p -> p.toString().endsWith(".yaml"))
                    .sorted(java.util.Comparator.comparingInt((Path p) -> p.getFileName().toString().length())
                            .thenComparing(Path::toString)).toList()) {
                String stem = f.getFileName().toString().replaceFirst("\\.yaml$", "");
                if (stem.equals("login") || f.getFileName().toString().equals(CommonElements.FILE) || placeholder(f)) {
                    continue;
                }
                java.util.regex.Matcher m = URL_LINE.matcher(Files.readString(f, StandardCharsets.UTF_8));
                String name = java.util.Arrays.stream(stem.split("-")).filter(w -> !w.isEmpty())
                        .map(w -> Character.toUpperCase(w.charAt(0)) + w.substring(1))
                        .collect(java.util.stream.Collectors.joining(" "));
                if (m.find() && !m.group(1).isEmpty() && ObjectRepository.fileName(name).equals(stem)) {
                    out.putIfAbsent(m.group(1).replaceFirst("^https?://[^/]+", ""), name);
                }
            }
        } catch (IOException | java.io.UncheckedIOException e) {
            // a file that can't be read has no say in the name
        }
        return out;
    }

    private static final java.util.regex.Pattern URL_LINE =
            java.util.regex.Pattern.compile("(?m)^url\\s*:\\s*[\"']?([^\"'\\s#]*(?:#/[^\"'\\s]*)?)");

    private static String address(String path) {
        return Urls.key("http://x" + (path.startsWith("/") ? path : "/" + path));
    }

    /** A sample file the first scan replaces instead of merging into: it has a {@value #PLACEHOLDER} line. */
    public static boolean placeholder(Path file) {
        try {
            return Files.isRegularFile(file)
                    && Files.readAllLines(file, StandardCharsets.UTF_8).stream().anyMatch(l -> l.startsWith(PLACEHOLDER));
        } catch (IOException e) {
            return false;
        }
    }

    /** The page files directly in the folder, by name. */
    public static List<Path> in(Path dir) throws IOException {
        try (Stream<Path> files = Files.list(dir)) {
            return files.filter(p -> p.toString().endsWith(".yaml")).sorted().toList();
        }
    }

    /** The page files in the folder and the folders in it; none when there is no such folder. */
    public static List<Path> under(Path dir) throws IOException {
        if (dir == null || !Files.isDirectory(dir)) {
            return List.of();
        }
        try (Stream<Path> files = Files.walk(dir)) {
            return files.filter(p -> p.toString().endsWith(".yaml")).sorted().toList();
        }
    }

    public static void requireFolder(Path pages) throws IOException {
        if (!Files.isDirectory(pages)) {
            throw new IOException("No pages folder " + pages.toAbsolutePath());
        }
    }

    /** The page file as the tests read it, or null for a broken one: validate reports those. */
    public static PageModel model(Path file) throws IOException {
        String text = Files.readString(file, StandardCharsets.UTF_8);
        try {
            return PageFileReader.read(file.getFileName().toString().replaceFirst("\\.yaml$", ""), text, file.toString());
        } catch (RuntimeException e) {
            return null;
        }
    }

    // ---------------------------------------------------------------- writing

    /** Writes a page file, creating its folder. */
    public static void write(Path file, String text) throws IOException {
        TextFile.write(file, text);
    }

    /**
     * Path from the pages folder to the page file schema, copying the schema to schemas/page.schema.json in the
     * project the first time. Null if it can't be written (the line is then left out).
     */
    public static String schemaReference(Path pagesDir) {
        Path schema = Path.of("schemas", "page.schema.json");
        try {
            if (!Files.exists(schema)) {
                try (InputStream in = PageFiles.class.getClassLoader().getResourceAsStream("schemas/page.schema.json")) {
                    if (in == null) {
                        return null;
                    }
                    Files.createDirectories(schema.getParent());
                    Files.write(schema, in.readAllBytes());
                }
            }
            try {
                return pagesDir.toAbsolutePath().normalize().relativize(schema.toAbsolutePath().normalize())
                        .toString().replace('\\', '/');
            } catch (IllegalArgumentException otherDrive) {
                return schema.toAbsolutePath().normalize().toUri().toString();
            }
        } catch (IOException e) {
            return null;
        }
    }

    /** A new page file: the schema line (if any), where it came from, the url and the elements. */
    public static String render(String pageUrl, String fullUrl, List<ScannedElement> elements, String schema) {
        return render(pageUrl, fullUrl, elements, schema, Map.of());
    }

    /** A new page file with a {@code frames:} section: the page file's name of each iframe -> its locator. */
    public static String render(String pageUrl, String fullUrl, List<ScannedElement> elements, String schema,
                         Map<String, String> frames) {
        StringBuilder sb = new StringBuilder();
        if (schema != null) {
            // Autocomplete and checks in VS Code (YAML extension) and IntelliJ
            sb.append("# yaml-language-server: $schema=").append(schema).append('\n');
        }
        sb.append("# Generated by PageGenerator on ").append(now()).append(" from ").append(fullUrl).append('\n');
        sb.append("# Review the names: steps refer to elements by these names, so rename freely.\n");
        sb.append("# Elements marked REVIEW only have a position-based locator; ask for a test id if you can.\n");
        sb.append("schemaVersion: ").append(com.accelerator.model.PageModel.CURRENT_VERSION).append('\n');
        sb.append("url: ").append(scalar(pageUrl)).append('\n');
        appendFrames(sb, frames);
        sb.append("elements:\n");
        appendElements(sb, elements);
        return sb.toString();
    }

    /** {@code existing} with the elements added at its end, under the comment line {@code "  # " + note}. */
    public static String append(String existing, String note, List<ScannedElement> elements) {
        StringBuilder sb = new StringBuilder(existing);
        if (!existing.endsWith("\n")) {
            sb.append('\n');
        }
        sb.append("  # ").append(note).append('\n');
        appendElements(sb, elements);
        return sb.toString();
    }

    private static void appendElements(StringBuilder sb, List<ScannedElement> elements) {
        for (ScannedElement e : elements) {
            String review = "weak".equals(e.quality) ? "   # REVIEW: position-based" : "";
            if (e.review != null) {
                review += "   # REVIEW: " + e.review;
            }
            if (!e.params.isEmpty()) {
                review += "   # " + String.join(", ", e.params.entrySet().stream()
                        .map(p -> "${" + p.getKey() + "}: e.g. " + p.getValue()).toList());
            }
            if (e.longForm()) {
                sb.append("  ").append(scalar(e.name)).append(':').append(review).append('\n');
                sb.append("    kind: ").append(e.kindLabel()).append('\n');
                if (e.frame != null) {
                    sb.append("    frame: ").append(scalar(e.frame)).append('\n');
                }
                if (e.locators.size() == 1) {
                    sb.append("    locators: ").append(scalar(e.locators.get(0))).append('\n');
                } else {
                    sb.append("    locators:\n");
                    for (String loc : e.locators) {
                        sb.append("      - ").append(scalar(loc)).append('\n');
                    }
                }
                if (!e.rules.isEmpty()) {
                    sb.append("    rules:\n");
                    e.rules.forEach((k, v) -> sb.append("      ").append(k).append(": ").append(ruleValue(v)).append('\n'));
                }
            } else if (e.locators.size() == 1) {
                sb.append("  ").append(scalar(e.name)).append(": ").append(scalar(e.locators.get(0))).append(review).append('\n');
            } else {
                sb.append("  ").append(scalar(e.name)).append(':').append(review).append('\n');
                for (String loc : e.locators) {
                    sb.append("    - ").append(scalar(loc)).append('\n');
                }
            }
        }
    }

    private static void appendFrames(StringBuilder sb, Map<String, String> frames) {
        if (frames.isEmpty()) {
            return;
        }
        sb.append("frames:\n");
        frames.forEach((name, locator) -> sb.append("  ").append(scalar(name)).append(": ").append(scalar(locator)).append('\n'));
    }

    /** A rule's value: true/false and whole numbers as they are, a list in [...], text quoted when needed. */
    private static String ruleValue(Object v) {
        if (v instanceof Boolean || v instanceof Integer) {
            return String.valueOf(v);
        }
        if (v instanceof List<?> list) {
            return "[" + String.join(", ", list.stream().map(o -> flowScalar(String.valueOf(o))).toList()) + "]";
        }
        return scalar(String.valueOf(v));
    }

    /** {@link #scalar}, also quoting what has a meaning inside [...]: commas and brackets. */
    static String flowScalar(String s) {
        String plain = scalar(s);
        if (plain.startsWith("\"") || s.chars().noneMatch(c -> ",[]{}".indexOf(c) >= 0)) {
            return plain;
        }
        return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }

    /**
     * A field named after the label above it that the file has under the name it had before ("Input"): what the file
     * finds it by is one of its fallbacks, and those find nothing else on the page now.
     */
    private static boolean hasOldName(ScannedElement e, Set<String> firstLocators) {
        return !e.strategies.isEmpty() && "group-label".equals(e.strategies.get(0))
                && e.locators.stream().anyMatch(l -> firstLocators.contains(l.trim()));
    }

    /**
     * An element is already in the file if its best locator is there, or if a fallback is there under the same name.
     * A fallback alone isn't enough: generic ones (button[type='submit'], input[type='checkbox']) are shared by
     * different elements, e.g. an "Add expense" and a "Save expense" button in the same form.
     */
    static boolean known(ScannedElement e, Set<String> knownLocators, Set<String> knownNames) {
        if (e.locators.isEmpty()) {
            return false;
        }
        if (knownLocators.contains(e.locators.get(0).trim())) {
            return true;
        }
        if (e.slot) {
            // one element per row: the file has it under this name, or with a placeholder of another name
            return knownNames.contains(e.name.toLowerCase()) || knownLocators.stream().filter(l -> l.contains("${"))
                    .anyMatch(l -> e.locators.stream().anyMatch(own -> sameForRow(l, own, e)));
        }
        // a table's select-all is known by any locator: files from before rows call it "Checkbox"
        return (knownNames.contains(e.name.toLowerCase()) || e.name.equals("Select all checkbox"))
                && e.locators.stream().anyMatch(l -> knownLocators.contains(l.trim()));
    }

    private static final java.util.regex.Pattern ANY_PLACEHOLDER = java.util.regex.Pattern.compile("\\$\\{[^}]+}");

    /** Both locators are the same once the placeholders of {@code mine} and of the scanned one hold this page's row. */
    private static boolean sameForRow(String mine, String scanned, ScannedElement e) {
        String value = e.params.values().stream().findFirst().orElse("");
        return e.params.size() == 1 && ANY_PLACEHOLDER.matcher(mine)
                .replaceAll(java.util.regex.Matcher.quoteReplacement(value)).equals(e.resolved(scanned));
    }

    /** The lines of the element {@code name} as the file has them (its name line and everything under it), or null. */
    public static String block(String content, String name) {
        List<String> lines = List.of(content.split("\n", -1));
        int start = keyLine(lines, name);
        return start < 0 ? null : String.join("\n", lines.subList(start, blockEnd(lines, start)));
    }

    /** {@code content} without the element {@code name}: its name line and everything under it. */
    public static String removeElement(String content, String name) {
        List<String> lines = new ArrayList<>(List.of(content.split("\n", -1)));
        int start = keyLine(lines, name);
        if (start < 0) {
            return content;
        }
        lines.subList(start, blockEnd(lines, start)).clear();
        return String.join("\n", lines);
    }

    /**
     * The file with the scanned elements it doesn't have yet added at the end (names made unique), keeping
     * everything else as it is. Null if nothing is new. {@code scanned} is left holding only the added elements.
     */
    static String merge(Path file, List<ScannedElement> scanned) throws IOException {
        return merge(file, scanned, Map.of());
    }

    /**
     * {@link #merge(Path, List)} for a scan that found elements in iframes: {@code frames} names the scan's frames
     * (name -> locator). A frame the file doesn't have yet is added to its {@code frames:} section; one it has under
     * another name (the same locator) keeps the file's name.
     */
    static String merge(Path file, List<ScannedElement> scanned, Map<String, String> frames) throws IOException {
        String existing = Files.readString(file, StandardCharsets.UTF_8);
        String merged = mergeElements(file, existing, scanned);
        if (merged == null) {
            return null;
        }
        Map<String, String> fileFrames = com.accelerator.model.PageFileReader.read("page", existing, file.toString()).frames();
        Map<String, String> newFrames = new LinkedHashMap<>();
        Map<String, String> renamed = new java.util.HashMap<>();
        Set<String> taken = new HashSet<>();
        fileFrames.keySet().forEach(n -> taken.add(n.toLowerCase()));
        for (ScannedElement e : scanned) {
            if (e.frame == null || renamed.containsKey(e.frame)) {
                continue;
            }
            String locator = frames.get(e.frame);
            if (locator == null) {
                continue;   // the caller didn't say where the frame is: keep the name as it is
            }
            String same = fileFrames.entrySet().stream().filter(f -> f.getValue().equals(locator))
                    .map(Map.Entry::getKey).findFirst().orElse(null);
            String name = same != null ? same : Scanner.uniqueName(e.frame, taken);
            renamed.put(e.frame, name);
            if (same == null) {
                newFrames.put(name, locator);
            }
        }
        if (!renamed.isEmpty()) {
            scanned.forEach(e -> e.frame = e.frame == null ? null : renamed.getOrDefault(e.frame, e.frame));
            merged = append(existing, "Added by PageGenerator on " + now(), scanned);
        }
        return newFrames.isEmpty() ? merged : addFrames(merged, newFrames);
    }

    /** {@code text} with these frames added to its {@code frames:} section, which is made before elements: if needed. */
    static String addFrames(String text, Map<String, String> frames) {
        List<String> lines = new ArrayList<>(List.of(text.split("\n", -1)));
        StringBuilder entries = new StringBuilder();
        frames.forEach((name, locator) -> entries.append("  ").append(scalar(name)).append(": ").append(scalar(locator)).append('\n'));
        List<String> add = List.of(entries.toString().split("\n"));
        int framesLine = -1;
        int elementsLine = -1;
        for (int i = 0; i < lines.size(); i++) {
            if (lines.get(i).matches("^frames\\s*:\\s*(#.*)?$")) {
                framesLine = i;
            } else if (lines.get(i).matches("^elements\\s*:.*")) {
                elementsLine = i;
            }
        }
        if (framesLine >= 0) {
            int end = framesLine + 1;
            while (end < lines.size() && (lines.get(end).startsWith(" ") || lines.get(end).isBlank())) {
                end++;
            }
            while (end > framesLine + 1 && lines.get(end - 1).isBlank()) {
                end--;
            }
            lines.addAll(end, add);
        } else {
            List<String> block = new ArrayList<>();
            block.add("frames:");
            block.addAll(add);
            lines.addAll(elementsLine, block);
        }
        return String.join("\n", lines);
    }

    private static String mergeElements(Path file, String existing, List<ScannedElement> scanned) throws IOException {
        Set<String> knownLocators = new HashSet<>();
        Set<String> knownNames = new HashSet<>();
        Set<String> firstLocators = new HashSet<>();
        read(existing).elements().forEach((name, locators) -> {
            knownNames.add(name.toLowerCase());
            locators.stream().findFirst().ifPresent(l -> firstLocators.add(l.trim()));
            locators.forEach(l -> knownLocators.add(l.trim()));
        });

        List<ScannedElement> added = new ArrayList<>();
        for (ScannedElement e : scanned) {
            if (!known(e, knownLocators, knownNames) && !hasOldName(e, firstLocators)) {
                e.name = Scanner.uniqueName(e.name, knownNames);
                added.add(e);
            }
        }
        if (added.isEmpty()) {
            return null;
        }
        String lastTopLevelKey = existing.lines()
                .filter(l -> !l.isBlank() && !l.startsWith("#") && !Character.isWhitespace(l.charAt(0)))
                .reduce((a, b) -> b).orElse("");
        if (!lastTopLevelKey.startsWith("elements:") || lastTopLevelKey.contains("{")) {
            throw new IllegalArgumentException("--merge needs 'elements:' to be the last section of " + file
                    + " (block style). Move it to the end or use --force.");
        }
        scanned.clear();
        scanned.addAll(added);
        return append(existing, "Added by PageGenerator on " + now(), added);
    }

    /**
     * Replaces one element's block in the page file, keeping everything else, comments included: renames it and
     * gives it these locators. In the long form ({@code locators:} under the name) only the name and the locators
     * change; kind, rules and the rest stay.
     */
    public static String replaceBlock(String content, String name, String newName, List<String> locators) {
        List<String> lines = new ArrayList<>(List.of(content.split("\n", -1)));
        int start = keyLine(lines, name);
        if (start < 0) {
            return content;
        }
        String key = lines.get(start);
        String comment = key.contains("   # ") && !key.contains("REVIEW") ? key.substring(key.indexOf("   # ")) : "";
        int end = blockEnd(lines, start);
        List<String> block = rewrite(lines, start, end, newName, locators, comment);
        for (int i = end - 1; i >= start; i--) {
            lines.remove(i);
        }
        lines.addAll(start, block);
        return String.join("\n", lines);
    }

    /**
     * Replaces the element {@code name} in {@code lines} with the comment line {@code "  # " + note} and the element
     * with {@code locators} (in the long form only its locators change). False if the element isn't there.
     */
    public static boolean replaceElement(List<String> lines, String name, String note, List<String> locators) {
        int start = keyLine(lines, name);
        if (start < 0) {
            return false;
        }
        int end = blockEnd(lines, start);
        List<String> block = new ArrayList<>();
        block.add("  # " + note);
        block.addAll(rewrite(lines, start, end, name, locators, ""));
        for (int i = end - 1; i >= start; i--) {
            lines.remove(i);
        }
        lines.addAll(start, block);
        return true;
    }

    /** The line after an element's block: its name line and every more indented line after it. */
    private static int blockEnd(List<String> lines, int start) {
        int end = start + 1;
        while (end < lines.size() && lines.get(end).startsWith("    ")) {
            end++;
        }
        return end;
    }

    private static final java.util.regex.Pattern LOCATORS_KEY = java.util.regex.Pattern.compile("^    locators\\s*:.*");

    /** The new lines for the element block lines[start, end): renamed, with these locators. */
    private static List<String> rewrite(List<String> lines, int start, int end, String newName, List<String> locators,
                                        String keyComment) {
        String key = lines.get(start);
        if (key.matches("^  .*:\\s*\\{.*")) {
            throw new IllegalArgumentException("'" + newName + "' is written as {...} on one line; write it in block style"
                    + " (kind:, locators: ... on their own lines) so the tools can update its locators");
        }
        List<String> out = new ArrayList<>();
        int locatorsLine = -1;
        for (int i = start + 1; i < end; i++) {
            if (LOCATORS_KEY.matcher(lines.get(i)).matches()) {
                locatorsLine = i;
                break;
            }
        }
        if (locatorsLine < 0) {
            // the short form: a locator or a list of locators
            if (locators.size() == 1) {
                out.add("  " + scalar(newName) + ": " + scalar(locators.get(0)) + keyComment);
            } else {
                out.add("  " + scalar(newName) + ":" + keyComment);
                locators.forEach(l -> out.add("    - " + scalar(l)));
            }
            return out;
        }
        out.add("  " + scalar(newName) + ":" + keyComment);
        for (int i = start + 1; i < end; i++) {
            if (i == locatorsLine) {
                if (locators.size() == 1) {
                    out.add("    locators: " + scalar(locators.get(0)));
                } else {
                    out.add("    locators:");
                    locators.forEach(l -> out.add("      - " + scalar(l)));
                }
                while (i + 1 < end && lines.get(i + 1).startsWith("      ")) {
                    i++;   // the old locators' list lines
                }
            } else {
                out.add(lines.get(i));
            }
        }
        return out;
    }

    /** The line "  Name:" of an element, written plain or quoted. */
    static int keyLine(List<String> lines, String name) {
        String plain = "  " + name + ":";
        String quoted = "  " + scalar(name) + ":";
        String single = "  '" + name.replace("'", "''") + "':";
        String dq = "  \"" + name.replace("\\", "\\\\").replace("\"", "\\\"") + "\":";
        for (int i = 0; i < lines.size(); i++) {
            String l = lines.get(i);
            if (l.startsWith("   ")) {
                continue;
            }
            if (l.startsWith(plain) || l.startsWith(quoted) || l.startsWith(single) || l.startsWith(dq)) {
                return i;
            }
        }
        return -1;
    }

    /** Quotes a YAML scalar only when needed, to keep the file readable. */
    static String scalar(String s) {
        boolean plain = !s.isEmpty()
                && s.equals(s.strip())
                && "-?:,[]{}#&*!|>'\"%@`".indexOf(s.charAt(0)) < 0
                && !s.contains(": ") && !s.contains(" #") && !s.endsWith(":")
                && !s.matches("(?i)true|false|yes|no|on|off|null|~|[-+]?[0-9.]+");
        if (plain) {
            return s;
        }
        return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }

    private static String now() {
        return LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"));
    }
}
