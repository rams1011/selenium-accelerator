package com.accelerator.generator;

import org.testng.Assert;
import org.testng.annotations.Test;

import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

public class CodeGeneratorTest {

    @Test
    public void namesBecomeJavaIdentifiers() {
        Assert.assertEquals(CodeGenerator.identifier("Travel billable to client?", false), "travelBillableToClient");
        Assert.assertEquals(CodeGenerator.identifier("1 Trip and business case", true), "E1TripAndBusinessCase");
        Assert.assertEquals(CodeGenerator.identifier("Class", false), "classElement");
        Assert.assertEquals(CodeGenerator.identifier("PNR number", false), "pnrNumber");
        Assert.assertEquals(CodeGenerator.kind("Login button"), new String[]{"Login", "CLICK"});
        Assert.assertEquals(CodeGenerator.kind("Hotel needed checkbox"), new String[]{"Hotel needed", "CHECK"});
        Assert.assertEquals(CodeGenerator.kind("Form error"), new String[]{"Form error", "READ"});
        Assert.assertEquals(CodeGenerator.kind("Username"), new String[]{"Username", "FIELD"});
    }

    @Test
    public void everySamplePageGivesACompilablePageObjectAndAFeature() throws Exception {
        Path out = Files.createTempDirectory("codegen");
        int exit = CodeGenerator.run(new String[]{"--code", "src/test/resources/pages", "--package", "gen.pages",
                "--java-out", out.resolve("java").toString(), "--feature", "--feature-out", out.resolve("features").toString()});
        Assert.assertEquals(exit, 0);

        List<Path> sources;
        try (Stream<Path> s = Files.walk(out.resolve("java"))) {
            sources = s.filter(p -> p.toString().endsWith(".java")).toList();
        }
        Assert.assertTrue(sources.size() >= 8, "one class per page file: " + sources);
        String login = Files.readString(out.resolve("java/gen/pages/LoginPage.java"));
        Assert.assertTrue(login.contains("private final SmartElement loginButton = element(\"Login button\");"), login);
        Assert.assertTrue(login.contains("public LoginPage clickLogin()"), login);
        Assert.assertTrue(login.contains("public LoginPage enterUsername(String value)"), login);
        Assert.assertTrue(login.contains("return \"Login\";"), login);

        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        List<String> args = new ArrayList<>(List.of("-d", out.resolve("classes").toString(), "-cp", System.getProperty("java.class.path")));
        sources.forEach(p -> args.add(p.toString()));
        ByteArrayOutputStream errors = new ByteArrayOutputStream();
        int compiled = compiler.run(null, null, errors, args.toArray(String[]::new));
        Assert.assertEquals(compiled, 0, "generated page objects compile:\n" + errors);

        String feature = Files.readString(out.resolve("features/login.feature"));
        Assert.assertTrue(feature.contains("Given I am on the \"Login\" page"), feature);
        Assert.assertTrue(feature.contains("| Username"), feature);
        Assert.assertTrue(feature.contains("And I click \"Login button\""), feature);
    }

    @Test
    public void existingFilesAreKept() throws Exception {
        Path out = Files.createTempDirectory("codegen");
        Path target = out.resolve("gen/pages/LoginPage.java");
        Files.createDirectories(target.getParent());
        Files.writeString(target, "// mine");
        CodeGenerator.run(new String[]{"--code", "src/test/resources/pages/login.yaml", "--package", "gen.pages",
                "--java-out", out.toString()});
        Assert.assertEquals(Files.readString(target), "// mine");
    }

    @Test
    public void crawlNamesAndKeys() {
        Assert.assertEquals(Crawler.pageName("http://x.test/trips/new"), "Trips New");
        Assert.assertEquals(Crawler.pageName("http://x.test/orders/17"), "Orders Details");
        Assert.assertEquals(Crawler.pageName("http://x.test/"), "Home");
        Assert.assertEquals(Crawler.pageName("http://x.test/my_profile.html"), "My Profile");
        Assert.assertEquals(Crawler.key("http://x.test/orders/17?tab=2#top"), Crawler.key("http://x.test/orders/18"));
        Assert.assertEquals(Crawler.key("http://x.test/trips/TR-2026-00123"), Crawler.key("http://x.test/trips/TR-2026-00124"));
        // hash routes are pages; other fragments are not
        Assert.assertEquals(Crawler.clean("http://x.test/#top"), "http://x.test/");
        Assert.assertEquals(Crawler.clean("http://x.test/#/orders"), "http://x.test/#/orders");
        Assert.assertNotEquals(Crawler.key("http://x.test/#/orders"), Crawler.key("http://x.test/#/settings"));
        Assert.assertEquals(Crawler.key("http://x.test/#!/orders/17"), Crawler.key("http://x.test/#!/orders/18"));
        Assert.assertEquals(Crawler.pageName("http://x.test/index.html#/settings/billing"), "Settings Billing");
    }

    @Test
    public void destructiveWordsAreRecognised() {
        java.util.regex.Pattern p = java.util.regex.Pattern.compile("\\b(" + Crawler.DESTRUCTIVE + ")\\b",
                java.util.regex.Pattern.CASE_INSENSITIVE);
        for (String risky : new String[]{"Delete account", "Sign out", "Log out", "Submit request", "Pay now",
                "Approve", "Save changes", "Cancel trip", "Download report"}) {
            Assert.assertTrue(p.matcher(risky).find(), risky);
        }
        for (String fine : new String[]{"Orders", "Preferences", "Help", "Open order 17", "Next", "Filters"}) {
            Assert.assertFalse(p.matcher(fine).find(), fine);
        }
    }
}
