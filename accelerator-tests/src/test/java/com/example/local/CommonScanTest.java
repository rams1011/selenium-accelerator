package com.example.local;

import com.accelerator.model.PageFileReader;
import com.accelerator.model.PageModel;
import org.testng.Assert;
import org.testng.annotations.Test;

import java.nio.file.Files;
import java.nio.file.Path;

/** Scans leave out what pages/common.yaml has, unless generator.common.skip=false. */
@Test(singleThreaded = true)
public class CommonScanTest {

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
        String out = bytes.toString(java.nio.charset.StandardCharsets.UTF_8);
        console.print(out);
        return out;
    }

    private static PageModel read(Path f) throws Exception {
        return PageFileReader.read("Help", Files.readString(f), f.toString());
    }

    @Test
    public void aScanLeavesOutWhatCommonYamlHas() throws Exception {
        Path dir = Files.createTempDirectory("common-scan");
        String[] scan = {"--url", "/rows/list.html", "--name", "Help", "--out", dir.toString(), "--no-shots",
                "-Dhealing.store.update=false"};
        cli(scan);
        Path file = dir.resolve("help.yaml");
        PageModel first = read(file);
        Assert.assertTrue(first.elementNames().containsAll(java.util.List.of("About link", "Contact link")), first.elementNames().toString());
        Files.writeString(dir.resolve("common.yaml"), "schemaVersion: 2\nelements:\n"
                + "  About link: " + first.locators("About link").get(0) + "\n"
                + "  Contact link: " + first.locators("Contact link").get(0) + "\n");

        String out = cli(with(scan, "--force"));
        PageModel again = read(file);
        Assert.assertFalse(again.elementNames().contains("About link"), again.elementNames().toString());
        Assert.assertFalse(again.elementNames().contains("Contact link"), again.elementNames().toString());
        Assert.assertTrue(again.elementNames().contains("Jobs link"), again.elementNames().toString());
        Assert.assertTrue(out.contains("2 element(s) are in common.yaml: left out"), out);

        try {
            cli(with(scan, "--force", "-Dgenerator.common.skip=false"));
        } finally {
            System.clearProperty("generator.common.skip");
        }
        Assert.assertTrue(read(file).elementNames().contains("About link"), "kept with generator.common.skip=false");
    }

    private static String[] with(String[] args, String... more) {
        String[] out = java.util.Arrays.copyOf(args, args.length + more.length);
        System.arraycopy(more, 0, out, args.length, more.length);
        return out;
    }
}
