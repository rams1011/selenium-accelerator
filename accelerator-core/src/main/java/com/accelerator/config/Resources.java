package com.accelerator.config;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Finds the test project's files on the classpath: config, page files, test data. Looks in the thread's context class
 * loader first (where the command line adds a project's folders when it runs as a fat jar), then in the
 * accelerator's own class loader.
 */
public final class Resources {

    private static final Map<String, String> BUILT_IN = new ConcurrentHashMap<>();

    private Resources() {
    }

    /** The resource, or null if it isn't on the classpath. The caller closes it. */
    public static InputStream open(String name) {
        ClassLoader context = Thread.currentThread().getContextClassLoader();
        if (context != null) {
            InputStream in = context.getResourceAsStream(name);
            if (in != null) {
                return in;
            }
        }
        return Resources.class.getClassLoader().getResourceAsStream(name);
    }

    /** The text of a file that comes with the accelerator (a browser script, a template), never the project's; read once. */
    public static String builtIn(String name) {
        return BUILT_IN.computeIfAbsent(name, n -> {
            try (InputStream in = Resources.class.getClassLoader().getResourceAsStream(n)) {
                if (in == null) {
                    throw new IllegalStateException(n + " missing from the accelerator jar");
                }
                return new String(in.readAllBytes(), StandardCharsets.UTF_8);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        });
    }

    /** Where the resource is, or null. */
    public static URL find(String name) {
        ClassLoader context = Thread.currentThread().getContextClassLoader();
        URL url = context == null ? null : context.getResource(name);
        return url != null ? url : Resources.class.getClassLoader().getResource(name);
    }

    /** A class of the project or the accelerator, e.g. a custom sign-in strategy named in config. */
    public static Class<?> loadClass(String name) throws ClassNotFoundException {
        ClassLoader context = Thread.currentThread().getContextClassLoader();
        if (context != null) {
            try {
                return Class.forName(name, true, context);
            } catch (ClassNotFoundException e) {
                // try the accelerator's own loader
            }
        }
        return Class.forName(name);
    }
}
