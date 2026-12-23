package com.accelerator.config;

import java.io.InputStream;
import java.net.URL;

/**
 * Finds the test project's files on the classpath: config, page files, test data. Looks in the thread's context class
 * loader first (where the command line adds a project's folders when it runs as a fat jar), then in the
 * accelerator's own class loader.
 */
public final class Resources {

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
