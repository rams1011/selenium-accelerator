package com.accelerator.cli;

import org.testng.Assert;
import org.testng.annotations.Test;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

public class MainTest {

    private record Run(int code, String out, String err) {
    }

    private static Run run(String... args) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        int code = Main.run(args, new PrintStream(out, true, StandardCharsets.UTF_8), new PrintStream(err, true, StandardCharsets.UTF_8));
        return new Run(code, out.toString(StandardCharsets.UTF_8), err.toString(StandardCharsets.UTF_8));
    }

    @Test
    public void helpListsEveryCommand() {
        Run r = run();
        Assert.assertEquals(r.code(), 0);
        for (String command : Main.COMMANDS.keySet()) {
            Assert.assertTrue(r.out().contains("  " + command + " "), command + " missing from:\n" + r.out());
        }
    }

    @Test
    public void anUnknownCommandIsAUsageError() {
        Run r = run("scna");
        Assert.assertEquals(r.code(), 2);
        Assert.assertTrue(r.err().contains("Unknown command 'scna'"), r.err());
    }

    @Test
    public void migrateAndValidateWorkOnAFolder() throws Exception {
        Path dir = Files.createTempDirectory("pages");
        Files.writeString(dir.resolve("login.yaml"), "url: /login\nelements:\n  Username: id=username\n");
        Run migrated = run("migrate", dir.toString());
        Assert.assertEquals(migrated.code(), 0, migrated.err());
        Assert.assertTrue(migrated.out().contains("1 file(s) migrated to version 2"), migrated.out());
        Assert.assertTrue(Files.readString(dir.resolve("login.yaml")).startsWith("schemaVersion: 2\n"));

        Assert.assertEquals(run("validate", dir.toString()).code(), 0);
        Files.writeString(dir.resolve("broken.yaml"), "schemaVersion: 2\nelements:\n  A: ccs=#a\n");
        Assert.assertEquals(run("validate", dir.toString()).code(), 1);
    }

    @Test
    public void dataWritesACsvPerPageWithFields() throws Exception {
        Path root = Files.createTempDirectory("project");
        Path pages = Files.createDirectories(root.resolve("pages"));
        Files.writeString(pages.resolve("sign-up.yaml"), """
                schemaVersion: 2
                elements:
                  Zip: {kind: field, locators: [id=zip], rules: {required: true, pattern: "[0-9]{6}"}}
                  Save: {kind: button, locators: [id=save]}
                """);
        Files.writeString(pages.resolve("home.yaml"), "schemaVersion: 2\nelements:\n  Logo: id=logo\n");

        Run r = run("data", pages.toString());
        Assert.assertEquals(r.code(), 0, r.err());
        Path csv = root.resolve("testdata").resolve("sign-up.csv");
        java.util.List<String> lines = Files.readAllLines(csv);
        Assert.assertTrue(lines.get(0).startsWith("# Made from pages/sign-up.yaml"), lines.get(0));
        Assert.assertEquals(lines.get(1), "key,expect,rule,Zip");
        Assert.assertTrue(lines.get(2).matches("valid,valid,,[0-9]{6}"), lines.get(2));
        Assert.assertEquals(lines.subList(3, 5), java.util.List.of("Zip empty,invalid,Zip: required,",
                "Zip wrong format,invalid,Zip: pattern [0-9]{6},x"));
        Assert.assertFalse(Files.exists(root.resolve("testdata").resolve("home.csv")), "a page without fields gets no file");

        Files.writeString(csv, "edited\n");
        Run again = run("data", pages.toString());
        Assert.assertTrue(again.out().contains("exists, kept"), again.out());
        Assert.assertEquals(Files.readString(csv), "edited\n");
        Assert.assertEquals(run("data", pages.toString(), "--page", "Sign Up", "--force").code(), 0);
        Assert.assertNotEquals(Files.readString(csv), "edited\n");

        Run missing = run("data", pages.toString(), "--page", "Nope");
        Assert.assertEquals(missing.code(), 1);
        Assert.assertTrue(missing.err().contains("No page 'Nope'"), missing.err());
    }
}
