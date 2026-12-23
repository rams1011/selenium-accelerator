package com.accelerator.model;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * One page file of the object repository (format version 2).
 *
 * <pre>
 * schemaVersion: 2
 * url: /checkout                 # optional: path relative to base.url, a full url, or a pattern /orders/{id}
 * extends: [common]              # optional: other page files whose elements this page also has
 * engine: standard               # optional: smart (default) or standard, for every element of this page
 * frames:                        # optional: named iframes, for elements' frame:
 *   payment: css=iframe#stripe
 * ready:                         # optional: when the page is ready, beyond the general waits
 *   visible: [Pay button]
 *   gone: [css=.spinner]
 * elements:
 *   Username: id=username
 *   Login button: [css=button[type='submit'], text=Login]
 *   Email field: {kind: field, locators: [id=email], rules: {required: true}}
 * </pre>
 *
 * @param name          the page name used in steps ("Secure Area")
 * @param file          the file name without extension ("secure-area")
 * @param schemaVersion the format version the file declares (1 if it declares none)
 * @param url           where the page opens, or null if it can't be opened directly
 * @param extendsPages  names of page files whose elements are also on this page, in lookup order
 * @param frames        frame name -> locator of the iframe element
 * @param ready         readiness hints; {@link Ready#NONE} if none
 * @param elements      element name -> element, in file order
 * @param engine        "smart" or "standard" for this page's elements, or null: element.engine decides
 */
public record PageModel(String name, String file, int schemaVersion, String url, List<String> extendsPages,
                        Map<String, String> frames, Ready ready, Map<String, ElementModel> elements, String engine) {

    /** The format version this accelerator writes and reads. Files with a higher version are refused. */
    public static final int CURRENT_VERSION = 2;

    public PageModel {
        extendsPages = extendsPages == null ? List.of() : List.copyOf(extendsPages);
        frames = frames == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(frames));
        ready = ready == null ? Ready.NONE : ready;
        elements = elements == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(elements));
        if (engine != null && !ElementModel.ENGINES.contains(engine)) {
            throw new IllegalArgumentException("engine is smart or standard, not '" + engine + "'");
        }
    }

    /** Without engine. */
    public PageModel(String name, String file, int schemaVersion, String url, List<String> extendsPages,
                     Map<String, String> frames, Ready ready, Map<String, ElementModel> elements) {
        this(name, file, schemaVersion, url, extendsPages, frames, ready, elements, null);
    }

    /** A page that holds nothing (an optional page file that isn't there). */
    public static PageModel empty(String name) {
        return new PageModel(name, fileName(name), CURRENT_VERSION, null, List.of(), Map.of(), Ready.NONE, Map.of());
    }

    public boolean has(String element) {
        return elements.containsKey(element);
    }

    public Optional<ElementModel> element(String name) {
        return Optional.ofNullable(elements.get(name));
    }

    /** Locators of an element, primary first; null if the page has no such element. */
    public List<String> locators(String element) {
        ElementModel e = elements.get(element);
        return e == null ? null : e.locators();
    }

    public Set<String> elementNames() {
        return elements.keySet();
    }

    /** "Secure Area" -> "secure-area": the page file name without extension. */
    public static String fileName(String pageName) {
        return pageName.trim().toLowerCase(Locale.ROOT).replaceAll("\\s+", "-");
    }
}
