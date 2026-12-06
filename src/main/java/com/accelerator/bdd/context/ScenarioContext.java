package com.accelerator.bdd.context;

import com.accelerator.locator.LocatorParser;
import com.accelerator.bdd.repository.ObjectRepository;
import com.accelerator.bdd.repository.PageDefinition;
import com.accelerator.core.SmartElement;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/**
 * Per-scenario (per-thread) state: the page the scenario is currently on, stored variables,
 * and the SmartElements already built (so self-healing state is kept within a scenario).
 */
public final class ScenarioContext {

    private static final ThreadLocal<ScenarioContext> CURRENT = ThreadLocal.withInitial(ScenarioContext::new);

    private PageDefinition page;
    private final Map<String, SmartElement> elements = new HashMap<>();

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

    public PageDefinition page() {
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
    public SmartElement element(String reference) {
        String ref = reference.trim();
        Definition def = definition(ref);
        // Locators may contain ${placeholders} (e.g. "the inbox row for ${requestNo}"); they are resolved now,
        // and the resolved text is part of the cache key so a changed variable gives a fresh element.
        List<String> resolved = def.locators.stream().map(ValueResolver::resolve).toList();
        String key = (page == null ? "" : page.name()) + "|" + ref + "|" + String.join("\u0001", resolved);
        return elements.computeIfAbsent(key, k -> toSmartElement(def.name, resolved).definedIn(def.file, def.locators));
    }

    private record Definition(String name, List<String> locators, String file) {
    }

    private Definition definition(String ref) {
        var found = ObjectRepository.find(page, ref);
        if (found.isPresent()) {
            return new Definition(found.get().name(), found.get().locators(), found.get().file());
        }
        if (LocatorParser.isExplicitLocator(ref)) {
            return new Definition(ref, List.of(ref), null);
        }
        int sep = ref.indexOf(" > ");
        if (sep > 0) {
            throw ObjectRepository.unknown(ref.substring(sep + 3).trim(), ObjectRepository.page(ref.substring(0, sep)));
        }
        throw unknown(ref, page);
    }

    private static SmartElement toSmartElement(String name, List<String> locators) {
        return ObjectRepository.toSmartElement(name, locators);
    }

    private static IllegalArgumentException unknown(String ref, PageDefinition p) {
        if (p == null) {
            return new IllegalArgumentException("Element '" + ref + "' is unknown and no page is set. "
                    + "Start the scenario with 'Given I am on the \"<page>\" page' or use an inline locator like \"css=...\".");
        }
        TreeSet<String> known = new TreeSet<>(p.elementNames());
        known.addAll(ObjectRepository.common().elementNames());
        return new IllegalArgumentException("Element '" + ref + "' is not defined on page '" + p.name()
                + "'. Known elements: " + known);
    }
}
