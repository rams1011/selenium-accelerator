package com.accelerator.generator;

import com.accelerator.repository.ObjectRepository;
import com.accelerator.config.ConfigManager;
import com.accelerator.driver.DriverManager;
import org.openqa.selenium.WebDriver;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The generator's command line: the help text, which mode runs (--heal, --validate, --record, --code, --watch, a
 * crawl or one page), the browser for the modes that need one, exit codes and one-line errors.
 */
final class Cli {

    private static final String HELP = """
            Page YAML generator - scans a page and writes src/test/resources/pages/<name>.yaml

            Required:
              --url <url>          Page to scan. Relative paths are appended to base.url.
              --name <page name>   Name used in steps, e.g. "Secure Area" -> secure-area.yaml

            Options:
              --interactive        Open a visible browser and wait for Enter before scanning,
                                   so you can log in or click through to the state you want.
              --scope <css>        Only scan inside this container, e.g. "#main" or "form#checkout".
              --include <list>     Comma list of: fields,buttons,links,tables,headings,messages
                                   (default: all). "messages" = flash/toast/error/result areas,
                                   captured even while still hidden or empty.
              --wait-for <css>     Wait until this element is visible before scanning (SPAs).
              --click <locator>    Click this before scanning; repeat for several clicks in order.
                                   Reaches wizard steps, tabs and dialogs, e.g. --click "text=Next".
                                   Combine with --merge to collect every step into one page file.
              --select <locator> <text>
                                   Pick the option containing <text> in a dropdown before scanning,
                                   e.g. a user switcher: --select id=dev-user "Priya Nair".
                                   --click and --select run in the order given.
              --max <n>            Maximum number of elements (default 150).
              --no-frames          Leave out the content of iframes. By default each visible iframe is scanned
                                   too: its elements get "frame: <name>" and the page file a "frames:" section.
              --no-shots           No screenshot of each page for target/crawl-report.html.
              --no-shadow          Leave out the content of web components. By default open shadow roots are
                                   scanned and their elements get shadow=<host> >> ... >> <element> locators.
              --out <dir>          Output folder (default src/test/resources/pages).
              --merge              File exists: keep it as is and append only elements not yet in it.
              --force              File exists: overwrite it.
              --print              Print the YAML to the console instead of writing a file.
              -Dkey=value          Any config override, e.g. -Denv=qa -Dbrowser=edge -Dheadless=false

            Several pages in one run:
              --crawl              After the first page, follow its links on the same site and write a page
                                   file for each page, named from its path ("/trips/new" -> "Trips New").
                                   --name names the first page. Sign in first with --select or --interactive:
                                   the session is kept for every page. --scope still limits what is scanned on
                                   each page. Sign-out, delete and download links are not followed; pages that
                                   differ only by an id are visited once and written with the id as a
                                   parameter (url: /orders/{id}); existing files are skipped unless
                                   --merge or --force.
              --max-pages <n>      Stop after n pages (default 10).
              --max-depth <n>      Follow links at most n steps away from a start page (1 = the pages it links to).
              --max-minutes <n>    Stop after n minutes; the report is still written.
              --delay <ms>         Wait this long before each page, to be gentle with a shared environment.
              --workers <n>        Visit pages with n browsers at once (default 1); the others get the first
                                   browser's cookies and storage, so they are signed in too. Not with --explore.
              --allow <re>         Only visit urls (after base.url) matching this regular expression; repeatable.
              --config <file>      Crawl settings from a file (default: crawl.yaml in the project folder, when
                                   it exists): start pages, maxPages, maxDepth, maxMinutes, delayMs, allow, block,
                                   risky (more words never clicked), follow, scope, include, crawl, explore,
                                   exploreClicks. Options on the command line win over the file.
              --follow <css>       Only follow links inside this container, e.g. "nav" or "#side-menu"
                                   (default: links anywhere on the page).
              --explore            Also click what isn't a link (buttons, menu items, tabs, router links) on
                                   every page: a click that changes the address finds a new page; one that
                                   opens a dialog, tab or section adds its new elements to the page's file; one
                                   that replaces the page's heading and most of its fields at the same address
                                   (a wizard step, another view of a single-page app) is another state of the
                                   page and gets a page file of its own ("Checkout" -> "Checkout Payment").
                                   The page is reloaded after each click. Never clicked: anything whose text,
                                   id or class says delete, remove, submit, save, send, pay, confirm, approve,
                                   reject, sign out, reset, archive, upload, download ... and form submit
                                   buttons. Use against a test environment. Combine with --crawl.
              --explore-clicks <n> Most clicks per page (default 25).
              --explore-skip <re>  More words never to click, as a regular expression, e.g. "publish|book".
              --urls <file>        Scan the pages listed in a file, one url or path per line (# for comments):
                                   e.g. the output of OWASP ZAP's AJAX Spider, Katana or Crawlee, which find
                                   pages that have no links to them. --url is optional (where to sign in first;
                                   it is scanned too); otherwise the first listed page is opened first.
              --save-urls <file>   Also write the list of pages scanned to this file (e.g.
                                   src/test/resources/pages/urls.txt), to commit and rescan later with
                                   --urls <file> --merge. Every multi-page run writes target/crawl-report.md
                                   (each page: how it was found, what happened; leftovers; urls left out; what
                                   --explore didn't click) and target/crawl-urls.txt.
              --sitemap [url]      Scan the pages in the site's sitemap (default <base.url>/sitemap.xml; sitemap
                                   indexes and .xml.gz are read too).
                                   A list is scanned in full unless --max-pages; add --crawl to also follow
                                   links from the listed pages. Urls on other sites, sign-out and download urls,
                                   and second urls for the same page (another id) are left out.

            What changed (writes nothing):
              --diff               Compare each page with its page file (found by url, else by name) and report
                                   elements missing (no locator finds them), found only by a fallback locator,
                                   and new on the page: console, target/ui-diff.md and the crawl report. Works
                                   with --url (one page), --crawl, --urls and --sitemap. Exit code 1 if an
                                   element is missing. Same as the 'diff' command.

            Rows, cards and lists:
              The controls a page has once per row, card or list item are written once, found by the row's text:
              "Edit row button" for ${name} (settings: generator.rows, generator.rows.hover, generator.icons).
              --tidy-rows <file|dir>
                                   Page files from before: open each page and replace the entries written once per
                                   row ("Button 2", "Button 3" ...) with those elements. An entry a test in
                                   src/test uses is listed and kept. Sign in first with --url and --interactive,
                                   --click or --select. Same as the 'tidy-rows' command.
              --dry-run            With --tidy-rows: only say what would change.

            Every multi-page run also writes target/crawl-graph.json (pages and the links, clicks and visits between
            them; input for the 'flows' and 'coverage' commands) and target/crawl-report.html (a card per page with
            its screenshot and where it leads).

            You navigate, the generator writes:
              --watch              Open a visible browser at --url and write a page file for every page you open
                                   (sign in, use menus, fill in forms as a user would). A page is scanned when it
                                   has finished loading, the first time you open it; pages that differ only by an
                                   id count once; existing files are merged (your edits kept) unless --force.
                                   A form, dialog or tab that opens on the same page (e.g. "Add expense") is
                                   added by itself once its new fields have settled; --no-auto-capture turns that
                                   off. Anything else (a message, a panel without fields): click Capture (bottom
                                   right of the page), press Alt+Shift+C, or type c and Enter here: what is on
                                   screen is merged into the page's file (only the open dialog, if there is one).
                                   Only some elements: click Pick (Alt+Shift+P, or p and Enter here), click each
                                   one (Shift+click: everything inside a container; arrow Up: its parent), rename them
                                   if you like and press Enter: just those are added, even inside tables or plain
                                   text. --watch-first-scan none: pages aren't scanned when they open, only what
                                   you pick or capture is added (with --no-auto-capture). Finish with q and Enter, or
                                   close the browser; target/crawl-report.md and crawl-urls.txt are written as for
                                   --crawl. --name names the first page; --scope, --include, --select, --click,
                                   --max-pages, --save-urls and --out work as usual. Other sites (e.g. the sign-in
                                   provider) and sign-out or download pages are not scanned.
              --pick [address]     The same browser, but only the elements you pick are added (the command 'pick'):
                                   --watch --no-auto-capture --watch-first-scan none. Starts at base.url unless
                                   you give a page, e.g. pick /employees.
                                   When a watch or a pick ends and most page files share elements (a menu, a header),
                                   it lists them and asks whether to move them to common.yaml.
              --panel              With pick (a trial): the browser extension's panel opens at the side of the browser
                                   window (in a window of its own where extensions aren't allowed, or with
                                   -Dgenerator.panel=window). Each click adds the element to its list; Save to
                                   project adds them to the page file.

            Code from page files (no browser):
              --code <file|dir>    Write a Java page object (and with --feature a feature skeleton) for a page
                                   file, or every page file in a folder: <Page>Base.java with the elements and
                                   methods (enter/select/set/click, values, isLoaded, open(id) for record urls),
                                   rewritten on every run, and <Page>.java for your own methods, written once.
                                   --package <name>   package of the page objects (default "pages")
                                   --java-out <dir>   default src/test/java
                                   --feature          also write src/test/resources/features/<page>.feature
                                   --single-file      one class per page instead (kept unless --force)
                                   --test             also a TestNG class per page (<Page>Test, written once):
                                                      opens the page and checks it loaded
                                   --test-package <n> its package (default: the page package, .pages -> .tests)
                                   Links return the page they open (from the fingerprints' href), pages/common.yaml
                                   becomes CommonPage (common() on every page), ${...} elements get their action,
                                   date inputs take a LocalDate, file inputs upload a Path, tables give a WebTable.
                                   --force            overwrite your own classes and features too

            Shared elements (no browser):
              --common [dir]       Move the elements most page files share (menu, header, footer) to common.yaml
                                   and remove them from the pages: the same first locator on 80% of the files (at
                                   least 3) and, where fingerprints exist, the same text and link at the same place.
                                   Steps find them there unchanged; page object calls are listed with common().
                                   Scans then leave out what common.yaml has (generator.common.skip=false: keep).
                                   Same as the 'common' command.
              --dry-run            With --common: only say what would move.
              --min <n|n%>         With --common: on how many page files an element must be (default 80%).

            Check page files (no browser):
              --validate [dir]     YAML errors, duplicate names, misspelled locator prefixes (ccs=), invalid
                                   XPath, unclosed ${...}, two names for one locator. Exit code 1 on errors.

            Update page files from a test run's healing report (no browser):
              --heal [report]      Apply target/healing-report.json (or the given file): for every element that
                                   healed, the locator that worked becomes the primary and locators that
                                   stopped matching are removed. Add --print to preview, --out <dir> for
                                   another pages folder. Review the diff before committing.
              --heal --pr          The same on a new branch (--branch <name>, default heal/<date>-<time>): one
                                   commit of the page files and healing history, pushed to origin, with a pull
                                   request by GitHub's gh against --base (default: the branch you are on).
                                   Applied heals also teach healing which fingerprint parts to trust
                                   (healing-history.json, next to the fingerprints).

            The generator also records each element's fingerprint in src/test/resources/fingerprints
            (healing.store), so tests can find elements whose locators break. Commit them with the page files.

            Record numbers, e-mail addresses and known values in a list become ${record}, ${email} or ${name};
            amounts, dates and ages are kept out of names and locators. Known values (people, customers ...):
            -Dgenerator.data.values="Priya Nair; Ravi Kumar" or src/test/resources/generator/data-values.txt.
            --watch and --crawl also learn them by comparing two records of the same page.
            """;

    private Cli() {
    }

    static void main(String[] args) {
        System.exit(execute(args));
    }

    /** Runs the generator and returns its exit code, with errors printed as one line (0 fine, 1 failed, 2 usage). */
    static int execute(String[] args) {
        int exit;
        try {
            exit = run(args);
        } catch (IllegalArgumentException e) {
            System.err.println("ERROR: " + e.getMessage());
            System.err.println("Run with --help for usage.");
            exit = 2;
        } catch (org.openqa.selenium.WebDriverException e) {
            // Selenium's message repeats the whole script and the browser's capabilities: one line says what failed
            System.err.println("ERROR: " + brief(e));
            if (Boolean.getBoolean("generator.debug")) {
                e.printStackTrace();
            } else {
                System.err.println("(-Dgenerator.debug=true shows the full error)");
            }
            exit = 1;
        } catch (Exception e) {
            System.err.println("ERROR: " + e);
            e.printStackTrace();
            exit = 1;
        }
        return exit;
    }

    /**
     * The first line of what went wrong, e.g. "invalid element state: Failed to execute 'matches' on 'Element' ...",
     * without the script, build info and capabilities Selenium adds to its messages.
     */
    static String brief(Throwable e) {
        String m = e instanceof org.openqa.selenium.WebDriverException w && w.getRawMessage() != null
                ? w.getRawMessage() : e.getMessage();
        String first = m == null ? "" : m.lines().map(String::trim).filter(l -> !l.isEmpty()).findFirst().orElse("");
        return first.isEmpty() ? e.getClass().getSimpleName() : first;
    }

    static int run(String[] args) throws IOException {
        if (Arrays.asList(args).contains("--heal")) {
            return HealApplier.run(args);   // no browser: applies target/healing-report.json to the page files
        }
        if (Arrays.asList(args).contains("--validate")) {
            return validate(args);          // no browser: checks the page files
        }
        if (Arrays.asList(args).contains("--common")) {
            return CommonElements.run(args); // no browser: moves what most page files share to common.yaml
        }
        if (Arrays.asList(args).contains("--record")) {
            return Recorder.run(args);      // a visible browser: records what you do as a feature
        }
        if (Arrays.asList(args).contains("--code")) {
            return CodeGenerator.run(args); // no browser: page objects and features from page files
        }
        Options o = Options.parse(args);
        if (o.help) {
            System.out.println(HELP);
            return 0;
        }
        // Selenium's CDP version warnings are noise for a one-off scan.
        java.util.logging.Logger.getLogger("org.openqa.selenium").setLevel(java.util.logging.Level.SEVERE);
        // PageElement reports actions as Allure steps; outside a test there is no test case to attach them to.
        if (org.slf4j.LoggerFactory.getLogger("io.qameta.allure") instanceof ch.qos.logback.classic.Logger allure) {
            allure.setLevel(ch.qos.logback.classic.Level.OFF);
        }
        // Must happen before ConfigManager is first touched.
        o.systemProperties.forEach(System::setProperty);
        if (System.getProperty("headless") == null) {
            System.setProperty("headless", String.valueOf(!(o.interactive || o.watch)));
        }

        // Pages from a url list (any crawler's output) or the sitemap, before the browser starts
        // url -> where it came from, for the crawl report
        Map<String, String> sources = new LinkedHashMap<>();
        if (o.urlsFile != null) {
            List<String> fromFile = UrlSources.fromFile(o.urlsFile, ConfigManager.baseUrl());
            fromFile.forEach(u -> sources.putIfAbsent(u, "list " + o.urlsFile.getFileName()));
            System.out.printf("%d url(s) in %s%n", fromFile.size(), o.urlsFile);
        }
        if (o.sitemap != null) {
            String sitemap = Urls.absolute(o.sitemap.isEmpty() ? "/sitemap.xml" : o.sitemap);
            List<String> fromSitemap = UrlSources.fromSitemap(sitemap);
            System.out.printf("%d url(s) in %s%n", fromSitemap.size(), sitemap);
            fromSitemap.forEach(u -> sources.putIfAbsent(u, "sitemap"));
        }
        if (o.config != null) {
            System.out.println("Crawl settings from " + o.config);
            o.startUrls.forEach(u -> sources.putIfAbsent(Urls.absolute(u), "start in " + o.config.getFileName()));
        }
        List<String> listed = new ArrayList<>(sources.keySet());
        if (o.diff && (o.explore || o.watch || o.merge || o.force)) {
            throw new IllegalArgumentException("--diff compares and writes nothing: use it with --url, --crawl, --urls or "
                    + "--sitemap, not with --explore, --watch, --merge or --force");
        }
        // --diff on one page runs as a crawl of one page, for its report
        boolean multiPage = o.diff || o.crawl || o.explore || o.urlsFile != null || o.sitemap != null || !o.startUrls.isEmpty();
        if ((o.urlsFile != null || o.sitemap != null) && listed.isEmpty() && o.url == null) {
            throw new IllegalArgumentException("No urls to scan in " + (o.urlsFile != null ? o.urlsFile : "the sitemap"));
        }

        Path file = o.name == null ? null : o.outDir.resolve(ObjectRepository.fileName(o.name) + ".yaml");
        if (file != null && !multiPage && !o.watch && Files.exists(file) && !PageFiles.placeholder(file) && !o.merge && !o.force && !o.print) {
            throw new IllegalArgumentException(file + " already exists. Use --merge to add new elements or --force to overwrite.");
        }

        if (o.watch) {
            Watcher.leaveDialogsToThePerson();   // the watch looks at the browser while the person answers its dialogs
        }
        try {
            DriverManager.start();
            WebDriver driver = DriverManager.getDriver();
            if (o.tidyRows != null) {
                if (o.url != null || o.interactive || !o.actions.isEmpty()) {
                    StartPage.open(driver, o, "/");   // where to sign in, or the page of the one file
                }
                return TidyRows.run(driver, o);
            }
            if (!o.panel) {   // the panel opens first, then the page
                StartPage.open(driver, o, listed.isEmpty() ? null : listed.get(0));
            }

            if (o.watch) {
                long started = System.currentTimeMillis();
                ConsoleInput console = ConsoleInput.start();
                int code = o.panel ? PickPanel.run(driver, o, console) : WatchConsole.run(driver, o, console);
                DriverManager.quit();   // before the question: nobody has to answer it for the browser to close
                if (!o.print) {
                    CommonElements.offer(o.outDir, started, console);
                }
                return code;   // you navigate; every page you open gets a page file
            }
            if (multiPage) {
                // --url (or the first listed page, already open) is scanned first, then the list
                return Crawler.crawl(driver, o, sources, true);
            }
            SinglePage.write(driver, o, o.name, file);
            return 0;
        } finally {
            DriverManager.quit();
        }
    }

    /** --validate [dir]: checks every page file; exit code 1 if any has an error. */
    static int validate(String[] args) throws IOException {
        Path dir = Path.of("src", "test", "resources", "pages");
        for (int i = 0; i < args.length; i++) {
            if ((args[i].equals("--validate") || args[i].equals("--out")) && i + 1 < args.length && !args[i + 1].startsWith("--")) {
                dir = Path.of(args[++i]);
            }
        }
        var problems = com.accelerator.model.PageFileValidator.validate(dir, ConfigManager.get("auth.page", "Login"));
        problems.forEach(p -> System.out.println("  " + p));
        long errors = problems.stream()
                .filter(p -> p.severity() == com.accelerator.model.PageFileValidator.Severity.ERROR).count();
        System.out.printf("%n%d error(s), %d warning(s) in %s%n", errors, problems.size() - errors, dir.toAbsolutePath());
        return errors > 0 ? 1 : 0;
    }
}
