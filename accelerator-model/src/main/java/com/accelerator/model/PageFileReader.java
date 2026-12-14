package com.accelerator.model;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Reads a page file (format version 1 or 2) into a {@link PageModel}. Version 1 files (url + elements as a locator or
 * a list of locators) are a subset of version 2 and read the same way. Anything the reader doesn't understand is an
 * error with the file and element in the message: a typo must not silently turn a setting off.
 */
public final class PageFileReader {

    private static final ObjectMapper YAML = new ObjectMapper(new YAMLFactory())
            .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION);

    static final Set<String> PAGE_KEYS = Set.of("schemaVersion", "url", "extends", "frames", "ready", "elements", "engine");
    static final Set<String> ELEMENT_KEYS = Set.of("kind", "locators", "frame", "rules", "data", "waitFor", "nth", "stable", "engine");
    static final Set<String> RULE_KEYS = Set.of("required", "minLength", "maxLength", "pattern", "min", "max",
            "options", "readonly");
    static final Set<String> READY_KEYS = Set.of("visible", "gone");

    /** A page file that can't be read, with where the problem is. */
    public static final class PageFileException extends IllegalArgumentException {
        private final String source;
        private final String element;

        public PageFileException(String source, String element, String message) {
            super(source + (element == null ? "" : " > " + element) + ": " + message);
            this.source = source;
            this.element = element;
        }

        public String source() {
            return source;
        }

        public String element() {
            return element;
        }
    }

    private PageFileReader() {
    }

    /**
     * Reads a page file.
     *
     * @param pageName the page name used in steps ("Secure Area")
     * @param source   where it came from, for messages ("pages/secure-area.yaml")
     */
    public static PageModel read(String pageName, InputStream in, String source) throws IOException {
        Object root;
        byte[] bytes = in.readAllBytes();
        String text = new String(bytes, java.nio.charset.StandardCharsets.UTF_8);
        if (text.lines().map(String::strip).allMatch(l -> l.isEmpty() || l.startsWith("#") || l.equals("---"))) {
            return fromMap(pageName, null, source);   // empty, or comments only
        }
        try {
            root = YAML.readValue(bytes, Object.class);
        } catch (JsonProcessingException e) {
            String msg = e.getOriginalMessage();
            throw new PageFileException(source, null, (msg != null && msg.startsWith("Duplicate field")
                    ? "duplicate name " + msg.substring(msg.indexOf('\'')) : "not valid YAML: " + msg)
                    + (e.getLocation() == null ? "" : " (line " + e.getLocation().getLineNr() + ")"));
        }
        return fromMap(pageName, root, source);
    }

    /** Reads a page file already parsed into maps and lists (null = an empty file). */
    public static PageModel read(String pageName, String yaml, String source) {
        try {
            return read(pageName, new java.io.ByteArrayInputStream(yaml.getBytes(java.nio.charset.StandardCharsets.UTF_8)), source);
        } catch (IOException e) {
            throw new PageFileException(source, null, e.getMessage());
        }
    }

    @SuppressWarnings("unchecked")
    static PageModel fromMap(String pageName, Object rootObject, String source) {
        if (rootObject == null) {
            return new PageModel(pageName, PageModel.fileName(pageName), 1, null, List.of(), Map.of(), Ready.NONE, Map.of());
        }
        if (!(rootObject instanceof Map<?, ?> rootMap)) {
            throw new PageFileException(source, null, "a page file is a map with url, elements, ...");
        }
        Map<String, Object> root = (Map<String, Object>) rootMap;
        for (String key : root.keySet()) {
            if (!PAGE_KEYS.contains(key)) {
                throw new PageFileException(source, null, "unknown key '" + key + "'; a page file has " + sorted(PAGE_KEYS));
            }
        }
        int version = version(root.get("schemaVersion"), source);
        Object url = root.get("url");
        if (url != null && !(url instanceof String)) {
            throw new PageFileException(source, null, "url must be text");
        }
        List<String> extendsPages = strings(root.get("extends"), source, null, "extends");
        Map<String, String> frames = frames(root.get("frames"), source);
        Ready ready = ready(root.get("ready"), source);

        Object raw = root.get("elements");
        Map<String, ElementModel> elements = new LinkedHashMap<>();
        if (raw != null) {
            if (!(raw instanceof Map<?, ?> map)) {
                throw new PageFileException(source, null, "'elements' must be a map of name: locator");
            }
            for (Map.Entry<String, Object> e : ((Map<String, Object>) map).entrySet()) {
                String name = String.valueOf(e.getKey());
                ElementModel element = element(name, e.getValue(), source);
                if (element.frame() != null && !frames.containsKey(element.frame())) {
                    throw new PageFileException(source, name, "frame '" + element.frame() + "' is not in this page's frames: "
                            + frames.keySet());
                }
                elements.put(name, element);
            }
        }
        String engine = engine(root.get("engine"), source, null);
        return new PageModel(pageName, PageModel.fileName(pageName), version, (String) url, extendsPages, frames, ready, elements,
                engine);
    }

    private static int version(Object v, String source) {
        if (v == null) {
            return 1;
        }
        if (!(v instanceof Integer i) || i < 1) {
            throw new PageFileException(source, null, "schemaVersion must be a whole number, e.g. 2");
        }
        if (i > PageModel.CURRENT_VERSION) {
            throw new PageFileException(source, null, "schemaVersion " + i + " is newer than this accelerator reads ("
                    + PageModel.CURRENT_VERSION + "); update the accelerator");
        }
        return i;
    }

    @SuppressWarnings("unchecked")
    static ElementModel element(String name, Object v, String source) {
        if (v instanceof String || v instanceof List<?>) {
            return ElementModel.of(name, locators(v, source, name));
        }
        if (!(v instanceof Map<?, ?> m)) {
            throw new PageFileException(source, name, "needs a locator, a list of locators, or a map with locators:");
        }
        Map<String, Object> map = (Map<String, Object>) m;
        for (String key : map.keySet()) {
            if (!ELEMENT_KEYS.contains(key)) {
                throw new PageFileException(source, name, "unknown key '" + key + "'; an element has " + sorted(ELEMENT_KEYS));
            }
        }
        if (!map.containsKey("locators")) {
            throw new PageFileException(source, name, "needs locators:");
        }
        Kind kind = null;
        if (map.get("kind") != null) {
            String k = String.valueOf(map.get("kind"));
            kind = Kind.of(k).orElseThrow(() -> new PageFileException(source, name, "unknown kind '" + k + "'; use one of "
                    + java.util.Arrays.stream(Kind.values()).map(Kind::label).toList()));
        }
        try {
            return new ElementModel(name, locators(map.get("locators"), source, name), kind,
                    text(map.get("frame"), source, name, "frame"), rules(map.get("rules"), source, name),
                    text(map.get("data"), source, name, "data"), text(map.get("waitFor"), source, name, "waitFor"),
                    integer(map.get("nth"), source, name, "nth"), bool(map.get("stable"), source, name, "stable"),
                    engine(map.get("engine"), source, name));
        } catch (PageFileException e) {
            throw e;
        } catch (IllegalArgumentException e) {
            throw new PageFileException(source, name, e.getMessage());
        }
    }

    private static String engine(Object v, String source, String name) {
        if (v == null) {
            return null;
        }
        String e = String.valueOf(v);
        if (!ElementModel.ENGINES.contains(e)) {
            throw new PageFileException(source, name, "engine is smart or standard, not '" + e + "'");
        }
        return e;
    }

    private static List<String> locators(Object v, String source, String name) {
        List<String> out = strings(v, source, name, "locators");
        if (out.isEmpty()) {
            throw new PageFileException(source, name, "needs at least one locator");
        }
        for (String l : out) {
            if (l.isBlank()) {
                throw new PageFileException(source, name, "empty locator");
            }
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    private static Rules rules(Object v, String source, String name) {
        if (v == null) {
            return Rules.NONE;
        }
        if (!(v instanceof Map<?, ?> m)) {
            throw new PageFileException(source, name, "rules must be a map, e.g. {required: true, maxLength: 50}");
        }
        Map<String, Object> r = (Map<String, Object>) m;
        for (String key : r.keySet()) {
            if (!RULE_KEYS.contains(key)) {
                throw new PageFileException(source, name, "unknown rule '" + key + "'; rules are " + sorted(RULE_KEYS));
            }
        }
        return new Rules(bool(r.get("required"), source, name, "required"), integer(r.get("minLength"), source, name, "minLength"),
                integer(r.get("maxLength"), source, name, "maxLength"), text(r.get("pattern"), source, name, "pattern"),
                scalar(r.get("min")), scalar(r.get("max")), strings(r.get("options"), source, name, "options"),
                bool(r.get("readonly"), source, name, "readonly"));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, String> frames(Object v, String source) {
        if (v == null) {
            return Map.of();
        }
        if (!(v instanceof Map<?, ?> m)) {
            throw new PageFileException(source, null, "frames must be a map of name: locator of the iframe");
        }
        Map<String, String> out = new LinkedHashMap<>();
        for (Map.Entry<String, Object> e : ((Map<String, Object>) m).entrySet()) {
            if (!(e.getValue() instanceof String s) || s.isBlank()) {
                throw new PageFileException(source, null, "frame '" + e.getKey() + "' needs the locator of its iframe");
            }
            out.put(String.valueOf(e.getKey()), s);
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    private static Ready ready(Object v, String source) {
        if (v == null) {
            return Ready.NONE;
        }
        if (!(v instanceof Map<?, ?> m)) {
            throw new PageFileException(source, null, "ready must be a map with visible: and/or gone:");
        }
        Map<String, Object> r = (Map<String, Object>) m;
        for (String key : r.keySet()) {
            if (!READY_KEYS.contains(key)) {
                throw new PageFileException(source, null, "unknown key 'ready." + key + "'; use visible or gone");
            }
        }
        return new Ready(strings(r.get("visible"), source, null, "ready.visible"), strings(r.get("gone"), source, null, "ready.gone"));
    }

    private static List<String> strings(Object v, String source, String element, String what) {
        if (v == null) {
            return List.of();
        }
        if (v instanceof String s) {
            return List.of(s);
        }
        if (v instanceof List<?> list) {
            List<String> out = new ArrayList<>();
            for (Object o : list) {
                if (o == null || o instanceof Map || o instanceof List) {
                    throw new PageFileException(source, element, what + " must be text or a list of text");
                }
                out.add(String.valueOf(o));
            }
            return out;
        }
        if (v instanceof Number || v instanceof Boolean) {
            return List.of(String.valueOf(v));
        }
        throw new PageFileException(source, element, what + " must be text or a list of text");
    }

    private static String text(Object v, String source, String element, String what) {
        if (v == null) {
            return null;
        }
        if (v instanceof Map || v instanceof List) {
            throw new PageFileException(source, element, what + " must be text");
        }
        String s = String.valueOf(v);
        if (s.isBlank()) {
            throw new PageFileException(source, element, what + " is empty");
        }
        return s;
    }

    private static String scalar(Object v) {
        return v == null ? null : String.valueOf(v);
    }

    private static Boolean bool(Object v, String source, String element, String what) {
        if (v == null) {
            return null;
        }
        if (!(v instanceof Boolean b)) {
            throw new PageFileException(source, element, what + " must be true or false");
        }
        return b;
    }

    private static Integer integer(Object v, String source, String element, String what) {
        if (v == null) {
            return null;
        }
        if (!(v instanceof Integer i)) {
            throw new PageFileException(source, element, what + " must be a whole number");
        }
        return i;
    }

    private static List<String> sorted(Set<String> keys) {
        return keys.stream().sorted().toList();
    }
}
