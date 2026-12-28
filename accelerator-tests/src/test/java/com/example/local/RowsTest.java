package com.example.local;

import com.accelerator.model.PageFileReader;
import com.accelerator.model.PageModel;
import org.testng.Assert;
import org.testng.annotations.BeforeClass;
import org.testng.annotations.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** Rows, cards and list items become one element per control (the pages in site/rows). */
@Test(singleThreaded = true)
public class RowsTest {

    private Path out;
    private String printed;

    @BeforeClass
    public void scan() throws Exception {
        Path dir = Files.createTempDirectory("rows");
        out = dir.resolve("pages");
        java.io.PrintStream was = System.out;
        var buffer = new java.io.ByteArrayOutputStream();
        System.setOut(new java.io.PrintStream(buffer, true, java.nio.charset.StandardCharsets.UTF_8));
        try {
            run(dir, false);
        } finally {
            System.setOut(was);
            printed = buffer.toString(java.nio.charset.StandardCharsets.UTF_8);
            was.print(printed);
        }
    }

    private void run(Path dir, boolean merge) throws Exception {
        Path urls = dir.resolve("urls.txt");
        Files.write(urls, List.of("/rows/table.html", "/rows/div-table.html", "/rows/mui-like.html", "/rows/virtual.html",
                "/rows/cards.html", "/rows/list.html", "/rows/kanban.html", "/rows/hover.html", "/rows/same-names.html",
                "/rows/no-text.html", "/rows/one-row.html", "/rows/empty.html", "/rows/landing.html", "/rows/permissions.html",
                "/rows/dashboard.html", "/rows/settings-form.html", "/rows/employees.html",
                "/rows/wrapped-cards.html", "/rows/unaligned.html", "/rows/requests.html", "/rows/approvals.html",
                "/rows/clickable-cards.html"));
        var args = new java.util.ArrayList<>(List.of("--urls", urls.toString(), "--out", out.toString(), "--no-shots",
                "-Dhealing.store.update=false"));
        if (merge) {
            args.add("--merge");
        }
        var run = Class.forName("com.accelerator.generator.PageGenerator").getDeclaredMethod("run", String[].class);
        run.setAccessible(true);
        Assert.assertEquals(run.invoke(null, (Object) args.toArray(new String[0])), 0);
    }

    private PageModel page(String name) throws Exception {
        return PageFileReader.read(name, Files.readString(out.resolve("rows-" + name + ".yaml")), name);
    }

    private void has(String page, String placeholder, String... names) throws Exception {
        PageModel p = page(page);
        for (String n : names) {
            Assert.assertTrue(p.elementNames().contains(n), n + " in " + p.elementNames());
            Assert.assertTrue(p.locators(n).get(0).contains("${" + placeholder + "}"), n + ": " + p.locators(n));
        }
        Assert.assertTrue(p.elementNames().stream().noneMatch(n -> n.matches("(Button|Checkbox|Link)( \\d+)?")), p.elementNames().toString());
    }

    @Test
    public void tablesAndGrids() throws Exception {
        has("table", "name", "Select row checkbox", "Status row link", "Seats row", "Edit row button", "Delete row button");
        has("div-table", "name", "Select row checkbox", "Edit row button", "Delete row button");
        Assert.assertTrue(page("div-table").elementNames().containsAll(List.of("Select all checkbox", "Employment Status table")));
        has("mui-like", "email", "Edit row button", "Delete row button");
        has("virtual", "order", "Open row button");
        has("same-names", "name", "Edit row button");
        has("same-names", "department", "Edit row button");
        has("no-text", "index", "Take row button");
    }

    @Test
    public void rowsWithDetailRowsBetweenThemAndNoTextOfTheirOwn() throws Exception {
        has("requests", "id", "View request row link");
        Assert.assertEquals(page("requests").locators("View request row link").get(0), "xpath=//*[@id='requests']//tr"
                + "[.//a[@href='/requests/view?id=${id}']]//a[normalize-space()='View request']");
        Assert.assertEquals(page("requests").elementNames().stream().filter(n -> n.contains("View request")).count(), 1L);
        has("approvals", "index", "Approve row button");
        Assert.assertTrue(page("approvals").locators("Approve row button").get(0).contains("[count(td|th)=3])[${index}]"),
                "the detail rows aren't counted: " + page("approvals").locators("Approve row button"));
    }

    @Test
    public void everyRowOfALongTable() throws Exception {
        // OrangeHRM's employee list: 50 rows, more than generator.rows.max, and the user's own row wraps its
        // checkbox differently; ids repeat, so the row's number finds it
        PageModel p = page("employees");
        for (String n : List.of("Select row checkbox", "Edit row button", "Delete row button")) {
            Assert.assertTrue(p.locators(n).get(0).contains("${index}"), n + ": " + p.locators(n));
        }
        Assert.assertTrue(p.elementNames().contains("Select all checkbox"), p.elementNames().toString());
        Assert.assertTrue(p.elementNames().stream().noneMatch(n -> n.matches("Checkbox( \\d+)?")), p.elementNames().toString());
        Assert.assertTrue(p.elementNames().stream().noneMatch(n -> n.matches("Button \\d{2,}")), p.elementNames().toString());
    }

    @Test
    public void aControlWrappedDifferentlyInOneCard() throws Exception {
        has("wrapped-cards", "row", "Select row checkbox", "Open row link");
    }

    @Test
    public void controlsNoLocatorLinesUpAreKeptAndReported() throws Exception {
        PageModel p = page("unaligned");
        // counted, not named: tidy-rows below keeps entries whose names are quoted in this file
        Assert.assertEquals(p.elementNames().stream().filter(n -> n.matches("Checkbox( \\d)?")).count(), 3L, p.elementNames().toString());
        Assert.assertTrue(p.locators("Open row link").get(0).contains("${row}"), p.locators("Open row link").toString());
        Assert.assertTrue(printed.contains("rows: 'Select row checkbox' in Regions: no locator finds it in every row, "
                + "so its 2 controls are written one per row (rows 1, 2)"), printed);
        Assert.assertFalse(printed.contains("rows: 'Select row checkbox' in Projects"), "the wrapped card lines up");
    }

    @Test
    public void cardsAndLists() throws Exception {
        has("cards", "row", "Open row link", "More row button");
        has("list", "row", "Row link");
        has("kanban", "row", "Open To do row button", "Open Doing row button", "Open Done row button");
        has("permissions", "row", "Approve row button", "View row button");
        Assert.assertEquals(page("permissions").locators("Escalate button").get(0), "text=Escalate", "in one row only: as before");
    }

    @Test
    public void cardsThatAreOneButtonOrLink() throws Exception {
        has("clickable-cards", "ticket", "Ticket button");
        has("clickable-cards", "productCard", "Product card link");
        has("clickable-cards", "card", "Card link");
        PageModel p = page("clickable-cards");
        Assert.assertEquals(p.locators("Ticket button"), List.of("xpath=//*[@id='lanes']//button[contains(@class, 'ticket')]"
                + "[.//span[normalize-space()='${ticket}']]"), "one for the whole board, by the title in three pieces of text");
        Assert.assertTrue(p.elementNames().containsAll(List.of("Unread button", "Archived button")), "tabs with a count: " + p.elementNames());
    }

    @Test
    public void whatOnlyLooksRepeatedStaysSingle() throws Exception {
        Assert.assertTrue(page("landing").elementNames().containsAll(
                List.of("First name", "Last name", "Phone", "Street", "Town", "News checkbox", "Offers checkbox", "Save button", "Undo button")));
        Assert.assertTrue(page("list").elementNames().containsAll(List.of("About link", "Contact link", "Jobs link")));
        // a different icon in every tile, and sections of one form: each control stays its own element
        Assert.assertTrue(page("dashboard").elementNames().containsAll(List.of("Assign Leave button", "Leave List button",
                "Timesheets button", "Apply Leave button")), page("dashboard").elementNames().toString());
        Assert.assertFalse(page("dashboard").elementNames().contains("Row button"), page("dashboard").elementNames().toString());
        List<String> rows = page("dashboard").elementNames().stream().filter(n -> n.contains(" row ")).toList();
        Assert.assertEquals(rows, List.of("Delete row button"), "only the files share an icon, named by the button's class");
        Assert.assertTrue(page("dashboard").locators(rows.get(0)).get(0).contains("${row}"), rows.toString());
        for (String p : List.of("empty", "hover", "settings-form")) {
            Assert.assertFalse(Files.readString(out.resolve("rows-" + p + ".yaml")).contains("${"), p);
        }
    }

    /** Enough in a table whose header names the key; one item of a list says nothing about the others. */
    @Test
    public void oneRow() throws Exception {
        has("one-row", "name", "Delete row button");
        // not by its name: tidy-rows below keeps entries whose names are quoted in this file
        Assert.assertTrue(Files.readString(out.resolve("rows-one-row.yaml")).contains("- text=Edit"), "the list's button, as before");
    }

    @Test(dependsOnMethods = {"tablesAndGrids", "everyRowOfALongTable", "aControlWrappedDifferentlyInOneCard",
            "controlsNoLocatorLinesUpAreKeptAndReported", "cardsAndLists", "whatOnlyLooksRepeatedStaysSingle"})
    public void aRescanAddsNothing() throws Exception {
        String before = Files.readString(out.resolve("rows-table.yaml")) + Files.readString(out.resolve("rows-kanban.yaml"));
        run(Files.createTempDirectory("rows-again"), true);
        Assert.assertEquals(Files.readString(out.resolve("rows-table.yaml")) + Files.readString(out.resolve("rows-kanban.yaml")), before);
    }

    private static String cli(String... args) throws Exception {
        java.io.PrintStream console = System.out;
        var bytes = new java.io.ByteArrayOutputStream();
        System.setOut(new java.io.PrintStream(bytes, true, java.nio.charset.StandardCharsets.UTF_8));
        try {
            var run = Class.forName("com.accelerator.generator.PageGenerator").getDeclaredMethod("run", String[].class);
            run.setAccessible(true);
            Assert.assertEquals(run.invoke(null, (Object) args), 0, bytes.toString(java.nio.charset.StandardCharsets.UTF_8));
        } finally {
            System.setOut(console);
        }
        return bytes.toString(java.nio.charset.StandardCharsets.UTF_8);
    }

    @Test(dependsOnMethods = "aRescanAddsNothing")
    public void buttonsShownOnHoverAreFoundWithTheSetting() throws Exception {
        Path dir = Files.createTempDirectory("rows-hover");
        try {
            cli("--url", "/rows/hover.html", "--name", "Files", "--out", dir.toString(), "-Dgenerator.rows.hover=true",
                    "-Dhealing.store.update=false");
        } finally {
            System.clearProperty("generator.rows.hover");
        }
        String yaml = Files.readString(dir.resolve("files.yaml"));
        Assert.assertTrue(yaml.contains("Rename row button:") && yaml.contains("${row}"), yaml);
    }

    @Test(dependsOnMethods = "aRescanAddsNothing")
    public void entriesWrittenPerRowAreTidied() throws Exception {
        Path dir = Files.createTempDirectory("rows-tidy");
        Path file = dir.resolve("statuses.yaml");
        try {
            cli("--url", "/rows/div-table.html", "--name", "Statuses", "--out", dir.toString(), "-Dgenerator.rows=false",
                    "-Dhealing.store.update=false");
        } finally {
            System.clearProperty("generator.rows");
        }
        String old = Files.readString(file);
        Assert.assertTrue(old.contains("Edit button 4:") && !old.contains("${"), "as before the rows: " + old);

        // --url is where to sign in: the file's own page is opened after it
        String dry = cli("--tidy-rows", file.toString(), "--dry-run", "--url", "/rows/cards.html");
        Assert.assertTrue(dry.contains("12 entries would be replaced"), dry);
        Assert.assertEquals(Files.readString(file), old, "--dry-run writes nothing");

        String diff = cli("--diff", "--url", "/rows/div-table.html", "--name", "Statuses", "--out", dir.toString(), "--no-shots");
        Assert.assertTrue(diff.contains("12 entries in statuses.yaml look like rows of 'Employment Status'"), diff);

        Assert.assertFalse(diff.contains("new: Select all"), "the file has it as Checkbox: " + diff);

        String done = cli("--tidy-rows", "statuses.yaml", "--out", dir.toString());
        Assert.assertTrue(done.contains("12 entries replaced"), done);
        PageModel page = PageFileReader.read("Statuses", Files.readString(file), "statuses.yaml");
        Assert.assertTrue(page.elementNames().containsAll(List.of("Select row checkbox", "Delete row button", "Edit row button", "Add button")),
                page.elementNames().toString());
        Assert.assertTrue(page.elementNames().stream().noneMatch(n -> n.matches("(Edit|Delete) button( \\d+)?|Checkbox \\d+")), page.elementNames().toString());
        Assert.assertTrue(page.elementNames().contains("Checkbox"), "the header's select-all stays: " + page.elementNames());

        Assert.assertTrue(cli("--tidy-rows", file.toString()).contains("nothing to tidy"));
    }

    @Test(dependsOnMethods = "aRescanAddsNothing")
    public void aWatchedClickInARowKeepsTheRowsValue() throws Exception {
        Path dir = Files.createTempDirectory("rows-watch");
        String reports = System.getProperty("summary.dir");
        System.setProperty("summary.dir", dir.toString());
        com.accelerator.driver.DriverManager.start();
        try {
            var d = com.accelerator.driver.DriverManager.getDriver();
            d.get(com.accelerator.config.ConfigManager.baseUrl() + "/rows/cards.html");
            com.accelerator.core.Waits.pageReady();
            var w = com.accelerator.generator.Watcher.start(d, "--url", "/rows/cards.html", "--name", "Projects", "--out",
                    dir.resolve("pages").toString(), "--no-shots", "-Dhealing.store.update=false");
            w.step();
            d.findElement(org.openqa.selenium.By.xpath("//div[@class='card'][2]//a")).click();
            w.step();
            w.finish();
            var link = com.accelerator.generator.NavGraph.read(dir.resolve("crawl-graph.json")).links().stream()
                    .filter(l -> "click".equals(l.how())).findFirst().orElseThrow();
            Assert.assertEquals(link.label(), "Open row link");
            Assert.assertEquals(link.values(), java.util.Map.of("row", "Gemini"));
            Assert.assertTrue(link.locators().get(0).contains("${row}"), link.toString());
        } finally {
            com.accelerator.driver.DriverManager.quit();
            if (reports == null) {
                System.clearProperty("summary.dir");
            } else {
                System.setProperty("summary.dir", reports);
            }
        }
    }

    /** A window made narrower while signing in is made wide again before the scan (--interactive). */
    @Test
    public void theWindowIsWideAgainAfterEnter() throws Exception {
        java.io.InputStream console = System.in;
        com.accelerator.driver.DriverManager.start();
        try {
            var d = com.accelerator.driver.DriverManager.getDriver();
            System.setIn(new java.io.ByteArrayInputStream("\n".getBytes(java.nio.charset.StandardCharsets.UTF_8)));
            var parse = Class.forName("com.accelerator.generator.Options").getDeclaredMethod("parse", String[].class);
            parse.setAccessible(true);
            Object options = parse.invoke(null, (Object) new String[]{"--url", "/rows/table.html", "--name", "Contracts", "--interactive"});
            var open = Class.forName("com.accelerator.generator.StartPage").getDeclaredMethod("open",
                    org.openqa.selenium.WebDriver.class, options.getClass(), String.class);
            open.setAccessible(true);
            d.manage().window().setSize(new org.openqa.selenium.Dimension(560, 700));   // snapped beside the terminal
            open.invoke(null, d, options, null);
            Assert.assertTrue(d.manage().window().getSize().getWidth() >= 1200, "wide again: " + d.manage().window().getSize());
            Assert.assertFalse(com.accelerator.driver.DriverFactory.sizeWindow(d), "already wide: nothing to do");
        } finally {
            System.setIn(console);
            com.accelerator.driver.DriverManager.quit();
        }
    }
}
