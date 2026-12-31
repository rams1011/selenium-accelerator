package com.accelerator.discovery.pagefile;

import com.accelerator.config.ConfigManager;
import com.accelerator.discovery.options.ConsoleInput;
import com.accelerator.discovery.scan.ScannedElement;
import com.accelerator.discovery.support.JavaNames;
import com.accelerator.healing.Fingerprints;
import com.accelerator.locator.LocatorParser;
import com.accelerator.model.ElementModel;
import com.accelerator.model.PageFileReader;
import com.accelerator.model.PageModel;
import com.accelerator.repository.ObjectRepository;
import com.accelerator.support.Text;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.WebDriverException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * {@code generate-page common [dir]}: moves the elements most page files share (the menu, the header, the footer)
 * into {@code common.yaml} and removes them from the pages. Reads the files and their fingerprints only: no browser.
 * An element moves when its first locator is the same on enough files and, where fingerprints exist, it has the same
 * tag, text and link at the same place on each page; a position-based one only when fingerprints confirm it on every
 * page. Also: what scans leave out because {@code common.yaml} has it, and the hint a crawl prints.
 */
public final class CommonElements {

    public static final String FILE = "common.yaml";
    private static final double DEFAULT_SHARE = 0.8;
    private static final int AT_LEAST = 3;
    private static final double NEAR = 8;
    private static final Pattern QUOTED_OTHER_PAGE = Pattern.compile("\"([^\"\\n]{1,80}) > ([^\"\\n]{1,80})\"");

    private CommonElements() {
    }

    /** One page file's copy of an element. */
    record Copy(String stem, String name, ElementModel element, String block, Map<String, Object> fingerprint,
                boolean positional) {
    }

    /** An element for common.yaml: its name there, the copies removed, and whether common.yaml has it already. */
    record Move(String name, String locator, String block, Map<String, Object> fingerprint, List<Copy> removed,
                int files, boolean positional, boolean known, int elsewhere) {
    }

    /** Looks shared (on enough files) but stays in the pages, and why. */
    record Left(String name, String locator, int files, String why) {
    }

    /** A copy with another name that stays in its page: the same element as {@code as} in common.yaml. */
    record Kept(String stem, String name, String as) {
    }

    record Plan(int files, int min, List<Move> moves, List<Left> left, List<Kept> kept, List<String> problems) {
    }

    // ---------------------------------------------------------------- the command

    public static int run(String[] args) throws IOException {
        Path dir = Path.of("src", "test", "resources", "pages");
        boolean dry = false;
        String min = null;
        for (int i = 0; i < args.length; i++) {
            String a = args[i];
            if ((a.equals("--common") || a.equals("--out")) && i + 1 < args.length && !args[i + 1].startsWith("-")) {
                dir = Path.of(args[++i]);
            } else if (a.equals("--dry-run")) {
                dry = true;
            } else if (a.equals("--min") && i + 1 < args.length) {
                min = args[++i];
            } else if (a.startsWith("-D") && a.contains("=")) {
                System.setProperty(a.substring(2, a.indexOf('=')), a.substring(a.indexOf('=') + 1));
            } else if (!a.equals("--common")) {
                System.out.println("--common takes [dir], --dry-run and --min <n|n%>, not " + a);
                return 2;
            }
        }
        if (!Files.isDirectory(dir)) {
            System.out.println("--common: no folder " + dir.toAbsolutePath());
            return 1;
        }
        Plan plan;
        try {
            plan = find(dir, min);
        } catch (IllegalArgumentException e) {
            System.out.println("--common: " + e.getMessage());
            return 2;
        }
        plan.problems().forEach(p -> System.out.println("  skipped " + p));
        if (plan.files() < AT_LEAST) {
            System.out.printf("Nothing to compare: %d page file(s) in %s, at least %d are needed%n", plan.files(), dir, AT_LEAST);
            return 0;
        }
        reportMoves(plan);
        reportLeft(plan);
        int removed = plan.moves().stream().mapToInt(m -> m.removed().size()).sum();
        int added = (int) plan.moves().stream().filter(m -> !m.known()).count();
        if (removed == 0) {
            System.out.printf("%nNothing to move to %s (shared means on %d of %d page files)%n", FILE, plan.min(), plan.files());
            return 0;
        }
        callers(plan, TidyRows.sources(Path.of("src", "test"))).forEach(c -> System.out.println("  " + c));
        if (!dry) {
            write(dir, plan);
        }
        Set<String> touched = touched(plan);
        System.out.printf("%n%d entr%s %s from %d page file(s), %d added to %s%s%n", removed, removed == 1 ? "y" : "ies",
                dry ? "would be removed" : "removed", touched.size(), added, FILE, dry ? " (--dry-run: nothing written)" : "");
        if (!dry) {
            System.out.println(CODEGEN);
        }
        return 0;
    }

    private static final String CODEGEN =
            "If you use page objects, run codegen again: the pages lose these methods and CommonPage gets them.";

    private static Set<String> touched(Plan plan) {
        return plan.moves().stream().flatMap(m -> m.removed().stream()).map(Copy::stem)
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    /**
     * At the end of --watch and pick: when page files written since {@code since} (milliseconds) leave the folder with
     * elements most pages share, shows them and moves them if the person says yes. Returns true when they were moved.
     */
    public static boolean offer(Path dir, long since, ConsoleInput console) {
        try {
            if (!writtenSince(dir, since)) {
                return false;   // nothing new: the same question as last time
            }
            Plan plan = find(dir, null);
            int removed = plan.moves().stream().mapToInt(m -> m.removed().size()).sum();
            if (plan.files() < AT_LEAST || removed == 0) {
                return false;
            }
            System.out.println();
            if (!console.interactive()) {
                System.out.printf("%d element(s) are shared by most of the %d page files: run generate-page common --dry-run"
                        + " to see them, and without --dry-run to move them to %s%n", plan.moves().size(), plan.files(), FILE);
                return false;
            }
            reportMoves(plan);
            callers(plan, TidyRows.sources(Path.of("src", "test"))).forEach(c -> System.out.println("  " + c));
            if (!console.yes(String.format("Move %s to %s and remove %s from %d page file(s)?",
                    plan.moves().size() == 1 ? "it" : "these " + plan.moves().size(), FILE,
                    plan.moves().size() == 1 ? "it" : "them", touched(plan).size()))) {
                System.out.println("Nothing moved. Later: generate-page common");
                return false;
            }
            write(dir, plan);
            System.out.println("Moved. " + CODEGEN);
            return true;
        } catch (IOException | RuntimeException e) {
            System.out.println("Shared elements not moved: " + e.getMessage());
            return false;
        }
    }

    private static boolean writtenSince(Path dir, long since) throws IOException {
        if (!Files.isDirectory(dir)) {
            return false;
        }
        try (Stream<Path> files = Files.list(dir)) {
            for (Path f : files.filter(x -> x.toString().endsWith(".yaml")).toList()) {
                if (Files.getLastModifiedTime(f).toMillis() >= since) {
                    return true;
                }
            }
        }
        return false;
    }

    private static void reportMoves(Plan plan) {
        List<Move> fresh = plan.moves().stream().filter(m -> !m.known()).toList();
        List<Move> known = plan.moves().stream().filter(Move::known).toList();
        int width = plan.moves().stream().mapToInt(m -> m.name().length()).max().orElse(10) + 3;
        if (!fresh.isEmpty()) {
            System.out.printf("%s: %d element(s) shared by the %d page files%n", FILE, fresh.size(), plan.files());
            fresh.forEach(m -> System.out.println(line(m, width)));
        }
        if (!known.isEmpty()) {
            System.out.printf("already in %s, removed from the pages:%n", FILE);
            known.forEach(m -> System.out.println(line(m, width)));
        }
    }

    private static void reportLeft(Plan plan) {
        int width = plan.moves().stream().mapToInt(m -> m.name().length()).max().orElse(10) + 3;
        if (!plan.left().isEmpty()) {
            System.out.println("left in the pages:");
            plan.left().forEach(l -> System.out.printf("  %-" + width + "s %s: on %d of %d files, %s%n",
                    "'" + l.name() + "'", shorten(l.locator()), l.files(), plan.files(), l.why()));
        }
        plan.kept().forEach(k -> System.out.printf("  kept '%s' in %s.yaml: the same element as '%s' in %s; rename it there to drop it%n",
                k.name(), k.stem(), k.as(), FILE));
    }

    private static String line(Move m, int width) {
        return String.format("  %-" + width + "s %s   in %d file(s)%s%s", "'" + m.name() + "'", shorten(m.locator()),
                m.removed().size(), m.positional() ? " (position-based, the same place on every page)" : "",
                m.elsewhere() > 0 ? "; another element on " + m.elsewhere() + " page(s), left there" : "");
    }

    private static String shorten(String locator) {
        return locator.length() <= 60 ? locator : locator.substring(0, 28) + " … " + locator.substring(locator.length() - 28);
    }

    // ---------------------------------------------------------------- finding

    /** What moves, what stays and why. {@code min}: a count ("5"), a share ("70%"), or null for 80%, at least 3. */
    static Plan find(Path dir, String min) throws IOException {
        String signIn = PageModel.fileName(ConfigManager.get("auth.page", "Login")) + ".yaml";
        List<Path> files;
        try (Stream<Path> s = Files.list(dir)) {
            files = s.filter(p -> p.toString().endsWith(".yaml")).filter(p -> !p.getFileName().toString().equals(FILE))
                    .filter(p -> !p.getFileName().toString().equalsIgnoreCase(signIn)).filter(p -> !PageFiles.placeholder(p))
                    .sorted().toList();
        }
        List<String> problems = new ArrayList<>();
        Map<String, List<Copy>> groups = new LinkedHashMap<>();
        int read = 0;
        for (Path f : files) {
            String stem = f.getFileName().toString().replaceAll("\\.ya?ml$", "");
            String text = Files.readString(f, StandardCharsets.UTF_8);
            PageModel page;
            try {
                page = PageFileReader.read(stem, text, f.toString());
            } catch (RuntimeException e) {
                problems.add(f.getFileName() + ": " + Text.brief(e));
                continue;
            }
            read++;
            Set<String> seen = new java.util.HashSet<>();
            for (ElementModel e : page.elements().values()) {
                if (e.frame() != null || e.locators().isEmpty() || e.locators().stream().anyMatch(l -> l.contains("${"))) {
                    continue;
                }
                String key = norm(e.locators().get(0));
                if (!seen.add(key)) {
                    continue;   // one copy per page
                }
                String block = PageFiles.block(text, e.name());
                boolean positional = block != null && block.lines().findFirst().orElse("").contains("position-based");
                groups.computeIfAbsent(key, k -> new ArrayList<>())
                        .add(new Copy(stem, e.name(), e, block, Fingerprints.get(stem, e.name()), positional));
            }
        }
        int need = threshold(min, read);
        Path commonFile = dir.resolve(FILE);
        Map<String, String> commonByLocator = new HashMap<>();
        Map<String, ElementModel> commonByName = new HashMap<>();
        if (Files.isRegularFile(commonFile)) {
            PageModel common = PageFileReader.read("common", Files.readString(commonFile, StandardCharsets.UTF_8), commonFile.toString());
            common.elements().values().forEach(e -> {
                commonByName.put(e.name().toLowerCase(Locale.ROOT), e);
                if (!e.locators().isEmpty()) {
                    commonByLocator.putIfAbsent(norm(e.locators().get(0)), e.name());
                }
            });
        }
        List<Move> moves = new ArrayList<>();
        List<Left> left = new ArrayList<>();
        List<Kept> kept = new ArrayList<>();
        Set<String> decided = new java.util.HashSet<>();
        for (List<Copy> copies : alike(groups.values())) {
            if (copies.size() < need) {
                continue;
            }
            String mainLocator = mostCommon(copies, c -> norm(c.element().locators().get(0)));
            String commonName = mostCommon(copies, Copy::name);
            String sig = mostCommon(copies.stream().filter(c -> c.fingerprint() != null).toList(), c -> signature(c.fingerprint()));
            Map<String, Object> ref = copies.stream().filter(c -> c.fingerprint() != null && signature(c.fingerprint()).equals(sig))
                    .map(Copy::fingerprint).findFirst().orElse(null);
            List<Copy> agree = copies.stream().filter(c -> c.fingerprint() == null || ref != null && same(c.fingerprint(), ref)).toList();
            long otherText = copies.stream().filter(c -> c.fingerprint() != null && ref != null
                    && !text(c.fingerprint()).equals(text(ref))).count();
            long otherPlace = copies.size() - agree.size() - otherText;
            boolean positional = copies.stream().anyMatch(Copy::positional);
            if (positional) {
                long unconfirmed = copies.stream().filter(c -> c.fingerprint() == null).count();
                if (unconfirmed > 0 || agree.size() < copies.size()) {
                    decided.add(commonName);
                    left.add(new Left(commonName, mainLocator, copies.size(), "position-based, and "
                            + (unconfirmed > 0 ? "no fingerprint to confirm it on " + unconfirmed + " page(s)" : differs(otherText, otherPlace))));
                    continue;
                }
            }
            if (agree.size() < need) {
                decided.add(commonName);
                left.add(new Left(commonName, mainLocator, copies.size(), differs(otherText, otherPlace)));
                continue;
            }
            commonName = mostCommon(agree, Copy::name);
            decided.add(commonName);
            boolean known = false;
            String inCommon = copies.stream().map(c -> commonByLocator.get(norm(c.element().locators().get(0))))
                    .filter(Objects::nonNull).findFirst().orElse(null);
            if (inCommon != null) {
                commonName = inCommon;
                known = true;
            } else if (commonByName.containsKey(commonName.toLowerCase(Locale.ROOT))) {
                left.add(new Left(commonName, mainLocator, copies.size(), FILE + " has '" + commonName + "' with another locator"));
                continue;
            }
            String name = commonName;
            List<Copy> removed = agree.stream().filter(c -> c.name().equals(name)).toList();
            agree.stream().filter(c -> !c.name().equals(name)).forEach(c -> kept.add(new Kept(c.stem(), c.name(), name)));
            if (removed.isEmpty()) {
                continue;
            }
            // pages that wrote it differently: the stricter locator (//a[normalize-space()='Admin'] where a heading
            // also says Admin) finds it on every page, text=Admin only where nothing else says it
            String first = strictest(removed);
            List<Copy> variant = removed.stream().filter(c -> norm(c.element().locators().get(0)).equals(first)).toList();
            String locators = mostCommon(variant, c -> String.join("\n", c.element().locators()));
            Copy source = variant.stream().filter(c -> String.join("\n", c.element().locators()).equals(locators)).findFirst()
                    .orElse(variant.get(0));
            Map<String, Object> fp = removed.stream().map(Copy::fingerprint).filter(Objects::nonNull).findFirst().orElse(null);
            moves.add(new Move(name, first, source.block(), fp, removed, copies.size(), positional, known,
                    copies.size() - agree.size()));
        }
        // a name on enough pages, split over a few locators that aren't known to be one element: say so
        Map<String, List<Copy>> byName = new LinkedHashMap<>();
        groups.values().forEach(list -> list.forEach(c -> byName.computeIfAbsent(c.name(), k -> new ArrayList<>()).add(c)));
        byName.forEach((name, list) -> {
            Set<String> pages = list.stream().map(Copy::stem).collect(Collectors.toSet());
            Set<String> firsts = list.stream().map(c -> norm(c.element().locators().get(0))).collect(Collectors.toSet());
            if (pages.size() >= need && !decided.contains(name) && firsts.size() > 1 && firsts.size() <= 3) {
                left.add(new Left(name, mostCommon(list, c -> norm(c.element().locators().get(0))), pages.size(),
                        "written with " + firsts.size() + " different locators, and no fingerprints say they are the same element"));
            }
        });
        moves.sort(Comparator.comparingInt((Move m) -> -m.removed().size()));
        return new Plan(read, need, moves, left, kept, problems);
    }

    /**
     * The groups of copies (by first locator) joined when they are one element written differently on some pages:
     * the same name, and the same tag, text and link in their fingerprints or the same text in their locators
     * (text=Admin and //a[normalize-space()='Admin']). One copy per page.
     */
    private static List<List<Copy>> alike(java.util.Collection<List<Copy>> groups) {
        List<List<Copy>> out = new ArrayList<>();
        List<String[]> keys = new ArrayList<>();   // name, signature, text
        for (List<Copy> g : groups) {
            List<Copy> withPrint = g.stream().filter(c -> c.fingerprint() != null).toList();
            String[] key = {mostCommon(g, Copy::name), withPrint.isEmpty() ? null : mostCommon(withPrint, c -> signature(c.fingerprint())),
                    textOf(g.get(0).element().locators().get(0))};
            int into = -1;
            for (int i = 0; i < out.size() && into < 0; i++) {
                String[] k = keys.get(i);
                if (k[0].equals(key[0]) && (k[1] != null && k[1].equals(key[1]) || k[2] != null && k[2].equals(key[2]))) {
                    into = i;
                }
            }
            if (into < 0) {
                out.add(new ArrayList<>(g));
                keys.add(key);
            } else {
                Set<String> have = out.get(into).stream().map(Copy::stem).collect(Collectors.toSet());
                g.stream().filter(c -> !have.contains(c.stem())).forEach(out.get(into)::add);
            }
        }
        return out;
    }

    private static final Pattern TEXT_XPATH = Pattern.compile("^xpath=//[\\w*-]+\\[normalize-space\\(\\)='([^']*)'\\]$");

    /** The text a locator finds by: text=Admin, link=Admin, //a[normalize-space()='Admin']; else null. */
    static String textOf(String locator) {
        String l = norm(locator);
        if (l.startsWith("text=") || l.startsWith("link=")) {
            return l.substring(5);
        }
        Matcher m = TEXT_XPATH.matcher(l);
        return m.matches() ? m.group(1) : null;
    }

    /** The first locator for common.yaml: a stricter one some pages needed over text= and link=, else the most used. */
    private static String strictest(List<Copy> copies) {
        List<Copy> strict = copies.stream().filter(c -> !norm(c.element().locators().get(0)).matches("^(text|link)=.*")).toList();
        return mostCommon(strict.isEmpty() || strict.size() == copies.size() ? copies : strict,
                c -> norm(c.element().locators().get(0)));
    }

    /** How many page files an element must be on. */
    static int threshold(String min, int files) {
        if (min == null) {
            return Math.max(AT_LEAST, (int) Math.ceil(DEFAULT_SHARE * files));
        }
        try {
            if (min.endsWith("%")) {
                double share = Double.parseDouble(min.substring(0, min.length() - 1)) / 100;
                return Math.max(2, (int) Math.ceil(share * files));
            }
            return Math.max(2, Integer.parseInt(min));
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("--min takes a number of files (5) or a share of them (70%), not " + min);
        }
    }

    private static String differs(long otherText, long otherPlace) {
        List<String> parts = new ArrayList<>();
        if (otherText > 0) {
            parts.add("different text or link on " + otherText + " page(s)");
        }
        if (otherPlace > 0) {
            parts.add("at a different place on " + otherPlace + " page(s)");
        }
        return parts.isEmpty() ? "not the same element on enough pages" : String.join(", ", parts);
    }

    private static <T> String mostCommon(List<T> items, Function<T, String> by) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        items.forEach(i -> counts.merge(by.apply(i), 1, Integer::sum));
        return counts.entrySet().stream().max(Comparator.comparingInt(Map.Entry::getValue)).map(Map.Entry::getKey).orElse("");
    }

    private static String signature(Map<String, Object> fp) {
        Object attrs = fp.get("attrs");
        Object href = attrs instanceof Map<?, ?> m ? m.get("href") : null;
        return fp.get("tag") + "|" + norm(String.valueOf(fp.getOrDefault("text", ""))) + "|" + (href == null ? "" : href);
    }

    /**
     * The same element: the same text, and the same tag and link at the same place, or one is the element the other
     * sits in (text=Admin finds the span in the link, //a[normalize-space()='Admin'] the link) and holds it.
     */
    private static boolean same(Map<String, Object> a, Map<String, Object> b) {
        if (!text(a).equals(text(b))) {
            return false;
        }
        if (Objects.equals(a.get("tag"), b.get("tag"))) {
            String ha = href(a);
            String hb = href(b);
            return (ha.isEmpty() || hb.isEmpty() || ha.equals(hb)) && near(a, b);
        }
        if (Objects.equals(a.get("parent"), b.get("tag"))) {
            return holds(b, a);
        }
        return Objects.equals(b.get("parent"), a.get("tag")) && holds(a, b);
    }

    private static String text(Map<String, Object> fp) {
        return norm(String.valueOf(fp.getOrDefault("text", "")));
    }

    private static String href(Map<String, Object> fp) {
        Object attrs = fp.get("attrs");
        Object h = attrs instanceof Map<?, ?> m ? m.get("href") : null;
        return h == null ? "" : String.valueOf(h);
    }

    /** {@code inner}'s box is inside {@code outer}'s (within a few pixels); true when a box wasn't recorded. */
    private static boolean holds(Map<String, Object> outer, Map<String, Object> inner) {
        double[] o = box(outer);
        double[] i = box(inner);
        if (o == null || i == null) {
            return true;
        }
        return i[0] >= o[0] - NEAR && i[1] >= o[1] - NEAR && i[0] + i[2] <= o[0] + o[2] + NEAR && i[1] + i[3] <= o[1] + o[3] + NEAR;
    }

    private static double[] box(Map<String, Object> fp) {
        double[] out = new double[4];
        String[] keys = {"x", "y", "w", "h"};
        for (int k = 0; k < 4; k++) {
            if (!(fp.get(keys[k]) instanceof Number n)) {
                return null;
            }
            out[k] = n.doubleValue();
        }
        return out;
    }

    /** At the same place; a link to the same page only across: a footer sits lower on a longer page. */
    private static boolean near(Map<String, Object> a, Map<String, Object> b) {
        Object attrs = a.get("attrs");
        boolean link = attrs instanceof Map<?, ?> m && m.get("href") != null && !String.valueOf(m.get("href")).isEmpty();
        return close(a.get("x"), b.get("x")) && (link || close(a.get("y"), b.get("y")));
    }

    private static boolean close(Object a, Object b) {
        if (!(a instanceof Number x) || !(b instanceof Number y)) {
            return true;   // no position recorded: the rest decides
        }
        return Math.abs(x.doubleValue() - y.doubleValue()) <= NEAR;
    }

    static String norm(String s) {
        return s == null ? "" : s.trim().replaceAll("\\s+", " ");
    }

    // ---------------------------------------------------------------- Java code that calls a moved element

    /** Test code that stops compiling or finding once the entries are gone from the pages, with what to write. */
    static List<String> callers(Plan plan, Map<Path, String> sources) {
        Set<String> out = new LinkedHashSet<>();
        for (Move m : plan.moves()) {
            Pattern call = TidyRows.callOf(m.name());
            for (Copy c : m.removed()) {
                String page = JavaNames.identifier(c.stem(), true);
                for (Map.Entry<Path, String> s : sources.entrySet()) {
                    String text = s.getValue();
                    String file = s.getKey().getFileName().toString();
                    if (text.contains(page)) {
                        Matcher x = call.matcher(text);
                        while (x.find()) {
                            String before = text.substring(Math.max(0, x.start() - 9), x.start());
                            if (!before.endsWith("common().")) {
                                String method = x.group().replaceAll("\\s*\\($", "");
                                out.add(file + " calls " + method + "() on the page: use common()." + method + "() there");
                                break;
                            }
                        }
                    }
                    Matcher q = QUOTED_OTHER_PAGE.matcher(text);
                    while (q.find()) {
                        if (q.group(2).equals(m.name()) && PageModel.fileName(q.group(1)).equals(c.stem())) {
                            out.add(file + " names \"" + q.group().replace("\"", "") + "\": write \"" + m.name() + "\" there");
                        }
                    }
                }
            }
        }
        return new ArrayList<>(out);
    }

    // ---------------------------------------------------------------- writing

    private static void write(Path dir, Plan plan) throws IOException {
        Path commonFile = dir.resolve(FILE);
        List<Move> fresh = plan.moves().stream().filter(m -> !m.known()).toList();
        if (!fresh.isEmpty()) {
            String text = Files.isRegularFile(commonFile) ? Files.readString(commonFile, StandardCharsets.UTF_8) : header(dir);
            StringBuilder sb = new StringBuilder(text);
            if (!text.endsWith("\n")) {
                sb.append('\n');
            }
            sb.append("  # Shared by the page files (generate-page common, ").append(LocalDate.now()).append(")\n");
            fresh.forEach(m -> sb.append(m.block()).append('\n'));
            PageFiles.write(commonFile, sb.toString());
        }
        Map<String, List<String>> byPage = new LinkedHashMap<>();
        plan.moves().forEach(m -> m.removed().forEach(c -> byPage.computeIfAbsent(c.stem(), k -> new ArrayList<>()).add(c.name())));
        for (Map.Entry<String, List<String>> p : byPage.entrySet()) {
            Path f = dir.resolve(p.getKey() + ".yaml");
            String text = Files.readString(f, StandardCharsets.UTF_8);
            for (String name : p.getValue()) {
                text = PageFiles.removeElement(text, name);
            }
            PageFiles.write(f, text);
        }
        fresh.stream().filter(m -> m.fingerprint() != null).forEach(m -> {
            Map<String, Object> fp = new LinkedHashMap<>(m.fingerprint());
            fp.remove("captured");
            Fingerprints.put(ObjectRepository.COMMON, m.name(), fp);
        });
        Fingerprints.save();
    }

    private static String header(Path dir) {
        String schema = PageFiles.schemaReference(dir);
        return (schema == null ? "" : "# yaml-language-server: $schema=" + schema + "\n")
                + "# The header, menu and footer every page has. Steps and page objects look here after the page's own\n"
                + "# elements, so a step on any page can use these names. Rename freely.\n"
                + "schemaVersion: " + PageModel.CURRENT_VERSION + "\n"
                + "elements:\n";
    }

    // ---------------------------------------------------------------- scans and crawls

    /**
     * The scanned elements without those {@code common.yaml} beside {@code file} has (same first locator; a
     * position-based one also with the text its fingerprint there has). Unchanged for common.yaml itself, picks,
     * rows and frames, or with {@code generator.common.skip=false}. Prints how many were left out.
     */
    static List<ScannedElement> leaveOut(WebDriver driver, Path file, List<ScannedElement> elements) {
        if (file == null || file.getFileName().toString().equals(FILE) || !ConfigManager.getBoolean("generator.common.skip", true)) {
            return elements;
        }
        Path commonFile = file.resolveSibling(FILE);
        Map<String, String> byLocator = new HashMap<>();
        try {
            if (!Files.isRegularFile(commonFile)) {
                return elements;
            }
            PageModel common = PageFileReader.read("common", Files.readString(commonFile, StandardCharsets.UTF_8), commonFile.toString());
            common.elements().values().forEach(e -> e.locators().forEach(l -> byLocator.putIfAbsent(norm(l), e.name())));
        } catch (IOException | RuntimeException e) {
            return elements;   // an unreadable common.yaml: validate says why
        }
        List<ScannedElement> out = new ArrayList<>();
        int left = 0;
        for (ScannedElement e : elements) {
            String name = e.pick != null || e.slot || e.frame != null || e.locators.isEmpty() ? null : byLocator.get(norm(e.locators.get(0)));
            if (name != null && "weak".equals(e.quality) && !sameText(driver, e.locators.get(0), Fingerprints.get(ObjectRepository.COMMON, name))) {
                name = null;
            }
            if (name == null) {
                out.add(e);
            } else {
                left++;
            }
        }
        if (left > 0) {
            System.out.printf("  %d element(s) are in %s: left out%n", left, FILE);
        }
        return out;
    }

    private static boolean sameText(WebDriver driver, String locator, Map<String, Object> fp) {
        if (driver == null || fp == null) {
            return false;
        }
        try {
            String text = driver.findElement(LocatorParser.parse(locator)).getText();
            return norm(text).equals(norm(String.valueOf(fp.getOrDefault("text", ""))));
        } catch (WebDriverException | IllegalArgumentException e) {
            return false;
        }
    }

    /** What a crawl says when its page files share elements, or null. */
    public static String hint(Path dir) {
        try {
            if (!Files.isDirectory(dir)) {
                return null;
            }
            Plan plan = find(dir, null);
            long fresh = plan.moves().stream().filter(m -> !m.known()).count();
            return plan.files() < AT_LEAST || fresh == 0 ? null : fresh + " element(s) are on most of the " + plan.files()
                    + " page files: run generate-page common --dry-run to see them, and without --dry-run to move them to " + FILE;
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }
}
