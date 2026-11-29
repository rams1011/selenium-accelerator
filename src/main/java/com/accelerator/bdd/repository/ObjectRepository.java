package com.accelerator.bdd.repository;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;

import java.io.IOException;
import java.io.InputStream;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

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
 */
public final class ObjectRepository {

    public static final String COMMON = "common";
    private static final ObjectMapper YAML = new ObjectMapper(new YAMLFactory());
    private static final Map<String, PageDefinition> CACHE = new ConcurrentHashMap<>();
    private static final PageDefinition EMPTY = new PageDefinition(COMMON, null, Map.of());

    private ObjectRepository() {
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
