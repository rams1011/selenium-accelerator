package com.accelerator.cli;

import java.io.File;
import java.net.MalformedURLException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Lets the fat jar see the project it runs in. On a project's own test classpath (generate-page.ps1) nothing is
 * needed. Run as {@code java -jar}, the project's config, page files, test data and compiled classes (a custom
 * sign-in strategy, for instance) are added from the current folder:
 * {@code target/test-classes}, {@code target/classes}, {@code src/test/resources}, {@code src/main/resources},
 * plus any jars or folders in the {@code accelerator.classpath} system property (path-separator separated).
 * <p>They are made the thread's context class loader, which the accelerator uses to find project resources.
 */
final class ProjectClasspath {

    static final String MARKER = "config/default.properties";

    private ProjectClasspath() {
    }

    static void install(Path projectDir) {
        ClassLoader current = Thread.currentThread().getContextClassLoader();
        if (current != null && current.getResource(MARKER) != null && System.getProperty("accelerator.classpath") == null) {
            return;   // already on the project's classpath
        }
        List<URL> urls = new ArrayList<>();
        for (String dir : List.of("target/test-classes", "target/classes", "src/test/resources", "src/main/resources")) {
            add(urls, projectDir.resolve(dir));
        }
        String extra = System.getProperty("accelerator.classpath");
        if (extra != null) {
            for (String part : extra.split(File.pathSeparator)) {
                if (!part.isBlank()) {
                    add(urls, Path.of(part.trim()));
                }
            }
        }
        if (!urls.isEmpty()) {
            ClassLoader parent = current != null ? current : ProjectClasspath.class.getClassLoader();
            Thread.currentThread().setContextClassLoader(new URLClassLoader("project", urls.toArray(URL[]::new), parent));
        }
    }

    private static void add(List<URL> urls, Path p) {
        if (Files.exists(p)) {
            try {
                urls.add(p.toUri().toURL());
            } catch (MalformedURLException e) {
                throw new IllegalArgumentException("Bad classpath entry: " + p, e);
            }
        }
    }
}
