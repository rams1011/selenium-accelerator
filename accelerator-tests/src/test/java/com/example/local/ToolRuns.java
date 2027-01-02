package com.example.local;

import com.accelerator.config.ConfigManager;
import com.accelerator.discovery.command.PageGenerator;
import com.accelerator.driver.DriverManager;
import com.accelerator.element.Waits;
import org.openqa.selenium.WebDriver;
import org.testng.Assert;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** Runs the page tools in tests, as generate-page.ps1 does but without ending the JVM. */
final class ToolRuns {

    private ToolRuns() {
    }

    /** The exit code. */
    static int run(String... args) throws IOException {
        return PageGenerator.run(args);
    }

    /** Runs a command that must succeed; returns what it printed. */
    static String output(String... args) throws IOException {
        PrintStream console = System.out;
        var bytes = new ByteArrayOutputStream();
        System.setOut(new PrintStream(bytes, true, StandardCharsets.UTF_8));
        try {
            Assert.assertEquals(run(args), 0, bytes.toString(StandardCharsets.UTF_8));
        } finally {
            System.setOut(console);
        }
        String out = bytes.toString(StandardCharsets.UTF_8);
        console.print(out);
        return out;
    }

    /** A new folder for the page files of a watch; its reports go to another one. */
    static Path watchFolder() throws IOException {
        System.setProperty("summary.dir", Files.createTempDirectory("watch-reports").toString());
        return Files.createTempDirectory("watch");
    }

    /** This thread's browser, on the page and ready. */
    static WebDriver browserAt(String path) {
        WebDriver d = DriverManager.getDriver();
        d.get(ConfigManager.baseUrl() + path);
        Waits.pageReady();
        return d;
    }
}
