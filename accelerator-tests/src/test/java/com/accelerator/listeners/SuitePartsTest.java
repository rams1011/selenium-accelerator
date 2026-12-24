package com.accelerator.listeners;

import org.testng.Assert;
import org.testng.annotations.Test;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilderFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;

/** The three parts run-checks.ps1 runs are the whole of testng-framework.xml, and that has every test class. */
public class SuitePartsTest {

    private static final String SPLIT = "com.example.local.GeneratorCrawlTest";

    @Test
    public void thePartsLeaveNothingOut() throws Exception {
        List<String> parts = new ArrayList<>();
        for (int i = 1; i <= 3; i++) {
            parts.addAll(names("testng-part-" + i + ".xml"));
        }
        parts.removeIf(n -> n.endsWith("LocalSiteSetup"));   // each part starts the site
        Assert.assertTrue(parts.remove(SPLIT), SPLIT + " is in two parts");
        Assert.assertEquals(new TreeSet<>(parts).size(), parts.size(), "in two parts: " + parts);
        Set<String> all = new TreeSet<>(names("testng-framework.xml"));
        all.removeIf(n -> n.endsWith("LocalSiteSetup"));
        Assert.assertEquals(new TreeSet<>(parts), all);
        // what one part includes the other excludes: a new test runs in the second
        Set<String> included = methods("testng-part-1.xml", "include");
        Assert.assertFalse(included.isEmpty());
        Assert.assertEquals(methods("testng-part-2.xml", "exclude"), included);
        for (String m : included) {
            Assert.assertTrue(Class.forName(SPLIT).getMethod(m).isAnnotationPresent(Test.class), m);
        }
    }

    @Test
    public void everyLocalTestClassIsInTheSuite() throws Exception {
        Set<String> listed = new TreeSet<>(names("testng-framework.xml"));
        try (Stream<Path> files = Files.list(Path.of("src", "test", "java", "com", "example", "local"))) {
            for (String c : files.map(f -> f.getFileName().toString()).filter(f -> f.endsWith("Test.java")).toList()) {
                String name = "com.example.local." + c.replace(".java", "");
                if (!java.lang.reflect.Modifier.isAbstract(Class.forName(name).getModifiers())) {
                    Assert.assertTrue(listed.contains(name), name + " isn't in testng-framework.xml: it never runs");
                }
            }
        }
    }

    private static List<String> names(String suite) throws Exception {
        List<String> out = new ArrayList<>(attributes(suite, "class"));
        out.addAll(attributes(suite, "package"));
        return out;
    }

    private static Set<String> methods(String suite, String tag) throws Exception {
        return new TreeSet<>(attributes(suite, tag));
    }

    private static List<String> attributes(String suite, String tag) throws Exception {
        DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
        f.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false);
        NodeList found = f.newDocumentBuilder().parse(Path.of(suite).toFile()).getElementsByTagName(tag);
        List<String> out = new ArrayList<>();
        for (int i = 0; i < found.getLength(); i++) {
            out.add(((Element) found.item(i)).getAttribute("name"));
        }
        return out;
    }
}
