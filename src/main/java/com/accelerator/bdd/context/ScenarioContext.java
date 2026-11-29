package com.accelerator.bdd.context;

import com.accelerator.bdd.repository.LocatorParser;
import com.accelerator.bdd.repository.ObjectRepository;
import com.accelerator.bdd.repository.PageDefinition;
import com.accelerator.core.SmartElement;
import org.openqa.selenium.By;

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
    private final Map<String, String> variables = new HashMap<>();
    private final Map<String, SmartElement> elements = new HashMap<>();

    private ScenarioContext() {
    }

    public static ScenarioContext get() {
        return CURRENT.get();
    }

    public static void reset() {
        CURRENT.remove();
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
        variables.put(name, value);
    }

    public String var(String name) {
        return variables.get(name);
    }

    public boolean hasVar(String name) {
        return variables.containsKey(name);
    }

    // ---------------------------------------------------------------- elements

    /**
     * Resolves an element name used in a step. Lookup order:
     * current page -> pages/common.yaml -> inline locator ("css=...", "xpath=...", "id=..." etc.).
     * "Page name > Element" addresses an element on another page explicitly.
     */
    public SmartElement element(String reference) {
        String ref = reference.trim();
        String key = (page == null ? "" : page.name()) + "|" + ref;
        return elements.computeIfAbsent(key, k -> build(ref));
    }

    private SmartElement build(String ref) {
        int sep = ref.indexOf(" > ");
        if (sep > 0) {
            PageDefinition other = ObjectRepository.page(ref.substring(0, sep));
            String name = ref.substring(sep + 3).trim();
            if (other.has(name)) {
                return toSmartElement(other.name() + " > " + name, other.locators(name));
            }
            throw unknown(name, other);
        }
        if (page != null && page.has(ref)) {
            return toSmartElement(ref, page.locators(ref));
        }
        PageDefinition common = ObjectRepository.common();
        if (common.has(ref)) {
            return toSmartElement(ref, common.locators(ref));
        }
        if (LocatorParser.isExplicitLocator(ref)) {
            return SmartElement.of(ref, LocatorParser.parse(ref));
        }
        throw unknown(ref, page);
    }

    private static SmartElement toSmartElement(String name, List<String> locators) {
        By primary = LocatorParser.parse(locators.get(0));
        By[] fallbacks = locators.stream().skip(1).map(LocatorParser::parse).toArray(By[]::new);
        return SmartElement.of(name, primary, fallbacks);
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
