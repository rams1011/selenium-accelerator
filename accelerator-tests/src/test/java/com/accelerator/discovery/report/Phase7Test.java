package com.accelerator.discovery.report;

import com.accelerator.discovery.heal.HealApplier;
import com.accelerator.healing.HealingHistory;
import com.accelerator.healing.HealingReport;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.testng.Assert;
import org.testng.annotations.AfterMethod;
import org.testng.annotations.BeforeClass;
import org.testng.annotations.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/** Locator stability, the healing history and heal --pr, without a browser. */
public class Phase7Test {

    /** Where the suite keeps fingerprints (LocalSiteSetup): put back, or later tests write into the source tree. */
    private static String suiteStore;

    @BeforeClass
    public void rememberStore() {
        suiteStore = System.getProperty("healing.store");   // not at class load: that is before the suite sets it
    }

    private static void restoreStore() {
        if (suiteStore == null) {
            System.clearProperty("healing.store");
        } else {
            System.setProperty("healing.store", suiteStore);
        }
    }

    @AfterMethod(alwaysRun = true)
    public void clear() {
        restoreStore();
        System.clearProperty("healing.learn");
    }

    private static HealingReport.Event fingerprintHeal(String element, List<String> matched, List<String> compared) {
        return new HealingReport.Event("login", element, List.of("id=a1"), List.of("id=a1"), "text=Go", "fingerprint",
                0.8, "t", matched, compared);
    }

    @Test
    public void theHistoryLearnsWhichFingerprintPartsToTrust() {
        HealingHistory h = new HealingHistory();
        Assert.assertEquals(h.weights(), Map.of(), "nothing learned: the built-in weights");
        for (int i = 0; i < 4; i++) {
            h.learn(fingerprintHeal("Go", List.of("text", "label"), List.of("id", "text", "label")));
        }
        Map<String, Double> w = h.weights();
        Assert.assertTrue(w.get("id") < 0.5, "ids changed every time: " + w);
        Assert.assertTrue(w.get("text") > 1.5, "texts always matched: " + w);
        Assert.assertEquals(h.breaks("login", "Go"), 4);
        Assert.assertEquals(h.kindBreaks("id"), 4);

        System.setProperty("healing.learn", "false");
        Assert.assertEquals(h.weights(), Map.of());
    }

    @Test
    public void locatorKinds() {
        Assert.assertEquals(HealingHistory.kind("css=[data-testid=\"save\"]"), "test-id");
        Assert.assertEquals(HealingHistory.kind("button[data-qa=go]"), "test-id");
        Assert.assertEquals(HealingHistory.kind("id=save"), "id");
        Assert.assertEquals(HealingHistory.kind("button[type=submit]"), "css");
        Assert.assertEquals(HealingHistory.kind("//div[@id='x']"), "xpath");
        Assert.assertEquals(HealingHistory.kind("text=Save"), "text");
        Assert.assertEquals(HealingHistory.kind("partialLink=Sav"), "link");
    }

    @Test
    public void stabilityPutsTheFragileFirst() throws Exception {
        Path pages = Files.createTempDirectory("stability");
        Files.writeString(pages.resolve("login.yaml"), """
                schemaVersion: 2
                url: /login
                elements:
                  Username:
                    - css=[data-testid="user"]
                    - id=username
                  Password: id=password
                  Go: id=a1
                  Row: "xpath=/html/body/div[2]/table/tr[3]"
                  Menu: css=.css-1x2y3z9 > ul > li:nth-child(2)
                  Footer: text=Contact us
                """);
        HealingHistory h = new HealingHistory();
        h.learn(fingerprintHeal("Go", List.of(), List.of()));
        List<Stability.Score> scores = Stability.check(pages, h);
        Map<String, Integer> by = new java.util.HashMap<>();
        scores.forEach(s -> by.put(s.element(), s.score()));

        Assert.assertEquals((int) by.get("Username"), 100, "a test id with a fallback");
        Assert.assertEquals((int) by.get("Password"), 77, "an id without a fallback, and ids broke once here");
        Assert.assertEquals((int) by.get("Go"), 62, "an id that broke once (and ids broke once here): " + scores);
        Assert.assertEquals((int) by.get("Footer"), 50);
        Assert.assertTrue(by.get("Row") < 20 && by.get("Menu") == 0, scores.toString());
        Assert.assertEquals(scores.get(scores.size() - 1).element(), "Username", "weakest first");
        Assert.assertTrue(scores.stream().filter(s -> s.element().equals("Menu")).findFirst().orElseThrow().why()
                .containsAll(List.of("looks generated", "depends on position", "no fallback")), scores.toString());

        Path report = pages.resolve("stability.md");
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        Path historyFile = pages.resolve("history.json");
        h.write(historyFile);
        Assert.assertEquals(Stability.run(new String[]{"--pages", pages.toString(), "--history", historyFile.toString(),
                "--out", report.toString(), "--min", "40"}, new java.io.PrintStream(out, true)), 1, out.toString());
        Assert.assertTrue(out.toString().contains("2 element(s) below --min 40"), out.toString());
        Assert.assertTrue(Files.readString(report).contains("| 0 fragile | `login.yaml` | Menu |"), Files.readString(report));
    }

    // ------------------------------------------------------------------ heal --pr

    private static String git(Path dir, String... args) throws IOException, InterruptedException {
        List<String> cmd = new java.util.ArrayList<>(List.of("git"));
        cmd.addAll(List.of(args));
        Process p = new ProcessBuilder(cmd).directory(dir.toFile()).redirectErrorStream(true).start();
        String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        Assert.assertTrue(p.waitFor(60, TimeUnit.SECONDS));
        Assert.assertEquals(p.exitValue(), 0, String.join(" ", cmd) + ": " + out);
        return out;
    }

    @Test
    public void healPrCommitsTheHealsOnABranchAndLeavesTheCurrentOneAlone() throws Exception {
        Path repo = Files.createTempDirectory("heal-pr");
        git(repo, "init", "-q");
        git(repo, "config", "user.email", "tests@example.invalid");
        git(repo, "config", "user.name", "Accelerator tests");
        git(repo, "config", "commit.gpgsign", "false");
        Path pages = Files.createDirectories(repo.resolve("pages"));
        String page = "url: /login\nelements:\n  Go:\n    - id=a1\n    - text=Go\n";
        Files.writeString(pages.resolve("login.yaml"), page);
        Files.writeString(repo.resolve("notes.txt"), "mine\n");
        git(repo, "add", ".");
        git(repo, "commit", "-q", "-m", "start");
        String start = git(repo, "rev-parse", "--abbrev-ref", "HEAD").trim();

        Path report = Files.createTempFile("healing-report", ".json");
        new ObjectMapper().writeValue(report.toFile(), List.of(new HealingReport.Event("login", "Go",
                List.of("id=a1", "text=Go"), List.of("id=a1"), "text=Go", "fallback", 1.0, "t")));
        System.setProperty("healing.store", repo.resolve("fingerprints").toString());

        // the page files must be clean: other uncommitted work there would end up in the pull request
        Files.writeString(pages.resolve("login.yaml"), page + "  Extra: id=x\n");
        IllegalArgumentException dirty = Assert.expectThrows(IllegalArgumentException.class, () -> HealApplier.run(
                new String[]{"--heal", report.toString(), "--out", pages.toString(), "--pr"}));
        Assert.assertTrue(dirty.getMessage().contains("commit or stash these first"), dirty.getMessage());
        Files.writeString(pages.resolve("login.yaml"), page);

        Files.writeString(repo.resolve("notes.txt"), "mine, not committed\n");   // outside the page files: left alone
        Assert.assertEquals(HealApplier.run(new String[]{"--heal", report.toString(), "--out", pages.toString(), "--pr",
                "--branch", "heal/test"}), 0);

        Assert.assertEquals(git(repo, "rev-parse", "--abbrev-ref", "HEAD").trim(), start, "back where it started");
        // (git may check files out with Windows line ends)
        Assert.assertEquals(Files.readString(pages.resolve("login.yaml")).replace("\r", ""), page, "the heal is on the branch only");
        Assert.assertEquals(Files.readString(repo.resolve("notes.txt")).replace("\r", ""), "mine, not committed\n");
        String files = git(repo, "show", "--name-only", "--format=%s", "heal/test");
        Assert.assertTrue(files.startsWith("Heal 1 locator(s) that stopped working"), files);
        Assert.assertTrue(files.contains("pages/login.yaml") && files.contains("fingerprints/healing-history.json")
                && !files.contains("notes.txt"), files);
        Assert.assertTrue(git(repo, "show", "heal/test:pages/login.yaml").contains("  Go: text=Go"),
                "the fallback is now the primary");
    }
}
