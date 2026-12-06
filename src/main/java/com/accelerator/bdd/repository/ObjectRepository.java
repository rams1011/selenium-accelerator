package com.accelerator.bdd.repository;

import com.accelerator.locator.LocatorParser;
import com.accelerator.data.ValueResolver;
import com.accelerator.core.SmartElement;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;

import java.io.IOException;
import java.io.InputStream;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.openqa.selenium.By;

/**
 * Loads page definitions from YAML files on the classpath: {@code pages/<page-name>.yaml}.
 * The page name used in steps is converted to a file name by lower-casing and replacing
 * spaces with dashes: "Secure Area" -> pages/secure-area.yaml.
 *
 * <pre>
 * url: /login                    # optional, relative to base.url
 * elements:
 *   Username: id=username
 *   Login button:                # a list = primary locator + fallbacks (self-healing)
 *     - css=button[type='submit']
 *     - text=Login
 * </pre>
 *
 * An optional {@code pages/common.yaml} holds elements shared by every page (header, menu, footer).
 *
 * <p>Used by the Cucumber steps and by page objects ({@code BasePage.element("Login button")}), so both read
 * the same locators.
 */
public final class ObjectRepository {

    public static final String COMMON = "common";
    private static final ObjectMapper YAML = new ObjectMapper(new YAMLFactory());
    private static final Map<String, PageDefinition> CACHE = new ConcurrentHashMap<>();
    private static final PageDefinition EMPTY = new PageDefinition(COMMON, null, Map.of());

    private static final Pattern PLACEHOLDER = Pattern.compile("\\$\\{([^}]+)}");

    private ObjectRepository() {
    }

    /**
     * An element found in the repository: the name used in reports, its locators (primary first) and the page
     * file it comes from ("login", "common"), for self-healing and the healing report.
     */
    public record Entry(String name, List<String> locators, String file) {
        public Entry(String name, List<String> locators) {
            this(name, locators, null);
        }
    }

    /**
     * Looks the element up on the page, then in common.yaml. "Other Page > Element" looks on another page.
     * Empty if it isn't defined.
     */
    public static Optional<Entry> find(PageDefinition page, String reference) {
        String ref = reference.trim();
        int sep = ref.indexOf(" > ");
        if (sep > 0) {
            PageDefinition other = page(ref.substring(0, sep));
            String name = ref.substring(sep + 3).trim();
            return other.has(name)
                    ? Optional.of(new Entry(other.name() + " > " + name, other.locators(name), fileName(other.name())))
                    : Optional.empty();
        }
        if (page != null && page.has(ref)) {
            return Optional.of(new Entry(ref, page.locators(ref), fileName(page.name())));
        }
        PageDefinition common = common();
        if (common.has(ref)) {
            return Optional.of(new Entry(ref, common.locators(ref), COMMON));
        }
        return Optional.empty();
    }

    /**
     * A ready-to-use element from a page file, for page objects:
     * {@code ObjectRepository.element("Approvals", "Request in inbox", Map.of("requestNo", no))}.
     * Placeholders in the locators are filled from {@code values} first, then as in feature files
     * ({@code ${config:...}}, {@code ${env:...}}, {@code ${today}}, ...).
     *
     * @throws IllegalArgumentException if the page or element isn't defined (the message lists the known names)
     */
    public static SmartElement element(String pageName, String elementName, Map<String, String> values) {
        PageDefinition page = page(pageName);
        Entry entry = find(page, elementName).orElseThrow(() -> unknown(elementName, page));
        List<String> resolved = entry.locators().stream()
                .map(locator -> fill(locator, values, entry.name()))
                .toList();
        return toSmartElement(entry.name(), resolved).definedIn(entry.file(), entry.locators());
    }

    /** Builds a SmartElement: the first locator is the primary, the rest are fallbacks. */
    public static SmartElement toSmartElement(String name, List<String> locators) {
        By primary = LocatorParser.parse(locators.get(0));
        By[] fallbacks = locators.stream().skip(1).map(LocatorParser::parse).toArray(By[]::new);
        return SmartElement.of(name, primary, fallbacks);
    }

    /** Error for an element that isn't defined, listing what is. */
    public static IllegalArgumentException unknown(String elementName, PageDefinition page) {
        TreeSet<String> known = new TreeSet<>(page.elementNames());
        known.addAll(common().elementNames());
        return new IllegalArgumentException("Element '" + elementName + "' is not defined in pages/"
                + fileName(page.name()) + ".yaml or pages/common.yaml. Known elements: " + known);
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

    public static PageDefinition page(String pageName) {
        return CACHE.computeIfAbsent(fileName(pageName), f -> load(pageName, f, true));
    }

    public static PageDefinition common() {
        return CACHE.computeIfAbsent(COMMON, f -> load(COMMON, f, false));
    }

    /** "Secure Area" -> "secure-area" (the YAML file name without extension). */
    public static String fileName(String pageName) {
        return pageName.trim().toLowerCase().replaceAll("\\s+", "-");
    }

    @SuppressWarnings("unchecked")
    private static PageDefinition load(String pageName, String file, boolean required) {
        String resource = "pages/" + file + ".yaml";
        try (InputStream in = ObjectRepository.class.getClassLoader().getResourceAsStream(resource)) {
            if (in == null) {
                if (required) {
                    throw new IllegalArgumentException("No page definition for '" + pageName
                            + "'. Expected file on classpath: " + resource);
                }
                return EMPTY;
            }
            Map<String, Object> root = YAML.readValue(in, Map.class);
            if (root == null) {
                root = Map.of();
            }
            Object url = root.get("url");
            Map<String, List<String>> elements = new LinkedHashMap<>();
            Object raw = root.getOrDefault("elements", Map.of());
            if (!(raw instanceof Map)) {
                throw new IllegalArgumentException(resource + ": 'elements' must be a map of name -> locator");
            }
            for (Map.Entry<String, Object> e : ((Map<String, Object>) raw).entrySet()) {
                Object v = e.getValue();
                if (v instanceof String s) {
                    elements.put(e.getKey(), List.of(s));
                } else if (v instanceof List<?> list && !list.isEmpty()) {
                    elements.put(e.getKey(), list.stream().map(String::valueOf).toList());
                } else {
                    throw new IllegalArgumentException(resource + ": element '" + e.getKey()
                            + "' needs a locator string or a list of locators");
                }
            }
            return new PageDefinition(pageName, url == null ? null : url.toString(), elements);
        } catch (IOException e) {
            throw new IllegalStateException("Could not parse " + resource, e);
        }
    }
}
