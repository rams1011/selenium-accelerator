package com.accelerator.discovery.pagefile;

import com.accelerator.discovery.options.Options;
import com.accelerator.discovery.scan.ScanRequest;
import com.accelerator.discovery.scan.ScannedElement;
import com.accelerator.discovery.scan.Scanner;
import com.accelerator.discovery.support.JavaNames;
import com.accelerator.discovery.support.Urls;
import com.accelerator.element.Waits;
import com.accelerator.model.PageFileReader;
import com.accelerator.model.PageModel;
import com.accelerator.model.UrlPattern;
import com.accelerator.repository.ObjectRepository;
import com.accelerator.support.Text;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.WebDriverException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * {@code --tidy-rows <file|dir>}: opens each page and replaces the entries its file has once per row ("Button 2",
 * "Checkbox 3" ...) with one element per control of a row ("Edit row button" for ${name}). An entry that a test uses
 * (its name in a feature or a test, or its page object method) is listed and kept. {@code --dry-run} only says what
 * would change.
 */
public final class TidyRows {

    private static final Pattern SIGN_IN = Pattern.compile("(?i)log-?in|sign-?in|/auth\\b|/sso\\b|/account/");
    private static final Pattern QUOTED = Pattern.compile("\"([^\"\\n]{1,80})\"");

    private TidyRows() {
    }

    public static int run(WebDriver driver, Options o) throws IOException {
        List<Path> files = new ArrayList<>();
        if (Files.isDirectory(o.tidyRows)) {
            try (Stream<Path> s = Files.list(o.tidyRows)) {
                s.filter(p -> p.toString().endsWith(".yaml")).sorted().forEach(files::add);
            }
        } else {
            files.add(o.tidyRows);
        }
        Map<Path, String> sources = sources(Path.of("src", "test"));
        int replaced = 0;
        int failed = 0;
        for (Path file : files) {
            try {
                replaced += tidy(driver, o, file, files.size() == 1, sources);
            } catch (WebDriverException | IllegalArgumentException e) {
                failed++;
                System.out.println(file.getFileName() + ": failed: " + Text.brief(e));
            }
        }
        System.out.printf("%n%d entr%s %s%s%n", replaced, replaced == 1 ? "y" : "ies",
                o.dryRun ? "would be replaced (--dry-run: nothing written)" : "replaced",
                failed > 0 ? ", " + failed + " file(s) failed" : "");
        if (replaced > 0 && !o.dryRun) {
            System.out.println("If you use page objects, run codegen again for these files.");
        }
        return failed > 0 ? 1 : 0;
    }

    /** Tidies one file; returns how many entries were (or, with --dry-run, would be) replaced. */
    private static int tidy(WebDriver driver, Options o, Path file, boolean single, Map<Path, String> sources) throws IOException {
        String text = Files.readString(file, StandardCharsets.UTF_8);
        PageModel page = PageFileReader.read("page", text, file.toString());
        String label = file.getFileName().toString();
        String why = open(driver, page.url(), single ? o.url : null);
        if (why != null) {
            System.out.println(label + ": skipped, " + why);
            return 0;
        }
        Map<String, ScannedElement> entries = RowEntries.find(driver, page, ScanRequest.of(o));
        if (entries.isEmpty()) {
            System.out.println(label + ": nothing to tidy");
            return 0;
        }
        String stem = label.replaceAll("\\.ya?ml$", "");
        Map<String, List<String>> replacedBy = new LinkedHashMap<>();
        Map<String, ScannedElement> slots = new LinkedHashMap<>();
        List<String> kept = new ArrayList<>();
        Set<String> removed = new HashSet<>();
        String out = text;
        for (Map.Entry<String, ScannedElement> e : entries.entrySet()) {
            ScannedElement slot = slots.computeIfAbsent(e.getValue().locators.get(0), k -> e.getValue());
            String user = usedIn(e.getKey(), stem, sources);
            if (user != null) {
                kept.add("'" + e.getKey() + "', used in " + user + ": use '" + slot.name + "' there, with "
                        + String.join(" and ", slot.params.keySet().stream().map(p -> "${" + p + "}").toList()) + " for the row");
                continue;
            }
            out = PageFiles.removeElement(out, e.getKey());
            removed.add(e.getKey());
            replacedBy.computeIfAbsent(slot.name, k -> new ArrayList<>()).add(e.getKey());
        }
        Set<String> names = new HashSet<>();
        Set<String> locators = new HashSet<>();
        page.elements().values().stream().filter(e -> !removed.contains(e.name())).forEach(e -> {
            names.add(e.name().toLowerCase(Locale.ROOT));
            e.locators().forEach(l -> locators.add(l.trim()));
        });
        List<ScannedElement> add = new ArrayList<>();
        for (ScannedElement s : slots.values()) {
            if (!PageFiles.known(s, locators, names)) {
                s.name = Scanner.uniqueName(s.name, names);
                add.add(s);
            }
        }
        System.out.println(label + ":");
        Map<String, String> reviews = new LinkedHashMap<>();
        slots.values().forEach(s -> reviews.put(s.name, s.review));
        replacedBy.forEach((slot, old) -> System.out.println("  '" + slot + "' replaces '" + String.join("', '", old) + "'"
                + (reviews.get(slot) == null ? "" : "   # REVIEW: " + reviews.get(slot))));
        kept.forEach(k -> System.out.println("  kept " + k));
        if (!o.dryRun) {
            PageFiles.write(file, add.isEmpty() ? out : PageFiles.append(out, "One element per control of a row (tidy-rows)", add));
        }
        return removed.size();
    }

    /**
     * Opens the page of a page file, unless it is open already; returns why it can't be tidied, or null. Never goes on
     * with another page: positions such as main > button would find other elements there.
     *
     * @param given --url with a single file: its page when the file has no url; null otherwise
     */
    private static String open(WebDriver driver, String pageUrl, String given) {
        String open = driver.getCurrentUrl();
        if (pageUrl == null) {
            return given != null && same(open, Urls.absolute(given)) ? null : "it has no url: tidy it on its own with --url <its page>";
        }
        if (UrlPattern.isPattern(pageUrl) ? UrlPattern.matches(pageUrl, open) && depth(open) == depth(Urls.absolute(pageUrl)) : same(open, Urls.absolute(pageUrl))) {
            return null;
        }
        if (UrlPattern.isPattern(pageUrl)) {
            return "its url " + pageUrl + " needs a record: tidy it on its own with --url <the page of one record>";
        }
        String url = Urls.absolute(pageUrl);
        driver.get(url);
        Waits.pageReady();
        Scanner.waitUntilStable(driver);
        String now = driver.getCurrentUrl();
        if (same(now, url)) {
            return null;
        }
        return pageUrl + " opens " + Urls.relative(now) + " instead" + (SIGN_IN.matcher(now).find()
                ? " (sign in first: --url with --interactive, or --click and --select)" : "");
    }

    /** /orders/{id} is not /orders/17/edit. */
    private static int depth(String url) {
        return Urls.key(Urls.clean(url)).split("/").length;
    }

    private static boolean same(String a, String b) {
        return Urls.key(Urls.clean(a)).equals(Urls.key(Urls.clean(b)));
    }

    /** The test sources that could name an element, without the generated page object bases. */
    static Map<Path, String> sources(Path root) throws IOException {
        Map<Path, String> out = new LinkedHashMap<>();
        if (!Files.isDirectory(root)) {
            return out;
        }
        try (Stream<Path> s = Files.walk(root)) {
            for (Path p : s.filter(x -> x.toString().matches(".*\\.(java|feature)") && !x.toString().endsWith("Base.java")).toList()) {
                out.put(p, Files.readString(p, StandardCharsets.UTF_8));
            }
        }
        return out;
    }

    /**
     * The file that uses the entry {@code name} of the page file {@code stem}.yaml, or null: one about that page (its
     * name in quotes, or its page object) that has the entry's name in quotes or calls its method.
     */
    /** A page object call of the entry {@code name}: clickPimLink(, pimLink(, setRememberMe( ... */
    static Pattern callOf(String name) {
        String base = JavaNames.identifier(JavaNames.kind(name)[0], true);
        return Pattern.compile("\\b(?:(?:click|set|is|fill|enter|select)" + base + "|"
                + base.substring(0, 1).toLowerCase(Locale.ROOT) + base.substring(1) + ")(?:Text|Button|Link|Checkbox)?\\s*\\(");
    }

    public static String usedIn(String name, String stem, Map<Path, String> sources) {
        String page = JavaNames.identifier(stem, true);
        Pattern call = callOf(name);
        for (Map.Entry<Path, String> s : sources.entrySet()) {
            String text = s.getValue();
            boolean about = text.contains(page);
            Matcher m = QUOTED.matcher(text);
            while (!about && m.find()) {
                about = ObjectRepository.fileName(m.group(1).split(" > ")[0]).equals(stem);
            }
            if (about && (text.contains("\"" + name + "\"") || text.contains("> " + name + "\"") || call.matcher(text).find())) {
                return s.getKey().getFileName().toString();
            }
        }
        return null;
    }
}
