package com.accelerator.generator;

import com.accelerator.model.PageFileReader;
import com.accelerator.model.PageModel;
import org.testng.Assert;
import org.testng.annotations.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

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
}
