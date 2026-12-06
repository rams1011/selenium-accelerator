package com.accelerator.data;

import java.util.HashMap;
import java.util.Map;

/**
 * Values stored during a scenario ("I store ... as "orderId""), per thread, for {@code ${orderId}} in later steps.
 * {@link com.accelerator.bdd.context.ScenarioContext} stores and reads them here; {@link ValueResolver} expands them.
 */
public final class Variables {

    private static final ThreadLocal<Map<String, String>> CURRENT = ThreadLocal.withInitial(HashMap::new);

    private Variables() {
    }

    public static void put(String name, String value) {
        CURRENT.get().put(name, value);
    }

    public static String get(String name) {
        return CURRENT.get().get(name);
    }

    public static boolean has(String name) {
        return CURRENT.get().containsKey(name);
    }

    /** Forgets every value of this thread: a new scenario starts. */
    public static void clear() {
        CURRENT.remove();
    }
}
