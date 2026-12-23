package com.accelerator.healing;

import com.accelerator.config.ConfigManager;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Fingerprints of page elements, one JSON file per page file: {@code <healing.store>/<page>.json}
 * (default {@code src/test/resources/fingerprints}). Commit them with the page files, so healing works in CI.
 * They are written by the page generator and refreshed by test runs on a developer machine
 * ({@code healing.store.update}, default true; set false in CI).
 */
public final class Fingerprints {

    private static final Logger LOG = LoggerFactory.getLogger(Fingerprints.class);
    private static final ObjectMapper JSON = new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT)
            .configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true);
    private static final Map<String, Map<String, Map<String, Object>>> PAGES = new ConcurrentHashMap<>();
    private static final Set<String> DIRTY = ConcurrentHashMap.newKeySet();

    static {
        Runtime.getRuntime().addShutdownHook(new Thread(Fingerprints::save, "fingerprints-save"));
    }

    private Fingerprints() {
    }

    /** The fingerprint of an element, or null. {@code page} is the page file name, e.g. "new-request". */
    public static Map<String, Object> get(String page, String element) {
        return page(page).get(element);
    }

    public static void put(String page, String element, Map<String, Object> fingerprint) {
        Map<String, Object> fp = new TreeMap<>(fingerprint);
        fp.put("captured", LocalDate.now().toString());
        Map<String, Object> old = page(page).put(element, fp);
        if (old == null || !same(old, fp)) {
            DIRTY.add(page);
        }
    }

    /** Writes changed pages. Called at the end of the run (and on JVM exit). */
    public static synchronized void save() {
        if (DIRTY.isEmpty() || !ConfigManager.getBoolean("healing.store.update", true)) {
            return;
        }
        for (String page : Set.copyOf(DIRTY)) {
            Path file = dir().resolve(page + ".json");
            try {
                Files.createDirectories(file.getParent());
                Path tmp = Files.createTempFile(file.getParent(), page, ".tmp");
                JSON.writeValue(tmp.toFile(), new TreeMap<>(PAGES.get(page)));
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                DIRTY.remove(page);
            } catch (IOException e) {
                LOG.warn("Could not save fingerprints to {}: {}", file, e.getMessage());
            }
        }
    }

    static Path dir() {
        return Path.of(ConfigManager.get("healing.store", "src/test/resources/fingerprints"));
    }

    /** For tests of the framework itself. */
    static void clear() {
        PAGES.clear();
        DIRTY.clear();
    }

    private static Map<String, Map<String, Object>> page(String page) {
        return PAGES.computeIfAbsent(page, p -> {
            Path file = dir().resolve(p + ".json");
            if (Files.isRegularFile(file)) {
                try {
                    return new ConcurrentHashMap<>(JSON.readValue(file.toFile(),
                            new TypeReference<Map<String, Map<String, Object>>>() {
                            }));
                } catch (IOException e) {
                    LOG.warn("Ignoring unreadable fingerprints {}: {}", file, e.getMessage());
                }
            }
            return new ConcurrentHashMap<>();
        });
    }

    /**
     * Same element apart from the capture date and small position changes. Numbers are compared by value: a
     * fingerprint read from the file holds Integers, a fresh one from the browser holds Longs (or Doubles), and
     * {@code Long.valueOf(0).equals(Integer.valueOf(0))} is false, which made every recorded page count as changed.
     */
    static boolean same(Map<String, Object> a, Map<String, Object> b) {
        Map<String, Object> x = new TreeMap<>(a);
        Map<String, Object> y = new TreeMap<>(b);
        for (String k : new String[]{"captured", "x", "y", "w", "h"}) {
            x.remove(k);
            y.remove(k);
        }
        return normal(x).equals(normal(y))
                && Math.abs(num(a.get("x")) - num(b.get("x"))) < 40 && Math.abs(num(a.get("y")) - num(b.get("y"))) < 40;
    }

    /** The value with every number as a Double, in maps and lists too, so equals compares numbers by value. */
    private static Object normal(Object o) {
        if (o instanceof Number n) {
            return n.doubleValue();
        }
        if (o instanceof Map<?, ?> m) {
            Map<Object, Object> out = new TreeMap<>();
            m.forEach((k, v) -> out.put(k, normal(v)));
            return out;
        }
        if (o instanceof List<?> l) {
            return l.stream().map(Fingerprints::normal).toList();
        }
        return o;
    }

    private static double num(Object o) {
        return o instanceof Number n ? n.doubleValue() : 0;
    }
}
