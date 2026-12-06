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
}
