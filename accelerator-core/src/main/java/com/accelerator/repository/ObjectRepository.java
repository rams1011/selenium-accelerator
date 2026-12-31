package com.accelerator.repository;

import com.accelerator.config.Resources;
import com.accelerator.data.ValueResolver;
import com.accelerator.element.ActionWait;
import com.accelerator.element.ElementEngine;
import com.accelerator.element.PageElement;
import com.accelerator.locator.LocatorParser;
import com.accelerator.model.ElementModel;
import com.accelerator.model.PageFileReader;
import com.accelerator.model.PageModel;
import com.accelerator.model.WaitFor;
import org.openqa.selenium.By;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Loads page files from the classpath: {@code pages/<page-name>.yaml} (format: {@link PageModel}). The page name
 * used in steps becomes the file name by lower-casing and replacing spaces with dashes:
 * "Secure Area" -> pages/secure-area.yaml.
 *
 * <p>An element is looked up on the page, then on the pages it {@code extends} (in order, and theirs in turn), then in
 * the optional {@code pages/common.yaml} (header, menu, footer shared by every page). {@code "Other Page > Element"}
 * looks on another page.
 *
 * <p>Used by the Cucumber steps and by page objects ({@code BasePage.element("Login button")}), so both read the same
 * locators.
 */
public final class ObjectRepository {

    public static final String COMMON = "common";
    private static final Map<String, PageModel> CACHE = new ConcurrentHashMap<>();
    private static final Pattern PLACEHOLDER = Pattern.compile("\\$\\{([^}]+)}");

    private ObjectRepository() {
    }

    /**
     * An element found in the repository: the name used in reports, its locators (primary first), the page file it
     * comes from ("login", "common"), for self-healing and the healing report, and everything else the file says
     * about it.
     */
    public record Entry(String name, List<String> locators, String file, ElementModel element) {
        public Entry(String name, List<String> locators) {
            this(name, locators, null, null);
        }

        public Entry(String name, List<String> locators, String file) {
            this(name, locators, file, null);
        }
    }

    /**
     * Looks the element up on the page, the pages it extends, then common.yaml. "Other Page > Element" looks on
     * another page (and what that page extends), then in common.yaml, where a shared element may have moved.
     * Empty if it isn't defined.
     */
    public static Optional<Entry> find(PageModel page, String reference) {
        String ref = reference.trim();
        int sep = ref.indexOf(" > ");
        if (sep > 0) {
            PageModel other = page(ref.substring(0, sep));
            String name = ref.substring(sep + 3).trim();
            return findIn(other, name, other.name() + " > ")
                    .or(() -> common().element(name).map(e -> entry(name, e, COMMON)));
        }
        if (page != null) {
            Optional<Entry> found = findIn(page, ref, "");
            if (found.isPresent()) {
                return found;
            }
        }
        PageModel common = common();
        return common.element(ref).map(e -> entry(ref, e, COMMON));
    }

    /** On the page or the pages it extends, depth first, each page once. */
    private static Optional<Entry> findIn(PageModel page, String name, String prefix) {
        for (PageModel p : chain(page)) {
            Optional<ElementModel> e = p.element(name);
            if (e.isPresent()) {
                return Optional.of(entry(prefix + name, e.get(), p.file()));
            }
        }
        return Optional.empty();
    }

    /** The page and every page it extends, in lookup order, without repeats (a cycle is not followed twice). */
    public static List<PageModel> chain(PageModel page) {
        List<PageModel> out = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        collect(page, out, seen);
        return out;
    }

    private static void collect(PageModel page, List<PageModel> out, Set<String> seen) {
        if (!seen.add(page.file())) {
            return;
        }
        out.add(page);
        for (String other : page.extendsPages()) {
            collect(page(other), out, seen);
        }
    }

    private static Entry entry(String name, ElementModel element, String file) {
        return new Entry(name, element.locators(), file, element);
    }

    /** Every element name a step or page object on this page can use: its own, extended pages', common.yaml's. */
    public static Set<String> knownNames(PageModel page) {
        Set<String> names = new LinkedHashSet<>();
        if (page != null) {
            chain(page).forEach(p -> names.addAll(p.elementNames()));
        }
        names.addAll(common().elementNames());
        return names;
    }

    /**
     * Test data columns named by elements' {@code data:} (column -> element name), for the page, the pages it
     * extends and common.yaml; the page's own win.
     */
    public static Map<String, String> dataColumns(PageModel page) {
        Map<String, String> out = new LinkedHashMap<>();
        List<PageModel> pages = new ArrayList<>(page == null ? List.of() : chain(page));
        pages.add(common());
        for (PageModel p : pages) {
            p.elements().forEach((name, e) -> {
                if (e.data() != null) {
                    out.putIfAbsent(e.data(), name);
                }
            });
        }
        return out;
    }

    /**
     * A ready-to-use element from a page file, for page objects:
     * {@code ObjectRepository.element("Approvals", "Request in inbox", Map.of("requestNo", no))}.
     * Placeholders in the locators are filled from {@code values} first, then as in feature files
     * ({@code ${config:...}}, {@code ${env:...}}, {@code ${today}}, ...).
     *
     * @throws IllegalArgumentException if the page or element isn't defined (the message lists the known names)
     */
    public static PageElement element(String pageName, String elementName, Map<String, String> values) {
        PageModel page = page(pageName);
        Entry entry = find(page, elementName).orElseThrow(() -> unknown(elementName, page));
        List<String> resolved = entry.locators().stream()
                .map(locator -> fill(locator, values, entry.name()))
                .toList();
        return pageElement(entry, resolved);
    }

    /**
     * The element for an entry, with {@code resolved} locators (placeholders filled): where it is defined (for
     * healing), its engine (the element's {@code engine:}, else its page file's, else element.engine), its kind, its
     * iframe ({@code frame:} and the page's {@code frames:}) and its {@code waitFor:}.
     */
    public static PageElement pageElement(Entry entry, List<String> resolved) {
        ElementModel model = entry.element();
        PageModel defined = entry.file() == null ? null
                : COMMON.equals(entry.file()) ? common() : page(entry.file());
        String engine = model != null && model.engine() != null ? model.engine()
                : defined != null ? defined.engine() : null;
        PageElement el = toElement(engine, entry.name(), resolved).definedIn(entry.file(), entry.locators());
        if (model == null) {
            return el;
        }
        el = el.kind(model.kind());
        if (model.nth() != null) {
            el = el.nth(model.nth());
        }
        if (model.stable() != null) {
            el = el.stable(model.stable());
        }
        if (model.frame() != null && defined != null) {
            String frameLocator = defined.frames().get(model.frame());
            if (frameLocator == null) {
                throw new IllegalArgumentException("pages/" + entry.file() + ".yaml > " + model.name() + ": frame '"
                        + model.frame() + "' is not in the page's frames: " + defined.frames().keySet());
            }
            el = el.inFrame(model.frame(), LocatorParser.parse(frameLocator));
        }
        if (model.waitFor() != null) {
            WaitFor spec;
            try {
                spec = WaitFor.parse(model.waitFor());
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException("pages/" + entry.file() + ".yaml > " + model.name() + ": " + e.getMessage(), e);
            }
            PageModel where = defined;
            el = el.waitAfter(new ActionWait(spec, () -> target(where, spec.target())));
        }
        return el;
    }

    /** An element of {@code page} (its own, extended or common), or a locator: what ready: and waitFor: name. */
    private static PageElement target(PageModel page, String reference) {
        Optional<Entry> found = find(page, reference);
        if (found.isPresent()) {
            List<String> resolved = found.get().locators().stream().map(ValueResolver::resolve).toList();
            return pageElement(found.get(), resolved);
        }
        if (LocatorParser.isExplicitLocator(reference)) {
            return toElement(page.engine(), reference, List.of(reference));
        }
        throw unknown(reference, page);
    }

    /**
     * Waits until {@code page} is ready as its {@code ready:} says: every {@code visible} entry visible and every
     * {@code gone} entry gone (element names of the page, or locators). Nothing to do if it has no ready:. Called
     * when a page opens ("I am on the ... page", "I should be on the ... page", {@code BasePage.open()}).
     */
    public static void awaitReady(PageModel page) {
        if (page == null || page.ready().isEmpty()) {
            return;
        }
        for (String v : page.ready().visible()) {
            target(page, v).waitUntilVisible();
        }
        for (String g : page.ready().gone()) {
            target(page, g).waitUntilHidden();
        }
    }

    /** Builds an element on element.engine: the first locator is the primary, the rest are fallbacks. */
    public static PageElement toElement(String name, List<String> locators) {
        return toElement(null, name, locators);
    }

    /** Builds an element on {@code engine} ("smart", "standard", or null for element.engine). */
    public static PageElement toElement(String engine, String name, List<String> locators) {
        By primary = LocatorParser.parse(locators.get(0));
        By[] fallbacks = locators.stream().skip(1).map(LocatorParser::parse).toArray(By[]::new);
        return ElementEngine.create(engine, name, primary, fallbacks);
    }

    /** Error for an element that isn't defined, listing what is. */
    public static IllegalArgumentException unknown(String elementName, PageModel page) {
        TreeSet<String> known = new TreeSet<>(knownNames(page));
        List<String> files = new ArrayList<>(chain(page).stream().map(p -> "pages/" + p.file() + ".yaml").toList());
        files.add("pages/common.yaml");
        return new IllegalArgumentException("Element '" + elementName + "' is not defined in " + String.join(", ", files)
                + ". Known elements: " + known);
    }

    private static String fill(String locator, Map<String, String> values, String elementName) {
        if (!locator.contains("${")) {
            return locator;
        }
        Matcher m = PLACEHOLDER.matcher(locator);
        StringBuilder out = new StringBuilder();
        while (m.find()) {
            String key = m.group(1).trim();
            String replacement = values.containsKey(key) ? values.get(key) : m.group();
            m.appendReplacement(out, Matcher.quoteReplacement(replacement));
        }
        m.appendTail(out);
        try {
            return ValueResolver.resolve(out.toString());
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("The locator of '" + elementName + "' needs a value: " + locator
                    + ". Pass it, e.g. element(\"" + elementName + "\", \"requestNo\", value).", e);
        }
    }

    public static PageModel page(String pageName) {
        return CACHE.computeIfAbsent(fileName(pageName), f -> load(pageName, f, true));
    }

    public static PageModel common() {
        return CACHE.computeIfAbsent(COMMON, f -> load(COMMON, f, false));
    }

    /** "Secure Area" -> "secure-area" (the page file name without extension). */
    public static String fileName(String pageName) {
        return PageModel.fileName(pageName);
    }

    /** Forgets loaded page files, so the next lookup reads them again (for tools that write them). */
    public static void reload() {
        CACHE.clear();
    }

    private static PageModel load(String pageName, String file, boolean required) {
        String resource = "pages/" + file + ".yaml";
        try (InputStream in = Resources.open(resource)) {
            if (in == null) {
                if (required) {
                    throw new IllegalArgumentException("No page definition for '" + pageName
                            + "'. Expected file on classpath: " + resource);
                }
                return PageModel.empty(pageName);
            }
            return PageFileReader.read(pageName, in, resource);
        } catch (IOException e) {
            throw new IllegalStateException("Could not read " + resource, e);
        }
    }
}
