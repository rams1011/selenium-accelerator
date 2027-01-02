package com.accelerator.discovery.extension;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.testng.Assert;
import org.testng.annotations.Test;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/** The browser extension's folder, without a browser: complete, few permissions, nothing the browser refuses. */
public class ExtensionWriterTest {

    @Test
    public void theFolderIsCompleteAndAsksForLittle() throws Exception {
        Path dir = Files.createTempDirectory("extension").resolve("out");
        var bytes = new ByteArrayOutputStream();
        Assert.assertEquals(ExtensionWriter.run(new String[]{"--out", dir.toString()}, "1.4.2-SNAPSHOT",
                new PrintStream(bytes, true, StandardCharsets.UTF_8)), 0);
        Assert.assertTrue(bytes.toString(StandardCharsets.UTF_8).contains("Load unpacked"));

        JsonNode manifest = new ObjectMapper().readTree(dir.resolve("manifest.json").toFile());
        Assert.assertEquals(manifest.get("version").asText(), "1.4.2", "browsers take only numbers");
        Assert.assertEquals(manifest.get("version_name").asText(), "1.4.2-SNAPSHOT");
        Assert.assertEquals(manifest.get("permissions").toString(), "[\"activeTab\",\"scripting\",\"sidePanel\",\"storage\"]");
        Assert.assertFalse(manifest.has("host_permissions"), "no site is read without a click");
        Assert.assertTrue(Files.exists(dir.resolve(manifest.at("/background/service_worker").asText())));

        for (String place : List.of("/icons", "/action/default_icon")) {
            Assert.assertFalse(manifest.at(place).isEmpty(), place + ": without one the browser shows the name's first letter");
            for (Map.Entry<String, JsonNode> icon : manifest.at(place).properties()) {
                BufferedImage image = ImageIO.read(dir.resolve(icon.getValue().asText()).toFile());
                Assert.assertEquals(image.getWidth() + "x" + image.getHeight(), icon.getKey() + "x" + icon.getKey());
            }
        }

        String panel = Files.readString(dir.resolve(manifest.at("/side_panel/default_path").asText()));
        Matcher used = Pattern.compile("(?:src|href)=\"([^\"]+)\"").matcher(panel);
        while (used.find()) {
            Assert.assertTrue(Files.exists(dir.resolve(used.group(1))), used.group(1));
        }
        try (Stream<Path> files = Files.list(dir)) {
            for (Path f : files.filter(x -> x.toString().endsWith(".js")).toList()) {
                String js = Files.readString(f);
                for (String gap : List.of("/*ROWS*/", "/*SCAN*/", "/*PICK*/", "/*SETTINGS*/", "/*SCANNER*/", "/*FRAMES*/", "/*DIALOG*/")) {
                    Assert.assertFalse(js.contains(gap), gap + " left in " + f.getFileName());
                }
                Assert.assertFalse(Pattern.compile("\\beval\\(|new Function\\(|https?://(?!www\\.w3\\.org)[a-z]").matcher(js).find(),
                        "code from text, or an outside address, in " + f.getFileName());
            }
        }
    }

    @Test
    public void versionsAndOptions() {
        Assert.assertEquals(ExtensionWriter.number("2.0"), "2.0");
        Assert.assertEquals(ExtensionWriter.number("(development build)"), "0.0.1");
        Assert.assertThrows(IllegalArgumentException.class,
                () -> ExtensionWriter.run(new String[]{"--url"}, "1.0", System.out));
    }
}
