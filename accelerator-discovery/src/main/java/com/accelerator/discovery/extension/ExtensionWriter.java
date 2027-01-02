package com.accelerator.discovery.extension;

import com.accelerator.components.Modal;
import com.accelerator.config.Resources;
import com.accelerator.discovery.options.Options;
import com.accelerator.discovery.scan.RowSettings;
import com.accelerator.discovery.scan.Scanner;
import com.accelerator.discovery.support.Urls;
import com.accelerator.model.Kind;
import com.accelerator.model.PageModel;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * {@code extension}: writes Pick and Capture as a browser extension, a folder that Chrome and Edge open with
 * "Load unpacked". Its scripts are the ones {@code --watch} runs ({@code generator/*.js}), put together here because an
 * extension may not build code from text while it runs. So names and locators are the same in both.
 */
public final class ExtensionWriter {

    /** Files taken as they are from {@code extension/}. */
    private static final List<String> PLAIN = List.of("worker.js", "resolve.js", "model.js", "export-yaml.js", "export-java.js", "export-zip.js",
            "panel.html", "panel.css", "panel.js");
    /** The icon's sizes in the browser; drawn from {@code extension/icon.svg}. */
    private static final List<String> ICONS = List.of("icon-16.png", "icon-32.png", "icon-48.png", "icon-128.png");
    private static final Pattern VERSION = Pattern.compile("^(\\d+(?:\\.\\d+){0,2})");
    private static final ObjectMapper JSON = new ObjectMapper();

    private ExtensionWriter() {
    }

    /** {@code extension [--out dir]}; {@code version} is the accelerator's, which the extension gets too. */
    public static int run(String[] args, String version, PrintStream out) throws IOException {
        Path dir = Path.of("target", "extension");
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--out" -> {
                    if (++i == args.length) {
                        throw new IllegalArgumentException("--out needs a folder");
                    }
                    dir = Path.of(args[i]);
                }
                case "--help" -> {
                    out.println("""
                            accelerator extension [--out <dir>]
                              Writes Pick and Capture as an extension for Chrome and Edge (default folder: target/extension).
                              Open chrome://extensions (or edge://extensions), turn on Developer mode, click "Load unpacked"
                              and choose the folder. After writing it again, click the reload arrow on the extension there.
                              Icon words of generator/icons.txt and the generator.rows settings go into the extension;
                              known data values don't.""");
                    return 0;
                }
                default -> throw new IllegalArgumentException("Unknown option " + args[i] + ": extension [--out <dir>]");
            }
        }
        write(dir, version);
        out.println("Browser extension written to " + dir.toAbsolutePath().normalize());
        out.println("  chrome://extensions or edge://extensions > Developer mode > Load unpacked > this folder");
        return 0;
    }

    /** Writes the extension's files into {@code dir}; other files there are left alone. */
    static void write(Path dir, String version) throws IOException {
        Files.createDirectories(dir);
        for (String name : PLAIN) {
            Files.writeString(dir.resolve(name), Resources.builtIn("extension/" + name), StandardCharsets.UTF_8);
        }
        for (String name : ICONS) {
            try (InputStream in = ExtensionWriter.class.getResourceAsStream("/extension/" + name)) {
                if (in == null) {
                    throw new IllegalStateException(name + " missing from the accelerator jar");
                }
                Files.write(dir.resolve(name), in.readAllBytes());
            }
        }
        ObjectNode manifest = (ObjectNode) JSON.readTree(Resources.builtIn("extension/manifest.json"));
        manifest.put("version", number(version));
        manifest.put("version_name", version);
        Files.writeString(dir.resolve("manifest.json"), JSON.writerWithDefaultPrettyPrinter().writeValueAsString(manifest));
        Files.writeString(dir.resolve("settings.js"), "// Written by ExtensionWriter\nconst ACC_SETTINGS = "
                + script(settings()) + ";\n", StandardCharsets.UTF_8);
        Files.writeString(dir.resolve("page.js"), pageScript(), StandardCharsets.UTF_8);
    }

    /** page.js with the scanner, the frame and dialog scripts and pick mode put in. */
    public static String pageScript() throws IOException {
        String page = Resources.builtIn("extension/page.js").replace("/*PICK*/", Resources.builtIn("generator/pick.js"));
        return Scanner.withScanHelpers(page)
                .replace("/*SETTINGS*/", script(settings()))
                .replace("/*SCANNER*/", Scanner.script())
                .replace("/*FRAMES*/", Scanner.FRAMES)
                .replace("/*DIALOG*/", Scanner.MARK_DIALOG);
    }

    /** What the scripts need to know from the Java side. */
    public static Map<String, Object> settings() throws IOException {
        Options defaults = new Options();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("schemaVersion", PageModel.CURRENT_VERSION);
        out.put("id", Urls.ID.pattern());
        out.put("kinds", Arrays.stream(Kind.values()).map(Kind::label).toList());
        out.put("include", defaults.include);
        out.put("max", defaults.max);
        out.put("dialogs", Modal.DIALOGS.toString().replaceFirst("^By\\.cssSelector: ", ""));
        out.put("rows", RowSettings.options());
        out.put("generic", Scanner.genericClasses());
        return out;
    }

    /** JSON that is also a JavaScript value. */
    public static String script(Map<String, Object> value) throws IOException {
        return JSON.writeValueAsString(value);
    }

    /** "1.2.0-SNAPSHOT" -> "1.2.0": browsers take only numbers. */
    static String number(String version) {
        Matcher m = VERSION.matcher(version);
        return m.find() ? m.group(1) : "0.0.1";
    }
}
