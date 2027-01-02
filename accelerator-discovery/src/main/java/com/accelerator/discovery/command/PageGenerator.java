package com.accelerator.discovery.command;

import java.io.IOException;

/**
 * Scans a page in a real browser and writes an object-repository YAML file
 * (src/test/resources/pages/&lt;page&gt;.yaml) with readable element names and ranked,
 * verified locators (primary + fallbacks).
 *
 * <pre>
 *   .\generate-page.ps1 --url /login --name Login
 *   .\generate-page.ps1 --url /checkout --name Checkout --interactive      (log in / navigate by hand first)
 *   .\generate-page.ps1 --url /login --name Login --merge                  (add new elements, keep your edits)
 * </pre>
 * Run with --help for every option.
 */
public final class PageGenerator {

    private PageGenerator() {
    }

    /** The entry point generate-page.ps1, generate-page.bat and generate-page.sh call; see {@link Cli}. */
    public static void main(String[] args) {
        Cli.main(args);
    }

    /** As {@link #main}, returning the exit code instead of exiting; errors are printed as one line. */
    public static int execute(String[] args) {
        return Cli.execute(args);
    }

    /** As {@link #main}, returning the exit code instead of exiting (for tests). */
    public static int run(String[] args) throws IOException {
        return Cli.run(args);
    }
}
