package com.example.local;

import com.accelerator.generator.Watcher;
import org.openqa.selenium.By;
import org.openqa.selenium.Keys;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.interactions.Actions;
import org.testng.Assert;
import org.testng.annotations.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

/** --crawl against the local site: one page file per page reached from the home page. */
@Test(singleThreaded = true)   // runs change system properties (summary.dir) that the report test reads
public class GeneratorCrawlTest {

    /** -D options of a generator run stay set in this JVM: keep reports of later tests in target/. */
    @org.testng.annotations.AfterMethod(alwaysRun = true)
    public void restoreReportFolder() {
        System.clearProperty("summary.dir");
        System.clearProperty("generator.data.values");
        System.clearProperty("browser.bidi");
        System.clearProperty("generator.watch.click.window");
    }

    @Test
    public void crawlReportAndSavedUrls() throws Exception {
        Path out = Files.createTempDirectory("crawl");
        Path reports = Files.createTempDirectory("reports");
        Path saved = reports.resolve("kept/urls.txt");
        int exit = (int) invoke("--url", "/home.html", "--name", "Home", "--crawl", "--max-pages", "1",
                "--save-urls", saved.toString(), "--out", out.toString(),
                "-Dhealing.store.update=false", "-Dsummary.dir=" + reports);
        Assert.assertEquals(exit, 0);

        String report = Files.readString(reports.resolve("crawl-report.md"));
        // The site is named once; the table shows paths, so rows stay short
        Assert.assertTrue(report.contains("- **Site:** http://"), report);
        Assert.assertTrue(report.contains("| Home | `/home.html` | start | written: "), report);
        Assert.assertTrue(report.contains("| `home.yaml` |"), "file name only: " + report);
        Assert.assertTrue(report.contains("## Found but not visited (--max-pages)"), report);
        Assert.assertTrue(report.contains("- `/items.html` (link on /home.html)"), "how the leftover page was found: " + report);
        Assert.assertTrue(report.contains("| `/files/report.csv` | link on /home.html | sign-out, delete or download |"), report);
        Assert.assertFalse(report.lines().filter(l -> l.startsWith("| ")).anyMatch(l -> l.contains("http")),
                "no full urls in the tables: " + report);
        try (Stream<Path> s = Files.list(reports)) {
            Assert.assertTrue(s.noneMatch(p -> p.toString().endsWith(".tmp")), "no temporary files left");
        }

        String list = Files.readString(saved);
        Assert.assertEquals(list, Files.readString(reports.resolve("crawl-urls.txt")), "--save-urls has the same list");
        Assert.assertTrue(list.lines().anyMatch(l -> l.endsWith("/home.html") && !l.startsWith("#")), list);
        Assert.assertTrue(list.lines().anyMatch(l -> l.startsWith("# ") && l.endsWith("/items.html")), "leftovers as comments: " + list);

        // The saved list is input for the next run: the same pages, merged
        int again = (int) invoke("--urls", saved.toString(), "--merge", "--out", out.toString(),
                "-Dhealing.store.update=false", "-Dsummary.dir=" + reports);
        Assert.assertEquals(again, 0);
        String second = Files.readString(reports.resolve("crawl-report.md"));
        Assert.assertTrue(second.contains("| Home | `/home.html` | list urls.txt | merged: nothing new |"), second);
    }

    @Test
    public void crawlWritesAPageFilePerPage() throws Exception {
        Path out = Files.createTempDirectory("crawl");
        int exit = (int) invoke("--url", "/home.html", "--name", "Home", "--crawl", "--max-pages", "3",
                "--out", out.toString(), "-Dhealing.store.update=false");
        Assert.assertEquals(exit, 0);
        List<String> files = files(out);
        Assert.assertTrue(files.contains("home.yaml"), files.toString());
        Assert.assertTrue(files.contains("items.yaml"), "the Items link was followed: " + files);
        Assert.assertFalse(files.stream().anyMatch(f -> f.contains("report")), "downloads are not followed: " + files);
        String items = Files.readString(out.resolve("items.yaml"));
        Assert.assertTrue(items.contains("url: /items.html"), items);
        Assert.assertTrue(items.startsWith("# yaml-language-server: $schema="), "schema line for IDE autocomplete");
    }

    @Test
    public void severalBrowsersCrawlTogetherAndShareTheSignIn() throws Exception {
        Path out = Files.createTempDirectory("crawl-workers");
        Path reports = Files.createTempDirectory("crawl-workers-report");
        // members.html sets the cookie the members pages need; the second browser only has it if it was copied
        java.io.PrintStream stdout = System.out;
        java.io.ByteArrayOutputStream captured = new java.io.ByteArrayOutputStream();
        System.setOut(new java.io.PrintStream(captured, true, java.nio.charset.StandardCharsets.UTF_8));
        // The first members page waits for a second one: browser 1 can't visit them all before browser 2's Chrome is up.
        // Its page load may take as long as that start: more than the usual page load timeout.
        LocalSite.membersTogether = new java.util.concurrent.CountDownLatch(2);
        int exit;
        try {
            exit = (int) invoke("--url", "/members.html", "--name", "Members", "--crawl", "--workers", "2",
                "--delay", "1500", "--max-pages", "4", "--no-shots", "--out", out.toString(), "-Dhealing.store.update=false",
                "-Dtimeout.pageload=180", "-Dsummary.dir=" + reports);
        } finally {
            LocalSite.membersTogether = null;
            System.clearProperty("timeout.pageload");
            System.setOut(stdout);
        }
        String console = captured.toString(java.nio.charset.StandardCharsets.UTF_8);
        stdout.print(console);
        Assert.assertEquals(exit, 0);
        Assert.assertTrue(console.contains(", browser 2] "), "the second browser visited pages: " + console);
        Assert.assertEquals(files(out), List.of("members-orders.yaml", "members-profile.yaml", "members-settings.yaml",
                "members.yaml"), "no login.yaml: every browser was 'signed in'");
        String report = Files.readString(reports.resolve("crawl-report.md"));
        Assert.assertEquals(report.lines().filter(l -> l.contains("written: ")).count(), 4, report);

        Assert.assertTrue(Assert.expectThrows(java.lang.reflect.InvocationTargetException.class,
                () -> invoke("--url", "/home.html", "--explore", "--workers", "2")).getCause().getMessage()
                .contains("--workers is for --crawl"));
    }

    @Test
    public void scopeLimitsTheScanNotTheLinks() throws Exception {
        Path out = Files.createTempDirectory("crawl");
        // Every page has an h1 but no links in it: the Items link outside it is still followed
        invoke("--url", "/home.html", "--name", "Home", "--crawl", "--scope", "h1", "--max-pages", "3",
                "--out", out.toString(), "-Dhealing.store.update=false");
        Assert.assertTrue(files(out).contains("items.yaml"), files(out).toString());
        Assert.assertFalse(Files.readString(out.resolve("home.yaml")).contains("Items"), "the scan stayed inside --scope");
    }

    @Test
    public void pagesWithoutTheScopeAreSkippedNotFatal() throws Exception {
        Path out = Files.createTempDirectory("crawl");
        // Only home.html has #who: Items is visited but skipped, and the crawl finishes normally
        int exit = (int) invoke("--url", "/home.html", "--name", "Home", "--crawl", "--scope", "#who", "--max-pages", "3",
                "--out", out.toString(), "-Dhealing.store.update=false");
        Assert.assertEquals(exit, 0);
        Assert.assertEquals(files(out), List.of("home.yaml"));
    }

    @Test
    public void followLimitsTheLinks() throws Exception {
        Path out = Files.createTempDirectory("crawl");
        // Only the download link is inside #download, and downloads aren't followed: one page only
        invoke("--url", "/home.html", "--name", "Home", "--crawl", "--follow", "#download", "--max-pages", "3",
                "--out", out.toString(), "-Dhealing.store.update=false");
        Assert.assertEquals(files(out), List.of("home.yaml"));
    }

    @Test
    public void urlListFromAnotherTool() throws Exception {
        Path out = Files.createTempDirectory("crawl");
        Path list = Files.createTempFile("urls", ".txt");
        Files.writeString(list, """
                # e.g. exported from OWASP ZAP or Katana
                /widgets.html
                /shadow.html
                /widgets.html?tab=2
                https://elsewhere.example/page
                /files/report.csv
                """);
        int exit = (int) invoke("--urls", list.toString(), "--out", out.toString(), "-Dhealing.store.update=false");
        Assert.assertEquals(exit, 0);
        // No --url: the first listed page is opened first. Duplicates, other sites and downloads are left out.
        Assert.assertEquals(files(out), List.of("shadow.yaml", "widgets.yaml"));
    }

    @Test
    public void sitemapWithSignInPage() throws Exception {
        Path out = Files.createTempDirectory("crawl");
        // --url is the page where sign-in actions would run; it is scanned too, then the sitemap's pages
        int exit = (int) invoke("--url", "/home.html", "--name", "Home", "--sitemap", "--out", out.toString(),
                "-Dhealing.store.update=false");
        Assert.assertEquals(exit, 0);
        Assert.assertEquals(files(out), List.of("home.yaml", "shadow.yaml", "widgets.yaml"));
    }

    @Test
    public void listedPagesAreNotFollowedWithoutCrawl() throws Exception {
        Path out = Files.createTempDirectory("crawl");
        Path list = Files.createTempFile("urls", ".txt");
        Files.writeString(list, "/home.html\n");
        invoke("--urls", list.toString(), "--out", out.toString(), "-Dhealing.store.update=false");
        Assert.assertEquals(files(out), List.of("home.yaml"), "the Items link on home is not followed");
        Path out2 = Files.createTempDirectory("crawl");
        invoke("--urls", list.toString(), "--crawl", "--out", out2.toString(), "-Dhealing.store.update=false");
        Assert.assertTrue(files(out2).contains("items.yaml"), "with --crawl it is: " + files(out2));
    }

    @Test
    public void exploreFindsPagesAndStatesWithoutLinks() throws Exception {
        Path out = Files.createTempDirectory("explore");
        int dangerBefore = LocalSite.DANGEROUS_CLICKS.get();
        int notesBefore = LocalSite.NOTE_POSTS.get();
        int exit = (int) invoke("--url", "/app/home", "--name", "App Home", "--explore", "--max-pages", "6",
                "--out", out.toString(), "-Dhealing.store.update=false");
        Assert.assertEquals(exit, 0);

        // Pages reached only through buttons and client-side routes; order 18 is the same page as order 17
        Assert.assertEquals(files(out), List.of("app-home.yaml", "app-orders-details.yaml", "app-orders.yaml", "app-reports.yaml"));
        String home = Files.readString(out.resolve("app-home.yaml"));
        Assert.assertTrue(home.contains("Time zone"), "the Preferences tab's fields were added: " + home);
        Assert.assertTrue(home.contains("Search help"), "the Help dialog's field was added: " + home);
        Assert.assertEquals(LocalSite.DANGEROUS_CLICKS.get(), dangerBefore, "Delete account and Sign out were never clicked");
        Assert.assertEquals(LocalSite.NOTE_POSTS.get(), notesBefore, "the form was never submitted");
    }

    @Test
    public void exploreKeepsToTheMaxPages() throws Exception {
        Path out = Files.createTempDirectory("explore");
        invoke("--url", "/app/home", "--name", "App Home", "--explore", "--max-pages", "1",
                "--out", out.toString(), "-Dhealing.store.update=false");
        Assert.assertEquals(files(out), List.of("app-home.yaml"));
    }

    // ------------------------------------------------------------------ --watch (Selenium stands in for the person)

    @Test
    public void watchWritesThePagesYouOpenAndWhatYouCapture() throws Exception {
        Path out = Files.createTempDirectory("watch");
        Path reports = Files.createTempDirectory("watch-reports");
        Path saved = reports.resolve("urls.txt");
        System.setProperty("summary.dir", reports.toString());
        com.accelerator.driver.DriverManager.start();
        try {
            WebDriver d = com.accelerator.driver.DriverManager.getDriver();
            d.get(com.accelerator.config.ConfigManager.baseUrl() + "/app/home");
            com.accelerator.core.Waits.pageReady();
            Watcher w = Watcher.start(d, "--url", "/app/home", "--name", "App Home", "--out", out.toString(),
                    "--save-urls", saved.toString());

            Assert.assertTrue(String.valueOf(w.step()).contains("/app/home -> App Home: written"), "the start page");
            Assert.assertTrue(String.valueOf(w.lastStatus()).matches("Page generator: Saved \\d+ element\\(s\\) in app-home.yaml"),
                    "the page shows what was saved: " + w.lastStatus());
            Assert.assertNull(w.step(), "nothing new while you stay on the page");

            // You click through the app (buttons and client-side routes, no links)
            d.findElement(By.id("nav-orders")).click();
            Assert.assertTrue(String.valueOf(w.step()).contains("/app/orders -> App Orders: written"));
            d.findElement(By.xpath("//button[.='Open order 17']")).click();
            Assert.assertTrue(String.valueOf(w.step()).contains("/app/orders/17 -> App Orders Details: written"));
            d.navigate().back();
            Assert.assertNull(w.step(), "Orders is already done");
            d.findElement(By.xpath("//button[.='Open order 18']")).click();
            String compared = String.valueOf(w.step());
            Assert.assertTrue(compared.contains("compared /app/orders/18 with /app/orders/17: no data in the element names"),
                    "order 18 is the same page as order 17, checked once for data: " + compared);
            Assert.assertNull(w.step(), "compared once");

            // A dialog: captured with the keyboard shortcut, only the dialog is scanned
            d.findElement(By.id("nav-home")).click();
            Assert.assertNull(w.step());
            d.findElement(By.id("open-help")).click();
            new Actions(d).keyDown(Keys.ALT).keyDown(Keys.SHIFT).sendKeys("c").keyUp(Keys.SHIFT).keyUp(Keys.ALT).perform();
            String dialog = String.valueOf(w.step());
            Assert.assertTrue(dialog.contains("a dialog") && dialog.contains("added to app-home.yaml"), dialog);
            Assert.assertTrue(String.valueOf(w.lastStatus()).matches(
                    "Page generator: added \\d+ element\\(s\\) from the dialog to app-home.yaml"), w.lastStatus());
            String home = Files.readString(out.resolve("app-home.yaml"));
            Assert.assertTrue(home.contains("Search help"), home);
            Assert.assertFalse(home.contains("Time zone"), "the Preferences tab wasn't open yet");

            // A tab with new fields: added by itself once the fields have settled (no Capture needed)
            d.findElement(By.id("help-close")).click();
            d.findElement(By.id("tab-prefs")).click();
            Assert.assertNull(w.step(), "the first look only notes the new fields");
            Assert.assertEquals(w.lastStatus(), "Page generator: new fields found, adding them…");
            String tab = String.valueOf(w.step());
            Assert.assertTrue(tab.contains("new fields on /app/home: the page as it is now"), tab);
            Assert.assertTrue(String.valueOf(w.lastStatus()).matches(
                    "Page generator: added \\d+ element\\(s\\) from the new fields to app-home.yaml"), w.lastStatus());
            Assert.assertNull(w.step(), "captured once");
            home = Files.readString(out.resolve("app-home.yaml"));
            Assert.assertTrue(home.contains("Time zone"), home);
            Assert.assertFalse(home.contains("Capture"), "the Capture button is never scanned: " + home);

            String report = Files.readString(w.finish());
            Assert.assertTrue(report.contains("`--watch`"), report);
            Assert.assertTrue(report.contains("| App Home | `/app/home` | start | written: "), report);
            Assert.assertTrue(report.contains("| App Orders | `/app/orders` | you opened it | written: "), report);
            Assert.assertTrue(report.contains("- 'Capture' on /app/home: a dialog,"), report);
            Assert.assertTrue(report.contains("- 'New fields' on /app/home: the page as it is now,"), report);
            Assert.assertEquals(files(out), List.of("app-home.yaml", "app-orders-details.yaml", "app-orders.yaml"));
            Assert.assertTrue(Files.readString(saved).contains("/app/orders/17"), Files.readString(saved));        } finally {
            com.accelerator.driver.DriverManager.quit();
        }
    }

    @org.testng.annotations.DataProvider
    public Object[][] bidi() {
        return new Object[][]{{true}, {false}};
    }

    /** The click that opened a page labels the link (flows replays it); a typed address or an old click is a visit. */
    @Test(dataProvider = "bidi")
    public void watchRecordsTheClickThatOpenedAPage(boolean bidi) throws Exception {
        Path out = Files.createTempDirectory("watch-clicks");
        Path reports = Files.createTempDirectory("watch-clicks-reports");
        System.setProperty("summary.dir", reports.toString());
        System.setProperty("browser.bidi", String.valueOf(bidi));   // false: the click comes back from sessionStorage
        System.setProperty("generator.watch.click.window", "2");
        com.accelerator.driver.DriverManager.start();
        try {
            WebDriver d = com.accelerator.driver.DriverManager.getDriver();
            String base = com.accelerator.config.ConfigManager.baseUrl();
            d.get(base + "/app/home");
            com.accelerator.core.Waits.pageReady();
            Watcher w = Watcher.start(d, "--url", "/app/home", "--name", "App Home", "--out", out.toString(), "--no-shots",
                    "--no-auto-capture", "-Dhealing.store.update=false");
            Assert.assertTrue(String.valueOf(w.step()).contains("App Home: written"));

            d.findElement(By.id("nav-orders")).click();                 // a click that opens a page
            Assert.assertTrue(String.valueOf(w.step()).contains("App Orders: written"));
            d.get(base + "/app/reports");                                // a typed address
            Assert.assertTrue(String.valueOf(w.step()).contains("App Reports: written"));
            d.findElement(By.id("nav-home")).click();
            Assert.assertNull(w.step(), "App Home is done");
            d.findElement(By.id("tab-prefs")).click();                   // a click that opens no page ...
            Thread.sleep(2500);                                          // ... long before the address changes
            d.get(base + "/app/orders");
            w.step();
            w.finish();

            com.accelerator.generator.NavGraph graph = com.accelerator.generator.NavGraph.read(reports.resolve("crawl-graph.json"));
            List<com.accelerator.generator.NavGraph.Link> links = graph.links();
            com.accelerator.generator.NavGraph.Link toOrders = links.stream()
                    .filter(l -> l.from().equals("App Home") && l.to().equals("App Orders") && "click".equals(l.how()))
                    .findFirst().orElseThrow(() -> new AssertionError("the click to Orders: " + links));
            Assert.assertEquals(toOrders.label(), "Orders button", "named as the page files name it: " + links);
            Assert.assertTrue(toOrders.locators().stream().anyMatch(l -> l.contains("nav-orders")), toOrders.toString());
            Assert.assertTrue(links.stream().anyMatch(l -> l.from().equals("App Orders") && l.to().equals("App Reports")
                    && "visit".equals(l.how()) && l.locators() == null), "the typed address: " + links);
            Assert.assertTrue(links.stream().anyMatch(l -> l.from().equals("App Reports") && l.to().equals("App Home")
                    && "click".equals(l.how())), "back home by a click: " + links);
            Assert.assertTrue(links.stream().anyMatch(l -> l.from().equals("App Home") && l.to().equals("App Orders")
                    && "visit".equals(l.how())), "the tab click was too long before: " + links);
        } finally {
            com.accelerator.driver.DriverManager.quit();
        }
    }

    /** generate-page --watch as a person runs it: pages are written while it waits, q + Enter finishes it. */
    @Test
    public void watchFromTheCommandLineEndsWithQ() throws Exception {
        Path out = Files.createTempDirectory("watch-cli");
        Path reports = Files.createTempDirectory("watch-cli-reports");
        java.io.InputStream console = System.in;
        Path page = out.resolve("app-home.yaml");
        long atLatest = System.currentTimeMillis() + 90_000;   // the person types q once the page was written
        System.setIn(new java.io.InputStream() {
            private final byte[] q = "q\n".getBytes(java.nio.charset.StandardCharsets.UTF_8);
            private int next;

            @Override
            public int read() {
                while (!Files.exists(page) && System.currentTimeMillis() < atLatest) {
                    try {
                        Thread.sleep(100);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        return -1;
                    }
                }
                return next < q.length ? q[next++] : -1;
            }
        });
        try {
            int exit = (int) invoke("--url", "/app/home", "--watch", "--out", out.toString(),
                    "-Dhealing.store.update=false", "-Dsummary.dir=" + reports);
            Assert.assertEquals(exit, 0);
            Assert.assertTrue(Files.exists(page), "the start page was written while watching");
            Assert.assertTrue(Files.exists(reports.resolve("crawl-report.md")), "q writes the crawl report");
        } finally {
            System.setIn(console);
            System.clearProperty("summary.dir");
        }
    }

    @Test
    public void watchMergesIntoExistingFiles() throws Exception {
        Path out = Files.createTempDirectory("watch");
        System.setProperty("summary.dir", Files.createTempDirectory("watch-reports").toString());
        com.accelerator.driver.DriverManager.start();
        try {
            WebDriver d = com.accelerator.driver.DriverManager.getDriver();
            d.get(com.accelerator.config.ConfigManager.baseUrl() + "/app/reports");
            com.accelerator.core.Waits.pageReady();
            String first = String.valueOf(Watcher.start(d, "--url", "/app/reports", "--out", out.toString()).step());
            Assert.assertTrue(first.contains("App Reports: written"), first);
            Path file = out.resolve("app-reports.yaml");
            Files.writeString(file, Files.readString(file).replace("From date:", "Report start date:"));

            String again = String.valueOf(Watcher.start(d, "--url", "/app/reports", "--out", out.toString()).step());
            Assert.assertTrue(again.contains("merged: nothing new"), again);
            Assert.assertTrue(Files.readString(file).contains("Report start date:"), "your rename is kept");
        } finally {
            com.accelerator.driver.DriverManager.quit();
        }
    }

    @Test
    public void dataInAListBecomesParametersAndIsKeptOutOfNames() throws Exception {
        Path out = Files.createTempDirectory("inbox");
        int exit = (int) invoke("--url", "/inbox.html", "--name", "Inbox", "--out", out.toString(),
                "-Dhealing.store.update=false", "-Dgenerator.data.values=Priya Nair; Ravi Kumar");
        Assert.assertEquals(exit, 0);
        String yaml = Files.readString(out.resolve("inbox.yaml"));
        // without the comments ("# ${record}: e.g. TR-2026-50058") no record, person or amount is left
        String code = String.join("\n", yaml.lines().map(l -> l.replaceAll("\\s+#.*$", "")).toList());
        for (String data : new String[]{"TR-2026-50058", "EC-2026-00001", "Priya Nair", "Ravi Kumar", "12,500", "10d late", "3 Dec"}) {
            Assert.assertFalse(code.contains(data), data + " in\n" + yaml);
        }
        // one element for every row
        Assert.assertTrue(yaml.contains("Record button:") && yaml.contains("//div[@role='button'][contains(normalize-space(), '${record}')]"), yaml);
        Assert.assertTrue(yaml.contains("Select record checkbox:") && yaml.contains("css=input[aria-label='Select ${record}']"), yaml);
        Assert.assertTrue(yaml.contains("Record link:") && yaml.contains("xpath=//a[contains(normalize-space(), '${record}')]"), yaml);
        Assert.assertFalse(yaml.contains("Record link 2") || yaml.contains("Record button 2"), "rows collapse into one: " + yaml);
        Assert.assertTrue(yaml.contains("${record}: e.g. TR-2026-50058"), "the example stays as a comment: " + yaml);
        Assert.assertTrue(yaml.contains("Name link:") && yaml.contains("xpath=//a[contains(normalize-space(), '${name}')]"), "a known person: " + yaml);
        // names from labels and placeholders keep the part before the data
        Assert.assertTrue(yaml.contains("Add a note for:"), yaml);
        Assert.assertTrue(yaml.contains("Defaults to the estimate:"), yaml);
        Assert.assertTrue(yaml.contains("Due heading:"), yaml);
        Assert.assertTrue(yaml.contains("Approve button:") && yaml.contains("text=Approve"), "the rest is as before: " + yaml);
    }

    @Test
    public void watchFindsDataByComparingTwoRecords() throws Exception {
        Path out = Files.createTempDirectory("watch");
        System.setProperty("summary.dir", Files.createTempDirectory("watch-reports").toString());
        com.accelerator.driver.DriverManager.start();
        try {
            WebDriver d = com.accelerator.driver.DriverManager.getDriver();
            d.get(com.accelerator.config.ConfigManager.baseUrl() + "/app/people/1");
            com.accelerator.core.Waits.pageReady();
            Watcher w = Watcher.start(d, "--url", "/app/people/1", "--out", out.toString());
            w.step();
            Path file = out.resolve("app-people-details.yaml");
            Assert.assertTrue(Files.readString(file).contains("Dana Weiss heading:"), "one record alone can't tell: " + Files.readString(file));

            d.get(com.accelerator.config.ConfigManager.baseUrl() + "/app/people/2");
            com.accelerator.core.Waits.pageReady();
            String compared = String.valueOf(w.step());
            Assert.assertTrue(compared.contains("1 element(s) named after data fixed"), compared);
            String yaml = Files.readString(file);
            Assert.assertTrue(yaml.contains("Page heading:") && !yaml.contains("Dana Weiss"), yaml);
            Assert.assertTrue(yaml.contains("Contact heading:") && yaml.contains("text=Contact"), "the same text on both records stays: " + yaml);
            Assert.assertTrue(com.accelerator.generator.DataValues.learned().contains("Omar Haddad"), "data for the rest of the run");
            Path report = w.finish();
            Assert.assertTrue(Files.readString(report).contains("## Looks like data"), Files.readString(report));
        } finally {
            com.accelerator.driver.DriverManager.quit();
        }
    }

    @Test
    public void watchAddsAMessageThatAppearsAfterAnAction() throws Exception {
        Path out = Files.createTempDirectory("watch");
        System.setProperty("summary.dir", Files.createTempDirectory("watch-reports").toString());
        com.accelerator.driver.DriverManager.start();
        try {
            WebDriver d = com.accelerator.driver.DriverManager.getDriver();
            d.get(com.accelerator.config.ConfigManager.baseUrl() + "/app/reports");
            com.accelerator.core.Waits.pageReady();
            Watcher w = Watcher.start(d, "--url", "/app/reports", "--out", out.toString());
            w.step();
            Path file = out.resolve("app-reports.yaml");
            Assert.assertFalse(Files.readString(file).contains("role='status'"), "no message before the action");

            d.findElement(By.id("run-report")).click();
            w.step();   // seen once: the message may still be filling in
            String added = String.valueOf(w.step());
            Assert.assertTrue(added.contains("message on /app/reports"), added);
            Assert.assertTrue(Files.readString(file).contains("role='status'"), Files.readString(file));
            Assert.assertTrue(w.lastStatus().contains("from the message"), w.lastStatus());
            w.finish();
        } finally {
            com.accelerator.driver.DriverManager.quit();
        }
    }

    @Test
    public void watchPutsTheSignInFormInLoginYamlAndScansThePageOnceSignedIn() throws Exception {
        Path out = Files.createTempDirectory("watch");
        System.setProperty("summary.dir", Files.createTempDirectory("watch-reports").toString());
        com.accelerator.driver.DriverManager.start();
        try {
            WebDriver d = com.accelerator.driver.DriverManager.getDriver();
            d.get(com.accelerator.config.ConfigManager.baseUrl() + "/signin.html");
            com.accelerator.core.Waits.pageReady();
            Watcher w = Watcher.start(d, "--url", "/signin.html", "--name", "Dashboard", "--out", out.toString());
            String first = String.valueOf(w.step());
            Assert.assertTrue(first.contains("sign-in form at /signin.html -> login.yaml"), first);
            String login = Files.readString(out.resolve("login.yaml"));
            Assert.assertTrue(login.contains("Email:") && login.contains("Password:") && login.contains("Sign in button:"), login);
            Assert.assertNull(w.step(), "still the sign-in form: nothing else is scanned");
            Assert.assertEquals(files(out), List.of("login.yaml"));

            d.findElement(By.id("login-email")).sendKeys("dana@example.org");
            d.findElement(By.id("login-password")).sendKeys("not-a-real-password");
            d.findElement(By.cssSelector("button[type=submit]")).click();
            Assert.assertNull(w.step(), "'Signing in…' on the form: still nothing");
            new org.openqa.selenium.support.ui.WebDriverWait(d, java.time.Duration.ofSeconds(10))
                    .until(x -> !x.findElements(By.xpath("//h1[normalize-space()='Dashboard']")).isEmpty());

            String page = String.valueOf(w.step());
            Assert.assertTrue(page.contains("/signin.html -> Dashboard"), "the same address, now the page itself: " + page);
            String yaml = Files.readString(out.resolve("dashboard.yaml"));
            Assert.assertTrue(yaml.contains("Dashboard heading:") && yaml.contains("Sign out button:"), yaml);
            Assert.assertFalse(yaml.contains("Password") || yaml.contains("Signing"), yaml);
            Assert.assertFalse(Files.readString(out.resolve("login.yaml")).contains("Signing"));
            w.finish();
        } finally {
            com.accelerator.driver.DriverManager.quit();
        }
    }

    @Test
    public void thePageTakesNoInputWhileTheWatchIsBusy() throws Exception {
        Path out = Files.createTempDirectory("watch");
        System.setProperty("summary.dir", Files.createTempDirectory("watch-reports").toString());
        com.accelerator.driver.DriverManager.start();
        try {
            WebDriver d = com.accelerator.driver.DriverManager.getDriver();
            d.get(com.accelerator.config.ConfigManager.baseUrl() + "/inbox.html");
            com.accelerator.core.Waits.pageReady();
            Watcher w = Watcher.start(d, "--url", "/inbox.html", "--out", out.toString());
            w.step();
            org.openqa.selenium.JavascriptExecutor js = (org.openqa.selenium.JavascriptExecutor) d;
            org.openqa.selenium.WebElement note = d.findElement(By.cssSelector("textarea"));
            note.click();   // the step is over: the page takes clicks again

            js.executeScript("window.__accWatchStatus('Page generator: scanning this page…', 'busy')");
            Assert.expectThrows(org.openqa.selenium.ElementClickInterceptedException.class, note::click);
            js.executeScript("arguments[0].focus()", note);
            new org.openqa.selenium.interactions.Actions(d).sendKeys("typed while busy").perform();
            Assert.assertEquals(note.getAttribute("value"), "", "keys don't reach the page while it is scanned");

            js.executeScript("window.__accWatchIdle()");
            note.click();
            note.sendKeys("typed after");
            Assert.assertEquals(note.getAttribute("value"), "typed after");
            w.finish();
        } finally {
            com.accelerator.driver.DriverManager.quit();
        }
    }

    @Test
    public void busyControlsAreSkippedAndAPlaceholderFileIsReplaced() throws Exception {
        Path out = Files.createTempDirectory("busy");
        Files.writeString(out.resolve("busy.yaml"), "# placeholder: the first scan replaces this file\nurl: /\nelements:\n  Page body: tag=body\n");
        int exit = (int) invoke("--url", "/busy.html", "--name", "Busy", "--out", out.toString(), "-Dhealing.store.update=false");
        Assert.assertEquals(exit, 0, "a placeholder file is not 'already exists'");
        String yaml = Files.readString(out.resolve("busy.yaml"));
        Assert.assertFalse(yaml.contains("Page body") || yaml.contains("placeholder"), "replaced, not merged: " + yaml);
        Assert.assertTrue(yaml.contains("Save button:") && yaml.contains("Read more"), "ordinary controls stay: " + yaml);
        Assert.assertFalse(yaml.contains("Saving") || yaml.contains("Uploading") || yaml.contains("Loading"), yaml);
    }

    @Test
    public void watchLeavesTheBrowsersDialogsToThePerson() throws Exception {
        Path out = Files.createTempDirectory("watch");
        System.setProperty("summary.dir", Files.createTempDirectory("watch-reports").toString());
        Watcher.leaveDialogsToThePerson();   // as --watch does before it starts the browser
        com.accelerator.driver.DriverManager.start();
        try {
            WebDriver d = com.accelerator.driver.DriverManager.getDriver();
            d.get(com.accelerator.config.ConfigManager.baseUrl() + "/dialogs.html");
            com.accelerator.core.Waits.pageReady();
            Watcher w = Watcher.start(d, "--url", "/dialogs.html", "--name", "Records", "--out", out.toString());
            Assert.assertTrue(String.valueOf(w.step()).contains("-> Records: written"));

            // "Delete this record?": the watch keeps looking at the browser while the person reads it
            d.findElement(By.id("delete")).click();
            for (int i = 0; i < 3; i++) {
                w.step();
            }
            org.openqa.selenium.Alert dialog;
            try {
                dialog = d.switchTo().alert();
            } catch (org.openqa.selenium.NoAlertPresentException e) {
                Assert.fail("the watch closed the person's confirm dialog; the page says: "
                        + d.findElement(By.id("result")).getText());
                return;
            }
            Assert.assertEquals(dialog.getText(), "Delete this record?");
            dialog.accept();   // the person answers
            Assert.assertEquals(d.findElement(By.id("result")).getText(), "deleted", "the person's answer counts");

            d.findElement(By.id("notice")).click();
            w.step();
            Assert.assertEquals(d.switchTo().alert().getText(), "Saved for later", "an alert stays until it is read");
            d.switchTo().alert().accept();
            w.step();   // the watch goes on once the dialog is answered
            Assert.assertEquals(d.findElement(By.id("result")).getText(), "notice read");
            w.finish();
        } finally {
            com.accelerator.driver.DriverManager.quit();
            System.clearProperty("cap.unhandledPromptBehavior");
        }
    }

    @Test
    public void aPageThatReplacesArrayFromIsStillScanned() throws Exception {
        Path out = Files.createTempDirectory("legacy");
        int exit = (int) invoke("--url", "/legacy.html", "--name", "Requests", "--out", out.toString(),
                "-Dhealing.store.update=false");
        Assert.assertEquals(exit, 0);
        String yaml = Files.readString(out.resolve("requests.yaml"));
        Assert.assertTrue(yaml.contains("Search requests:") && yaml.contains("New request button:")
                && yaml.contains("Requests heading:"), "fields, buttons and headings, not only messages: " + yaml);
    }

    @Test
    public void watchCapturesAFormAfterThePageReplacesArrayFrom() throws Exception {
        Path out = Files.createTempDirectory("watch");
        System.setProperty("summary.dir", Files.createTempDirectory("watch-reports").toString());
        com.accelerator.driver.DriverManager.start();
        try {
            WebDriver d = com.accelerator.driver.DriverManager.getDriver();
            d.get(com.accelerator.config.ConfigManager.baseUrl() + "/legacy.html");
            com.accelerator.core.Waits.pageReady();
            Watcher w = Watcher.start(d, "--url", "/legacy.html", "--name", "Requests", "--out", out.toString());
            Assert.assertTrue(String.valueOf(w.step()).contains("-> Requests: written"));
            // like Prototype.js: a Set becomes an empty array
            ((org.openqa.selenium.JavascriptExecutor) d).executeScript(
                    "Array.from = x => (x && typeof x.length === 'number') ? Array.prototype.slice.call(x) : [];");
            d.findElement(By.id("new-request")).click();
            String added = null;
            for (int i = 0; i < 4 && (added == null || !added.contains("new fields")); i++) {
                added = w.step();
            }
            Assert.assertTrue(String.valueOf(added).contains("element(s) added"), String.valueOf(added));
            String yaml = Files.readString(out.resolve("requests.yaml"));
            Assert.assertTrue(yaml.contains("Subject:") && yaml.contains("Send request button:"), yaml);
            w.finish();
        } finally {
            com.accelerator.driver.DriverManager.quit();
        }
    }

    @Test
    public void watchGivesUpOnAPageItCannotScanAndGoesOn() throws Exception {
        Path out = Files.createTempDirectory("watch");
        Path reports = Files.createTempDirectory("watch-reports");
        System.setProperty("summary.dir", reports.toString());
        com.accelerator.driver.DriverManager.start();
        try {
            WebDriver d = com.accelerator.driver.DriverManager.getDriver();
            d.get(com.accelerator.config.ConfigManager.baseUrl() + "/broken.html");
            com.accelerator.core.Waits.pageReady();
            Watcher w = Watcher.start(d, "--url", "/broken.html", "--out", out.toString());
            Assert.assertNull(w.step(), "first failure: tried again at the next step");
            Assert.assertNull(w.step());
            String gaveUp = String.valueOf(w.step());
            Assert.assertTrue(gaveUp.contains("/broken.html: not saved, the scan failed 3 times")
                    && gaveUp.contains("matches is broken on this page"), gaveUp);
            Assert.assertFalse(gaveUp.contains("Capabilities") || gaveUp.contains("Command:"), "one line: " + gaveUp);
            Assert.assertNull(w.step(), "not tried again");
            w.capture();
            Assert.assertNull(w.step(), "nothing to add to a page that could not be scanned");

            d.findElement(By.linkText("Requests")).click();
            com.accelerator.core.Waits.pageReady();
            Assert.assertTrue(String.valueOf(w.step()).contains("/legacy.html -> Legacy: written"), "the watch goes on");
            String report = Files.readString(w.finish());
            Assert.assertTrue(report.contains("failed: ") && report.contains("matches is broken"), report);
            Assert.assertEquals(files(out), List.of("legacy.yaml"));
        } finally {
            com.accelerator.driver.DriverManager.quit();
        }
    }

    @Test
    public void aCrawlSkipsAPageItCannotScan() throws Exception {
        Path out = Files.createTempDirectory("crawl");
        System.setProperty("summary.dir", Files.createTempDirectory("crawl-reports").toString());
        int exit = (int) invoke("--url", "/broken.html", "--crawl", "--max-pages", "2", "--out", out.toString(),
                "-Dhealing.store.update=false");
        Assert.assertEquals(exit, 0, "one page failing doesn't end the crawl");
        Assert.assertEquals(files(out), List.of("legacy.yaml"), "its links are still followed");
    }

    // In this class, not GeneratorDiscoveryTest: they read the report from summary.dir, which the tests here set
    @Test
    public void aWizardStepAtTheSameUrlGetsAPageFileOfItsOwn() throws Exception {
        Path out = Files.createTempDirectory("wizard");
        Path reports = Files.createTempDirectory("wizard-reports");
        Assert.assertEquals(invoke("--url", "/wizard.html", "--name", "Wizard", "--explore", "--max-pages", "1",
                "--out", out.toString(), "-Dhealing.store.update=false", "-Dsummary.dir=" + reports), 0);
        com.accelerator.model.PageModel first = com.accelerator.model.PageFileReader.read("Wizard", Files.readString(out.resolve("wizard.yaml")), "wizard.yaml");
        Assert.assertTrue(first.has("Full name"), first.elementNames().toString());
        Assert.assertFalse(first.has("Address"), "step 2 is not merged into step 1: " + first.elementNames());

        Path step2 = out.resolve("wizard-delivery.yaml");
        Assert.assertTrue(Files.exists(step2), "the Delivery step has its own file: " + files(out));
        com.accelerator.model.PageModel delivery = com.accelerator.model.PageFileReader.read("Wizard Delivery", Files.readString(step2), "wizard-delivery.yaml");
        Assert.assertTrue(delivery.has("Address") && delivery.has("City"), delivery.elementNames().toString());
        Assert.assertEquals(delivery.url(), "/wizard.html", "the same url as step 1");
        String report = Files.readString(reports.resolve("crawl-report.md"));
        Assert.assertTrue(report.contains("another state of the page (\"Delivery\")"), report);

        com.accelerator.generator.NavGraph graph = com.accelerator.generator.NavGraph.read(reports.resolve("crawl-graph.json"));
        Assert.assertTrue(graph.links().stream().anyMatch(l -> l.from().equals("Wizard") && l.to().equals("Wizard Delivery")
                && l.how().equals("click")), "the click that shows step 2: " + graph.links());
    }

    @Test
    public void aCrawlWritesTheGraphAnHtmlReportFlowsAndCoverage() throws Exception {
        Path out = Files.createTempDirectory("graph");
        Path reports = Files.createTempDirectory("graph-reports");
        Assert.assertEquals(invoke("--url", "/home.html", "--name", "Home", "--crawl", "--max-pages", "2",
                "--out", out.toString(), "-Dhealing.store.update=false", "-Dsummary.dir=" + reports), 0);

        com.accelerator.generator.NavGraph graph = com.accelerator.generator.NavGraph.read(reports.resolve("crawl-graph.json"));
        Assert.assertEquals(graph.pages().stream().map(com.accelerator.generator.NavGraph.Node::name).toList(), List.of("Home", "Items"));
        Assert.assertEquals(graph.pages().get(0).file(), "home.yaml");
        Assert.assertEquals(graph.pages().get(0).screenshot(), "crawl-shots/home.png");
        Assert.assertTrue(Files.size(reports.resolve("crawl-shots/home.png")) > 1000, "a real screenshot");
        Assert.assertTrue(graph.links().contains(new com.accelerator.generator.NavGraph.Link("Home", "Items", "Items (new tab)", "link")),
                graph.links().toString());

        String html = Files.readString(reports.resolve("crawl-report.html"));
        Assert.assertTrue(html.contains("<img alt=\"Home\" src=\"crawl-shots/home.png\">"), html);
        Assert.assertTrue(html.contains("leads to: Items"), html);

        // flows: a scenario per page reached; coverage: which pages and elements the features use
        Path feature = out.resolve("features/navigation.feature");
        java.io.ByteArrayOutputStream console = new java.io.ByteArrayOutputStream();
        Assert.assertEquals(com.accelerator.generator.Flows.run(new String[]{"--graph", reports.resolve("crawl-graph.json").toString(),
                "--pages", out.toString(), "--out", feature.toString()}, new java.io.PrintStream(console, true)), 0, console.toString());
        String flows = Files.readString(feature);
        Assert.assertTrue(flows.contains("Scenario: Reach Items from Home\n    Given I am on the \"Home\" page\n    When I click \""), flows);
        Assert.assertTrue(flows.contains("Then I should be on the \"Items\" page"), flows);

        Path report = reports.resolve("coverage.md");
        Assert.assertEquals(com.accelerator.generator.Coverage.run(new String[]{"--pages", out.toString(), "--features",
                out.resolve("features").toString(), "--java", out.resolve("none").toString(), "--graph",
                reports.resolve("crawl-graph.json").toString(), "--out", report.toString()}, new java.io.PrintStream(console, true)), 0);
        String coverage = Files.readString(report);
        Assert.assertTrue(coverage.contains("| `home.yaml` | navigation.feature |"), coverage);
        Assert.assertTrue(coverage.contains("## Elements no test names"), coverage);
    }

    @Test
    public void diffReportsWhatChangedAndWritesNothing() throws Exception {
        Path out = Files.createTempDirectory("diff");
        Path reports = Files.createTempDirectory("diff-reports");
        // named start.yaml: --diff finds the file by its url, not by the page name
        Path file = out.resolve("start.yaml");
        String yaml = """
                schemaVersion: 2
                url: /home.html
                elements:
                  Items link: id=items-link
                  Gone button: id=nope
                  Moved link: [id=moved-away, id=items-link]
                """;
        Files.writeString(file, yaml);
        Assert.assertEquals(invoke("--url", "/home.html", "--name", "Home", "--diff", "--out", out.toString(),
                "-Dhealing.store.update=false", "-Dsummary.dir=" + reports), 1, "an element is missing");

        Assert.assertEquals(Files.readString(file), yaml, "--diff writes nothing");
        Assert.assertEquals(files(out), List.of("start.yaml"));
        String diff = Files.readString(reports.resolve("ui-diff.md"));
        Assert.assertTrue(diff.contains("- **missing:** Gone button (id=nope)"), diff);
        Assert.assertTrue(diff.contains("- **found by a fallback:** Moved link: id=moved-away finds nothing; id=items-link does"), diff);
        Assert.assertTrue(diff.contains("- **new:** "), "the page's other elements: " + diff);
        Assert.assertFalse(diff.contains("Items link"), "unchanged elements aren't listed: " + diff);
        Assert.assertTrue(Files.readString(reports.resolve("crawl-report.md")).contains("diff: 1 missing, 1 found by a fallback"));

        Assert.assertEquals(com.accelerator.generator.PageGenerator.execute(new String[]{"--url", "/home.html", "--diff",
                "--merge", "--out", out.toString()}), 2, "--diff with --merge is a usage error");
    }

    @Test
    public void aCrawlConfigLimitsWhereTheCrawlGoes() throws Exception {
        Path out = Files.createTempDirectory("configured");
        Path reports = Files.createTempDirectory("configured-reports");
        Path config = Files.createTempFile("crawl", ".yaml");
        Files.writeString(config, """
                start: /home.html
                maxPages: 5
                block: ["items"]
                """);
        Assert.assertEquals(invoke("--crawl", "--config", config.toString(), "--out", out.toString(),
                "-Dhealing.store.update=false", "-Dsummary.dir=" + reports), 0);
        Assert.assertTrue(files(out).contains("home.yaml"), "the start page from the config: " + files(out));
        Assert.assertFalse(files(out).contains("items.yaml"), "blocked: " + files(out));
        String report = Files.readString(reports.resolve("crawl-report.md"));
        Assert.assertTrue(report.contains("| `/items.html` | link on /home.html | blocked (" + config.getFileName() + ") |"), report);
    }

    private static List<String> files(Path dir) throws Exception {
        try (Stream<Path> s = Files.list(dir)) {
            return s.map(p -> p.getFileName().toString()).sorted().toList();
        }
    }

    @Test
    public void textThatShowsRecordDataIsNotUsedForNamesOrLocators() throws Exception {
        Path out = Files.createTempDirectory("person");
        int exit = (int) invoke("--url", "/person.html", "--name", "Person", "--out", out.toString(),
                "-Dhealing.store.update=false");
        Assert.assertEquals(exit, 0);
        String yaml = Files.readString(out.resolve("person.yaml"));
        Assert.assertTrue(yaml.contains("Page heading:"), "the h1 shows the person's name: " + yaml);
        Assert.assertFalse(yaml.contains("Dana Weiss"), "no record data in names or locators: " + yaml);
        Assert.assertTrue(yaml.contains("css=h1") || yaml.contains("css=main h1"), yaml);
        Assert.assertTrue(yaml.contains("Employment heading:") && yaml.contains("text=Employment"), "other headings keep their text: " + yaml);
        // record numbers and counts: named and found by the part that stays
        Assert.assertFalse(yaml.contains("CS-2026-00017") || yaml.contains("Open13"), yaml);
        Assert.assertTrue(yaml.contains("Case heading:") && yaml.contains("//h2[contains(normalize-space(), 'Case')]"), yaml);
        Assert.assertTrue(yaml.contains("Open heading:") && yaml.contains("//h3[contains(normalize-space(), 'Open')]"), yaml);
    }

    /** PageGenerator.run is package-private: call it the way generate-page.ps1 would, without System.exit. */
    private static Object invoke(String... args) throws Exception {
        var run = Class.forName("com.accelerator.generator.PageGenerator").getDeclaredMethod("run", String[].class);
        run.setAccessible(true);
        return run.invoke(null, (Object) args);
    }
}
