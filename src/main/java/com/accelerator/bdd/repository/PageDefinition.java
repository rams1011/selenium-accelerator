package com.accelerator.bdd.repository;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** One page from the object repository: its URL path and its named elements (each with 1..n locators). */
public final class PageDefinition {

    private final String name;
    private final String url;
    private final Map<String, List<String>> elements;

    PageDefinition(String name, String url, Map<String, List<String>> elements) {
        this.name = name;
        this.url = url;
        this.elements = Collections.unmodifiableMap(new LinkedHashMap<>(elements));
    }

    public String name() {
        return name;
    }

    /** Path relative to base.url (e.g. "/login"), a full URL, or null if the page cannot be opened directly. */
    public String url() {
        return url;
    }

    public boolean has(String element) {
        return elements.containsKey(element);
    }

    public List<String> locators(String element) {
        return elements.get(element);
    }

    public Set<String> elementNames() {
        return elements.keySet();
    }
}
