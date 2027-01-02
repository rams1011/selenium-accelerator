package com.accelerator.discovery.heal;

import com.accelerator.healing.HealingReport;
import org.testng.Assert;
import org.testng.annotations.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

public class HealApplierTest {

    private static final String PAGE = """
            # My login page
            url: /login
            elements:
              Username: id=username
              Login button:
                - css=button.login
                - text=Log in
              "Order: total": css=.total   # REVIEW
              Order row: "xpath=//tr[td='${orderId}']"
              Footer: id=footer
            """;

    @Test
    public void healedLocatorsBecomePrimaryAndTheRestOfTheFileStays() throws Exception {
        Path dir = Files.createTempDirectory("pages");
        Files.writeString(dir.resolve("login.yaml"), PAGE);
        List<HealingReport.Event> events = List.of(
                new HealingReport.Event("login", "Login button", List.of("css=button.login", "text=Log in"),
                        List.of("css=button.login"), "text=Log in", "fallback", 1.0, "t1"),
                new HealingReport.Event("login", "Order: total", List.of("css=.total"), List.of("css=.total"),
                        "css=[data-testid=\"total\"]", "fingerprint", 0.82, "t2"),
                new HealingReport.Event("login", "Order row", List.of("xpath=//tr[td='${orderId}']"),
                        List.of("xpath=//tr[td='${orderId}']"), "text=A-1", "fingerprint", 0.9, "t3"),
                new HealingReport.Event(null, "Inline", List.of("id=x"), List.of("id=x"), "id=y", "fingerprint", 0.9, "t4"));

        List<HealApplier.Change> changes = HealApplier.apply(events, dir, false);
        String yaml = Files.readString(dir.resolve("login.yaml"));

        Assert.assertTrue(yaml.startsWith("# My login page\nurl: /login\n"), yaml);
        Assert.assertTrue(yaml.contains("  # Healed ") && yaml.contains("(fallback): css=button.login stopped matching\n"
                + "  Login button: text=Log in\n"), yaml);
        Assert.assertTrue(yaml.contains("(fingerprint, score 0.82): css=.total stopped matching\n"
                + "  \"Order: total\": css=[data-testid=\"total\"]\n"), yaml);
        Assert.assertTrue(yaml.contains("  Order row: \"xpath=//tr[td='${orderId}']\"\n"), "placeholders untouched: " + yaml);
        Assert.assertTrue(yaml.contains("  Footer: id=footer\n") && yaml.contains("  Username: id=username\n"), yaml);
        Assert.assertTrue(changes.stream().anyMatch(c -> c.element().equals("Order row") && c.outcome().contains("placeholders")));
        Assert.assertTrue(changes.stream().anyMatch(c -> c.page() == null && c.outcome().startsWith("skipped: defined in code")));
    }

    @Test
    public void changedFilesAreNotOverwritten() throws Exception {
        Path dir = Files.createTempDirectory("pages");
        Files.writeString(dir.resolve("login.yaml"), PAGE);
        List<HealApplier.Change> changes = HealApplier.apply(List.of(new HealingReport.Event("login", "Username",
                List.of("id=user"), List.of("id=user"), "name=user", "fingerprint", 0.9, "t")), dir, false);
        Assert.assertTrue(changes.get(0).outcome().startsWith("skipped: the file changed"), changes.toString());
        Assert.assertEquals(Files.readString(dir.resolve("login.yaml")), PAGE);
    }
}
