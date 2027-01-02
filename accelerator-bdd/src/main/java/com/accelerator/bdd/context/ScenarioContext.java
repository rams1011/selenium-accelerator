package com.accelerator.bdd.context;

import com.accelerator.data.ValueResolver;
import com.accelerator.element.PageElement;
import com.accelerator.locator.LocatorParser;
import com.accelerator.model.PageModel;
import com.accelerator.repository.ObjectRepository;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/**
 * Per-scenario (per-thread) state: the page the scenario is currently on, stored variables,
 * and the PageElements already built (so self-healing state is kept within a scenario).
 */
public final class ScenarioContext {

    private static final ThreadLocal<ScenarioContext> CURRENT = ThreadLocal.withInitial(ScenarioContext::new);

    private PageModel page;
    private final Map<String, PageElement> elements = new HashMap<>();

    private ScenarioContext() {
    }

    public static ScenarioContext get() {
        return CURRENT.get();
    }

    public static void reset() {
        CURRENT.remove();
        com.accelerator.data.Variables.clear();
    }

    // ---------------------------------------------------------------- page

    public void setPage(String pageName) {
        this.page = ObjectRepository.page(pageName);
    }

    public PageModel page() {
        return page;
    }

    // ---------------------------------------------------------------- variables

    public void put(String name, String value) {
        com.accelerator.data.Variables.put(name, value);
    }

    public String var(String name) {
        return com.accelerator.data.Variables.get(name);
    }

    public boolean hasVar(String name) {
        return com.accelerator.data.Variables.has(name);
    }

    // ---------------------------------------------------------------- elements

    /**
     * Resolves an element name used in a step. Lookup order:
     * current page -> pages/common.yaml -> inline locator ("css=...", "xpath=...", "id=..." etc.).
     * "Page name > Element" addresses an element on another page explicitly.
     */
    public PageElement element(String reference) {
        String ref = reference.trim();
        Definition def = definition(ref);
        // Locators may contain ${placeholders} (e.g. "the inbox row for ${requestNo}"); they are resolved now,
        // and the resolved text is part of the cache key so a changed variable gives a fresh element.
        List<String> resolved = def.locators().stream().map(ValueResolver::resolve).toList();
        String key = (page == null ? "" : page.name()) + "|" + ref + "|" + String.join("\u0001", resolved);
        return elements.computeIfAbsent(key, k -> ObjectRepository.pageElement(def.entry(), resolved));
    }

    /** An element from a page file, or an inline locator (an entry without a page file or element). */
    private record Definition(ObjectRepository.Entry entry) {
        List<String> locators() {
            return entry.locators();
        }
    }

    private Definition definition(String ref) {
        var found = ObjectRepository.find(page, ref);
        if (found.isPresent()) {
            return new Definition(found.get());
        }
        if (LocatorParser.isExplicitLocator(ref)) {
            return new Definition(new ObjectRepository.Entry(ref, List.of(ref)));
        }
        int sep = ref.indexOf(" > ");
        if (sep > 0) {
            throw ObjectRepository.unknown(ref.substring(sep + 3).trim(), ObjectRepository.page(ref.substring(0, sep)));
        }
        throw unknown(ref, page);
    }

    private static IllegalArgumentException unknown(String ref, PageModel p) {
        if (p == null) {
            return new IllegalArgumentException("Element '" + ref + "' is unknown and no page is set. "
                    + "Start the scenario with 'Given I am on the \"<page>\" page' or use an inline locator like \"css=...\".");
        }
        TreeSet<String> known = new TreeSet<>(ObjectRepository.knownNames(p));
        return new IllegalArgumentException("Element '" + ref + "' is not defined on page '" + p.name()
                + "'. Known elements: " + known);
    }
}
