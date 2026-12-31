package com.accelerator.cli;

import com.accelerator.data.FormData;
import com.accelerator.discovery.codegen.Flows;
import com.accelerator.discovery.command.PageGenerator;
import com.accelerator.discovery.extension.ExtensionWriter;
import com.accelerator.discovery.report.Coverage;
import com.accelerator.discovery.report.Stability;
import com.accelerator.model.PageFileMigrator;
import com.accelerator.model.PageFileReader;
import com.accelerator.model.PageModel;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * The accelerator's command line. Runs from a project folder, either on the project's test classpath
 * (generate-page.ps1 / .bat / .sh) or on its own as a fat jar:
 * <pre>
 *   java -jar accelerator-cli-all.jar scan --url /login --name Login
 *   java -jar accelerator-cli-all.jar crawl --url / --max-pages 20
 *   java -jar accelerator-cli-all.jar validate
 * </pre>
 * As a fat jar it reads the project's config, page files and test data from the current folder
 * (see {@link ProjectClasspath}).
 */
public final class Main {

    /** Command -> what it does, for the help text. Order is the help's order. */
    static final Map<String, String> COMMANDS = new java.util.LinkedHashMap<>();

    static {
        COMMANDS.put("scan", "Scan one page and write its page file (--url, --name; --merge, --force, --click ...)");
        COMMANDS.put("crawl", "Follow links from --url and write a page file for each page (--max-pages, --urls, --sitemap)");
        COMMANDS.put("explore", "Crawl and also click menus, tabs and dialogs (risky actions are never clicked)");
        COMMANDS.put("watch", "You use the app in a browser; every page you open gets a page file");
        COMMANDS.put("pick", "You click elements in a browser; only those are added to the page's file: pick [page address]");
        COMMANDS.put("diff", "Compare pages with their page files: missing, fallback-only and new elements (--url, --crawl); exit 1 if missing");
        COMMANDS.put("common", "Move the elements most page files share (menu, header) to common.yaml: common [dir] (--dry-run, --min 80%)");
        COMMANDS.put("tidy-rows", "Replace page file entries written once per row with one element per control: tidy-rows <file|dir> (--dry-run)");
        COMMANDS.put("record", "Record what you do in the browser as a feature (--url, --name)");
        COMMANDS.put("validate", "Check the page files [dir]; exit code 1 on errors");
        COMMANDS.put("migrate", "Bring page files [dir] to format version " + PageModel.CURRENT_VERSION);
        COMMANDS.put("data", "Test data from the page files' rules: testdata/<page>.csv with a valid row and one per rule (--page, --out, --force)");
        COMMANDS.put("flows", "Navigation tests from target/crawl-graph.json (crawl or watch): a feature, or TestNG with --test");
        COMMANDS.put("coverage", "Which page files and elements no feature or page object uses (target/coverage.md)");
        COMMANDS.put("stability", "How likely each element's primary locator is to break, 0-100, weakest first (target/locator-stability.md)");
        COMMANDS.put("heal", "Apply target/healing-report.json to the page files (--pr: on a branch, with a pull request)");
        COMMANDS.put("codegen", "Page objects (and --feature files) from page files: codegen [dir] --package com.acme.pages");
        COMMANDS.put("extension", "Write Pick and Capture as a Chrome and Edge extension to load unpacked (--out, default target/extension)");
        COMMANDS.put("version", "Print the accelerator version");
        COMMANDS.put("help", "This text; '<command> --help' for a command's options");
    }

    private Main() {
    }

    public static void main(String[] args) {
        System.exit(run(args, System.out, System.err));
    }

    /** Runs a command and returns its exit code (0 = fine, 1 = failed, 2 = wrong usage). */
    public static int run(String[] args, PrintStream out, PrintStream err) {
        ProjectClasspath.install(Path.of("").toAbsolutePath());
        if (args.length == 0 || List.of("help", "--help", "-h").contains(args[0])) {
            out.println(help());
            return 0;
        }
        String command = args[0];
        String[] rest = Arrays.copyOfRange(args, 1, args.length);
        try {
            return switch (command) {
                case "scan" -> PageGenerator.execute(rest);
                case "crawl" -> PageGenerator.execute(with("--crawl", rest));
                case "explore" -> PageGenerator.execute(with("--explore", rest));
                case "watch" -> PageGenerator.execute(with("--watch", rest));
                case "pick" -> PageGenerator.execute(with("--pick", rest));
                case "record" -> PageGenerator.execute(with("--record", rest));
                case "diff" -> PageGenerator.execute(with("--diff", rest));
                case "tidy-rows" -> PageGenerator.execute(with("--tidy-rows", rest));
                case "common" -> PageGenerator.execute(with("--common", rest));
                case "flows" -> Flows.run(rest, out);
                case "coverage" -> Coverage.run(rest, out);
                case "stability" -> Stability.run(rest, out);
                case "heal" -> PageGenerator.execute(with("--heal", rest));
                case "validate" -> PageGenerator.execute(with("--validate", rest));
                case "codegen" -> PageGenerator.execute(with("--code", rest));
                case "migrate" -> migrate(rest, out);
                case "data" -> data(rest, out, err);
                case "extension" -> ExtensionWriter.run(rest, version(), out);
                case "version" -> {
                    out.println("accelerator " + version());
                    yield 0;
                }
                default -> {
                    if (command.startsWith("--")) {
                        yield PageGenerator.execute(args);   // the generator's own flags: --url /x --name X --crawl ...
                    }
                    err.println("Unknown command '" + command + "'.\n");
                    err.println(help());
                    yield 2;
                }
            };
        } catch (IOException | IllegalArgumentException e) {
            err.println("ERROR: " + e.getMessage());
            return 1;
        }
    }

    private static String[] with(String flag, String[] rest) {
        List<String> all = new ArrayList<>();
        all.add(flag);
        all.addAll(Arrays.asList(rest));
        return all.toArray(String[]::new);
    }

    static int migrate(String[] args, PrintStream out) throws IOException {
        Path dir = args.length > 0 && !args[0].startsWith("-") ? Path.of(args[0]) : Path.of("src", "test", "resources", "pages");
        if (!Files.isDirectory(dir)) {
            throw new IOException("No pages folder " + dir.toAbsolutePath());
        }
        int changed = 0;
        for (PageFileMigrator.Result r : PageFileMigrator.migrate(dir)) {
            if (r.changed()) {
                changed++;
                out.println("  " + r.file().getFileName() + ": " + r.note());
            }
        }
        out.printf("%d file(s) migrated to version %d in %s%n", changed, PageModel.CURRENT_VERSION, dir.toAbsolutePath());
        return 0;
    }

    /**
     * {@code data [pages dir] [--page Name] [--out dir] [--force]}: writes testdata/&lt;page&gt;.csv for each page with
     * fields. An existing file is kept unless --force (it may have been edited).
     */
    static int data(String[] args, PrintStream out, PrintStream err) throws IOException {
        Path dir = Path.of("src", "test", "resources", "pages");
        Path outDir = null;
        String only = null;
        boolean force = false;
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--page" -> only = value(args, ++i, "--page");
                case "--out" -> outDir = Path.of(value(args, ++i, "--out"));
                case "--force" -> force = true;
                case "--help" -> {
                    out.println("accelerator data [pages dir] [--page <name>] [--out <dir>] [--force]\n"
                            + "  Writes <out>/<page>.csv (default out: testdata next to the pages folder): a 'valid' row,\n"
                            + "  then one row per rule that breaks only that rule. Existing files are kept without --force.");
                    return 0;
                }
                default -> {
                    if (args[i].startsWith("-")) {
                        err.println("Unknown option " + args[i] + " for data; see 'data --help'");
                        return 2;
                    }
                    dir = Path.of(args[i]);
                }
            }
        }
        if (!Files.isDirectory(dir)) {
            throw new IOException("No pages folder " + dir.toAbsolutePath());
        }
        if (outDir == null) {
            Path parent = dir.toAbsolutePath().getParent();
            outDir = parent == null ? Path.of("testdata") : parent.resolve("testdata");
        }
        List<Path> files;
        try (var stream = Files.list(dir)) {
            files = stream.filter(f -> f.toString().endsWith(".yaml") || f.toString().endsWith(".yml")).sorted().toList();
        }
        int written = 0;
        boolean found = false;
        for (Path file : files) {
            String base = file.getFileName().toString().replaceFirst("\\.ya?ml$", "");
            if (base.equals(com.accelerator.repository.ObjectRepository.COMMON)) {
                continue;
            }
            PageModel page = PageFileReader.read(title(base), Files.readString(file), file.toString());
            if (only != null && !only.equalsIgnoreCase(page.name()) && !only.equalsIgnoreCase(base)) {
                continue;
            }
            found = true;
            FormData.Result data = FormData.rows(page);
            if (data.fields().isEmpty()) {
                if (only != null) {
                    out.println("  " + file.getFileName() + ": no fields (elements with a value kind, or with rules:)");
                }
                continue;
            }
            Path target = outDir.resolve(base + ".csv");
            if (Files.exists(target) && !force) {
                out.println("  " + target + " exists, kept (--force to write it again)");
                continue;
            }
            Files.createDirectories(outDir);
            Files.writeString(target, data.csv("Made from pages/" + file.getFileName() + " by 'accelerator data' on "
                    + java.time.LocalDate.now() + ". Edit freely: it is not written again without --force."));
            written++;
            out.printf("  %s: %d field(s), %d row(s)%n", target, data.fields().size(), data.rows().size());
            data.notes().forEach(n -> out.println("    note: " + n));
        }
        if (only != null && !found) {
            err.println("No page '" + only + "' in " + dir.toAbsolutePath());
            return 1;
        }
        out.printf("%d test data file(s) written to %s%n", written, outDir.toAbsolutePath());
        return 0;
    }

    private static String value(String[] args, int i, String option) {
        if (i >= args.length) {
            throw new IllegalArgumentException(option + " needs a value");
        }
        return args[i];
    }

    /** "sign-up" -> "Sign Up". */
    private static String title(String base) {
        StringBuilder sb = new StringBuilder();
        for (String w : base.split("[-_ ]+")) {
            if (!w.isEmpty()) {
                sb.append(sb.isEmpty() ? "" : " ").append(Character.toUpperCase(w.charAt(0))).append(w.substring(1));
            }
        }
        return sb.toString();
    }

    static String version() {
        String v = Main.class.getPackage().getImplementationVersion();
        return v == null ? "(development build)" : v;
    }

    static String help() {
        StringBuilder sb = new StringBuilder("""
                Selenium Accelerator command line

                Usage: accelerator <command> [options] [-Dkey=value ...]
                Run it from the test project's folder: it reads config/, pages/ and testdata/ from there.

                Commands:
                """);
        COMMANDS.forEach((c, d) -> sb.append(String.format("  %-10s %s%n", c, d)));
        sb.append("""

                Examples:
                  accelerator scan --url /login --name Login
                  accelerator crawl --url / --max-pages 20 -Denv=qa
                  accelerator watch --url / --scope main
                  accelerator validate src/test/resources/pages
                  accelerator data --page Checkout
                  accelerator diff --url / --crawl
                  accelerator flows && accelerator coverage
                """);
        return sb.toString();
    }
}
