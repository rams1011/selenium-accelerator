package com.accelerator.generator;

import com.accelerator.model.PageFileReader;
import com.accelerator.model.PageModel;
import org.testng.Assert;
import org.testng.annotations.Test;

import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

/** The navigation graph's file, the flows made from it and coverage, without a browser. */
public class FlowsAndCoverageTest {

    private static final NavGraph GRAPH = new NavGraph("http://localhost:8080", "2026-12-06 20:00",
            List.of(new NavGraph.Node("Home", "http://localhost:8080/home", "home.yaml", "written: 3 element(s)", null),
                    new NavGraph.Node("Trips", "http://localhost:8080/trips", "trips.yaml", "written", null),
                    new NavGraph.Node("Trip", "http://localhost:8080/trips/17", "trip.yaml", "written", null),
                    new NavGraph.Node("Help", "http://localhost:8080/help", "", "skipped", null),
                    new NavGraph.Node("Profile", "http://localhost:8080/profile", "profile.yaml", "written", null)),
            List.of(new NavGraph.Link("Home", "Trips", "Trips", "link"),
                    new NavGraph.Link("Trips", "Trip", "Open", "click"),
                    new NavGraph.Link("Home", "Trip", null, "visit"),
                    new NavGraph.Link("Home", "Help", "Help", "link"),
                    new NavGraph.Link("Home", "Profile", "My profile", "link")));

    private static Path pages() throws Exception {
        Path dir = Files.createTempDirectory("pages");
        Files.writeString(dir.resolve("home.yaml"), """
                schemaVersion: 2
                url: /home
                elements:
                  Trips link: link=Trips
                  Profile menu: text=My profile
                  Logo: id=logo
                """);
        Files.writeString(dir.resolve("trips.yaml"), "schemaVersion: 2\nurl: /trips\nelements:\n  Search: id=q\n");
        Files.writeString(dir.resolve("trip.yaml"), "schemaVersion: 2\nurl: /trips/{id}\nelements:\n  Title: tag=h1\n");
        Files.writeString(dir.resolve("profile.yaml"), "schemaVersion: 2\nurl: /profile\nelements:\n  Name: id=name\n");
        return dir;
    }

    @Test
    public void theGraphReadsBackAsWritten() throws Exception {
        Path file = Files.createTempDirectory("graph").resolve("crawl-graph.json");
        GRAPH.write(file);
        Assert.assertEquals(NavGraph.read(file), GRAPH);
        Assert.assertEquals(GRAPH.out().get("Home").size(), 4);
        Assert.assertTrue(Assert.expectThrows(java.io.IOException.class, () -> NavGraph.read(file.resolveSibling("none.json")))
                .getMessage().contains("run a crawl"));
    }

    @Test
    public void flowsTakeTheShortestClickableWay() throws Exception {
        String feature = Flows.feature(GRAPH, pages(), Path.of("target/crawl-graph.json"));
        Assert.assertEquals(feature.lines().filter(l -> l.trim().startsWith("Scenario:")).toList(), List.of(
                "  Scenario: Reach Trips from Home", "  Scenario: Reach Profile from Home", "  Scenario: Reach Trip from Home"),
                "breadth first; not Help (no page file); Trip by clicks, not the visit: " + feature);
        Assert.assertTrue(feature.contains("""
                  Scenario: Reach Trip from Home
                    Given I am on the "Home" page
                    When I click "Trips link"
                    Then I should be on the "Trips" page
                    When I click "text=Open"
                    Then I should be on the "Trip" page
                """), feature);
        Assert.assertTrue(feature.contains("When I click \"Profile menu\""), "by its text= locator: " + feature);
    }

    @Test
    public void aLinkIsMatchedToAnElementOrBecomesAnInlineLocator() throws Exception {
        PageModel home = PageFileReader.read("Home", Files.readString(pages().resolve("home.yaml")), "home.yaml");
        Assert.assertEquals(Flows.element(home, new NavGraph.Link("Home", "X", "trips", "link")), "Trips link");
        Assert.assertEquals(Flows.element(home, new NavGraph.Link("Home", "X", "Logo", "click")), "Logo");
        Assert.assertEquals(Flows.element(home, new NavGraph.Link("Home", "X", "Pricing", "link")), "link=Pricing");
        Assert.assertEquals(Flows.element(home, new NavGraph.Link("Home", "X", "Pricing", "click")), "text=Pricing");
    }

    @Test
    public void flowsWithoutAWayWriteNothing() throws Exception {
        NavGraph lonely = new NavGraph("s", "t", List.of(GRAPH.pages().get(0)), List.of());
        Assert.assertNull(Flows.feature(lonely, pages(), Path.of("g.json")));
    }

    @Test
    public void coverageCountsPagesAndElementsTheTestsName() throws Exception {
        Path pages = pages();
        Path features = Files.createTempDirectory("features");
        Files.writeString(features.resolve("trips.feature"), """
                Feature: Trips
                  Scenario: Search
                    Given I am on the "Home" page
                    When I click "Trips link"
                    Then I should be on the "Trips" page
                    When I enter "Pune" into "Search"
                """);
        Path java = Files.createTempDirectory("java");
        Files.writeString(java.resolve("ProfilePage.java"), """
                class ProfilePage extends BasePage {
                    protected String pageFile() { return "Profile"; }
                }
                """);
        Coverage.Result r = Coverage.check(pages, features, java, GRAPH);
        Coverage.PageUse home = r.pages().stream().filter(p -> p.page().equals("home")).findFirst().orElseThrow();
        Assert.assertEquals(home.features(), List.of("trips.feature"));
        Assert.assertEquals(home.unused(), List.of("Profile menu", "Logo"));
        Coverage.PageUse profile = r.pages().stream().filter(p -> p.page().equals("profile")).findFirst().orElseThrow();
        Assert.assertEquals(profile.javaFiles(), List.of("ProfilePage.java"));
        Assert.assertEquals(profile.unused(), List.of("Name"));
        Assert.assertFalse(r.pages().stream().filter(p -> p.page().equals("trip")).findFirst().orElseThrow().used());
        Assert.assertEquals(r.usedPages(), 3);
        Assert.assertEquals(r.notInFiles(), List.of("Help (/help)"));

        String md = Coverage.markdown(r);
        Assert.assertTrue(md.contains("| `trip.yaml` | **none** |  | 0 of 1 |"), md);
        Assert.assertTrue(md.contains("- `home.yaml`: Logo, Profile menu"), md);
    }

    // ------------------------------------------------------------------ after a --watch: clicks with locators

    /** A watched app: signed in on Login, then clicks between pages (locators as the watch recorded them). */
    private static final NavGraph WATCHED = new NavGraph("http://localhost:8080", "2026-12-08 10:00",
            List.of(new NavGraph.Node("Login", "http://localhost:8080/", "login.yaml", "written", null),
                    new NavGraph.Node("Trips", "http://localhost:8080/trips", "trips.yaml", "written", null),
                    new NavGraph.Node("Trips New", "http://localhost:8080/trips/new", "trips-new.yaml", "written", null),
                    new NavGraph.Node("Approvals", "http://localhost:8080/approvals", "approvals.yaml", "written", null),
                    new NavGraph.Node("Claims", "http://localhost:8080/claims", "claims.yaml", "written", null),
                    new NavGraph.Node("Profile", "http://localhost:8080/profile", "profile.yaml", "written", null),
                    new NavGraph.Node("Executive", "http://localhost:8080/executive", "executive.yaml", "written", null)),
            List.of(new NavGraph.Link("Trips", "Trips New", "New request", "click", List.of("css=a.new-request")),
                    new NavGraph.Link("Trips", "Approvals", "Inbox", "click", List.of("css=nav a.inbox")),
                    new NavGraph.Link("Trips New", "Claims", "Steps", "click", List.of("css=h2.steps")),
                    new NavGraph.Link("Approvals", "Profile", "Me", "click", List.of("css=#me", "xpath=//a[.='Me']")),
                    new NavGraph.Link("Trips", "Executive", null, "visit")));

    private static Path watchedPages() throws Exception {
        Path dir = Files.createTempDirectory("watched");
        Files.writeString(dir.resolve("login.yaml"), """
                schemaVersion: 2
                url: /
                elements:
                  Email: id=email
                  Password: css=input[type='password']
                  Sign in button: css=button[type='submit']
                """);
        Files.writeString(dir.resolve("trips.yaml"), """
                schemaVersion: 2
                url: /trips
                elements:
                  My trips heading: tag=h1
                  New request link:
                    - link=New request
                    - css=a.new-request
                """);
        Files.writeString(dir.resolve("trips-new.yaml"), "schemaVersion: 2\nurl: /trips/new\nelements:\n  Steps heading: css=h2.steps\n");
        Files.writeString(dir.resolve("approvals.yaml"), "schemaVersion: 2\nurl: /approvals\nelements:\n  Inbox heading: tag=h1\n");
        Files.writeString(dir.resolve("claims.yaml"), "schemaVersion: 2\nurl: /claims\nelements:\n  Claims heading: tag=h1\n");
        Files.writeString(dir.resolve("profile.yaml"), "schemaVersion: 2\nurl: /profile\nelements:\n  Name: id=name\n");
        Files.writeString(dir.resolve("executive.yaml"), "schemaVersion: 2\nurl: /executive\nelements:\n  Period dropdown: id=period\n");
        Files.writeString(dir.resolve("common.yaml"), "schemaVersion: 2\nelements:\n  Inbox link: css=nav a.inbox\n");
        return dir;
    }

    @Test
    public void aWatchedClickIsMatchedByItsLocatorsInThePageOrCommon() throws Exception {
        Path pages = watchedPages();
        PageModel trips = PageFileReader.read("Trips", Files.readString(pages.resolve("trips.yaml")), "trips.yaml");
        PageModel common = PageFileReader.read("Common", Files.readString(pages.resolve("common.yaml")), "common.yaml");
        Assert.assertEquals(Flows.target(trips, common, WATCHED.links().get(0)), new Flows.Target("New request link", false, null),
                "by its second locator, not its label");
        Assert.assertEquals(Flows.target(trips, common, WATCHED.links().get(1)), new Flows.Target("Inbox link", true, null));
        Assert.assertEquals(Flows.target(trips, common, WATCHED.links().get(3)).inline(), List.of("css=#me", "xpath=//a[.='Me']"),
                "nowhere in the files: the recorded locators");

        String feature = Flows.feature(WATCHED, pages, Path.of("target/crawl-graph.json"));
        Assert.assertTrue(feature.startsWith("Feature: Navigation from Trips"), "not from the sign-in page: " + feature);
        Assert.assertTrue(feature.contains("When I click \"Inbox link\""), feature);
        Assert.assertFalse(feature.contains("Executive"), "a visit is no way: " + feature);

        Path file = Files.createTempDirectory("graph").resolve("crawl-graph.json");
        WATCHED.write(file);
        Assert.assertEquals(NavGraph.read(file), WATCHED, "locators read back");
        GRAPH.write(file);
        Assert.assertFalse(Files.readString(file).contains("locators"), "links without locators are written as before");
    }

    @Test
    public void flowsTestWritesACompilableNavigationTestOverThePageObjects() throws Exception {
        Path pages = watchedPages();
        Path out = Files.createTempDirectory("navtest");
        Path java = out.resolve("java");
        Assert.assertEquals(CodeGenerator.run(new String[]{"--code", pages.toString(), "--package", "gen.pages",
                "--java-out", java.toString()}), 0);
        Path graph = out.resolve("crawl-graph.json");
        WATCHED.write(graph);
        ByteArrayOutputStream console = new ByteArrayOutputStream();
        PrintStream print = new PrintStream(console, true, StandardCharsets.UTF_8);
        String[] args = {"--test", "--graph", graph.toString(), "--pages", pages.toString(), "--java-out", java.toString()};
        Assert.assertEquals(Flows.run(args, print), 0, console.toString(StandardCharsets.UTF_8));

        String test = Files.readString(java.resolve("gen/tests/NavigationTest.java"));
        Assert.assertTrue(test.contains("package gen.tests;") && test.contains("import gen.pages.TripsPage;"), "the page package is found: " + test);
        Assert.assertTrue(test.contains("public class NavigationTest extends SignedInTest"), "login.yaml has a password field: " + test);
        Assert.assertTrue(test.contains("""
                    public void reachTripsNew() {
                        TripsPage trips = new TripsPage().open();
                        trips.clickNewRequest();
                        TripsNewPage tripsNew = new TripsNewPage().whenLoaded();
                """), test);
        Assert.assertTrue(test.contains("new CommonPage().clickInbox();   // in pages/common.yaml"), test);
        Assert.assertTrue(test.contains("ObjectRepository.element(\"Trips New\", \"Steps heading\", Map.of()).click();"),
                "an element without a click method: " + test);
        Assert.assertTrue(test.contains("ObjectRepository.toElement(\"css=#me\", List.of(\"css=#me\", \"xpath=//a[.='Me']\")).click();"),
                "an element in no page file: " + test);
        Assert.assertTrue(test.contains("// Not reached by a click during the run (a typed address, the back button or a redirect): Executive"), test);
        Assert.assertEquals(test.lines().filter(l -> l.trim().startsWith("@Test")).count(), 4, test);
        Assert.assertFalse(test.contains("reachLogin"), "the sign-in page is no destination: " + test);

        List<Path> sources;
        try (Stream<Path> s = Files.walk(java)) {
            sources = s.filter(p -> p.toString().endsWith(".java")).toList();
        }
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        List<String> javac = new ArrayList<>(List.of("-d", out.resolve("classes").toString(), "-cp", System.getProperty("java.class.path")));
        sources.forEach(p -> javac.add(p.toString()));
        ByteArrayOutputStream errors = new ByteArrayOutputStream();
        Assert.assertEquals(compiler.run(null, null, errors, javac.toArray(String[]::new)), 0, "it compiles:\n" + errors + "\n" + test);

        Files.writeString(java.resolve("gen/tests/NavigationTest.java"), "// mine");
        Assert.assertEquals(Flows.run(args, print), 0);
        Assert.assertEquals(Files.readString(java.resolve("gen/tests/NavigationTest.java")), "// mine", "written once");
        Assert.assertTrue(console.toString(StandardCharsets.UTF_8).contains("exists, kept"), console.toString(StandardCharsets.UTF_8));
    }

    @Test
    public void flowsTestNeedsThePageObjects() throws Exception {
        Path pages = watchedPages();
        Path out = Files.createTempDirectory("navtest");
        Path graph = out.resolve("crawl-graph.json");
        WATCHED.write(graph);
        ByteArrayOutputStream console = new ByteArrayOutputStream();
        int exit = Flows.run(new String[]{"--test", "--graph", graph.toString(), "--pages", pages.toString(),
                "--java-out", out.resolve("java").toString()}, new PrintStream(console, true, StandardCharsets.UTF_8));
        Assert.assertEquals(exit, 1);
        Assert.assertTrue(console.toString(StandardCharsets.UTF_8).contains("run codegen first"), console.toString(StandardCharsets.UTF_8));
    }

    @Test
    public void aClickInARowPassesTheRowsValue() throws Exception {
        Path pages = Files.createTempDirectory("row-click");
        String row = "xpath=//tr[.//td[normalize-space()='${name}']]//button[normalize-space()='Edit']";
        Files.writeString(pages.resolve("staff.yaml"), "schemaVersion: 2\nurl: /staff\nelements:\n  Edit row button: \"" + row + "\"\n");
        Files.writeString(pages.resolve("person.yaml"), "schemaVersion: 2\nurl: /person\nelements:\n  Name: id=name\n");
        NavGraph graph = new NavGraph("http://localhost", "2026-12-20 10:00",
                List.of(new NavGraph.Node("Staff", "http://localhost/staff", "staff.yaml", "written", null),
                        new NavGraph.Node("Person", "http://localhost/person", "person.yaml", "written", null)),
                List.of(new NavGraph.Link("Staff", "Person", "Edit row button", "click", List.of(row), java.util.Map.of("name", "Ann Lee"))));
        Path file = pages.resolve("graph.json");
        graph.write(file);
        Assert.assertEquals(NavGraph.read(file), graph, "the value is read back");

        String feature = Flows.feature(graph, pages, file);
        Assert.assertTrue(feature.contains("When I set the variable \"name\" to \"Ann Lee\"\n    And I click \"Edit row button\""), feature);

        Path java = pages.resolve("java");
        Assert.assertEquals(CodeGenerator.run(new String[]{"--code", pages.toString(), "--package", "gen.pages", "--java-out", java.toString()}), 0);
        Assert.assertEquals(Flows.run(new String[]{"--test", "--graph", file.toString(), "--pages", pages.toString(), "--java-out",
                java.toString(), "--package", "gen.pages"}, System.out), 0);
        try (var f = Files.walk(java)) {
            Path test = f.filter(p -> p.toString().contains("tests") && p.toString().endsWith(".java")).findFirst().orElseThrow();
            Assert.assertTrue(Files.readString(test).contains(".clickEditRow(\"Ann Lee\");"), Files.readString(test));
        }
    }

    @Test
    public void tidyKeepsAnEntryATestUses() {
        var sources = java.util.Map.of(Path.of("StaffTest.java"), "new StaffPage().open().clickButton2();",
                Path.of("other.feature"), "Given I am on the \"Other\" page\n When I click \"Button 3\"");
        Assert.assertEquals(TidyRows.usedIn("Button 2", "staff", sources), "StaffTest.java");
        Assert.assertNull(TidyRows.usedIn("Button 3", "staff", sources), "another page's button");
        Assert.assertEquals(TidyRows.usedIn("Button 3", "other", sources), "other.feature");
    }
}
