package com.accelerator.generator;

import com.accelerator.driver.DriverManager;
import com.accelerator.model.PageFileReader;
import com.accelerator.model.PageModel;
import org.openqa.selenium.JavascriptExecutor;
import org.testng.Assert;
import org.testng.annotations.AfterMethod;
import org.testng.annotations.BeforeMethod;
import org.testng.annotations.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/** Labels that aren't tied to their field, pagers, tables under a button (site/labels.html), and the names of page files. */
@Test(singleThreaded = true)
public class LabelsAndPagersTest {

    private String savedUpdate;
    private Path dir;

    @BeforeMethod(alwaysRun = true)
    public void remember() throws Exception {
        savedUpdate = System.getProperty("healing.store.update");   // a scan with -D sets it for the whole JVM
        dir = Files.createTempDirectory("labels");
    }

    @AfterMethod(alwaysRun = true)
    public void restore() {
        DriverManager.quit();
        if (savedUpdate == null) {
            System.clearProperty("healing.store.update");
        } else {
            System.setProperty("healing.store.update", savedUpdate);
        }
    }

    private PageModel scan(String... more) throws Exception {
        List<String> args = new java.util.ArrayList<>(List.of("--url", "/labels.html", "--name", "Labels", "--out", dir.toString(),
                "--no-shots", "-Dhealing.store.update=false"));
        args.addAll(List.of(more));
        Assert.assertEquals(PageGenerator.run(args.toArray(new String[0])), 0);
        Path file = dir.resolve("labels.yaml");
        return PageFileReader.read("labels.yaml", Files.readString(file), file.toString());
    }

    @Test
    public void aFieldIsNamedAfterTheLabelInItsBlock() throws Exception {
        PageModel page = scan();
        List<String> names = List.copyOf(page.elementNames());
        for (String name : List.of("Staff Name", "Staff Id", "Manager Name", "Joined", "Grade dropdown", "City", "Include past staff checkbox")) {
            Assert.assertTrue(names.contains(name), name + " in " + names);
        }
        Assert.assertEquals(page.locators("Staff Id").get(0), "xpath=(//label[normalize-space()='Staff Id']/following::input)[1]");
        Assert.assertEquals(page.locators("Manager Name").get(0), "xpath=(//label[normalize-space()='Manager Name *']/following::input)[1]");
        Assert.assertEquals(page.locators("Grade dropdown").get(0), "xpath=(//label[normalize-space()='Grade']/following::select)[1]");
        Assert.assertEquals(page.locators("Include past staff checkbox").get(0),
                "xpath=(//p[normalize-space()='Include past staff']/following::input[@type='checkbox'])[1]");
        String sentence = names.stream().filter(n -> n.startsWith("Staff can change")).findFirst().orElseThrow(() -> new AssertionError(names));
        Assert.assertTrue(sentence.endsWith(" checkbox") && sentence.length() <= 50, sentence);
        Assert.assertEquals(page.locators(sentence).get(0), "xpath=(//p[normalize-space()='Staff can change the current time when "
                + "starting or ending work']/following::input[@type='checkbox'])[1]");
        Assert.assertEquals(page.locators("City").get(0), "id=city");
    }

    @Test
    public void aLabelOfOtherFieldsIsNotUsed() throws Exception {
        PageModel page = scan();
        List<String> names = List.copyOf(page.elementNames());
        Assert.assertTrue(names.contains("First") && names.contains("Last"), "two fields under one label: " + names);
        Assert.assertTrue(names.stream().noneMatch(n -> n.startsWith("Full Name") || n.startsWith("City 2")), names.toString());
        Assert.assertTrue(names.contains("Input"), "the field without a label keeps its plain name: " + names);
    }

    @Test
    public void pageNumbersAreOneElement() throws Exception {
        PageModel page = scan();
        List<String> names = List.copyOf(page.elementNames());
        Assert.assertEquals(page.locators("Page button"),
                List.of("xpath=//nav[@aria-label='Pagination Navigation']//button[normalize-space()='${page}']"));
        Assert.assertTrue(page.locators("Next page button").get(0).startsWith("xpath=//nav[@aria-label='Pagination Navigation']//button[.//i["),
                page.locators("Next page button").toString());
        // the two buttons of the rating, which is no pager, are on their own as before
        Assert.assertEquals(names.stream().filter(n -> n.matches("Button( \\d+)?")).toList(), List.of("Button", "Button 2"), names.toString());
    }

    @Test
    public void aTableIsNotNamedAfterTheButtonAboveIt() throws Exception {
        List<String> names = List.copyOf(scan().elementNames());
        Assert.assertTrue(names.contains("Staff search table") && !names.contains("Add table"), names.toString());
    }

    @Test
    public void aRescanDoesNotAddAFieldUnderItsNewName() throws Exception {
        scan();
        Path file = dir.resolve("labels.yaml");
        String yaml = Files.readString(file);
        // the file as it was before labels were read: other names, no label locators
        String old = yaml;
        for (Map.Entry<String, String> n : Map.of("Staff Id", "Input 9", "Joined", "Yyyy-dd-mm", "Include past staff checkbox", "Checkbox",
                "Staff Name", "Type for hints...", "Grade dropdown", "Dropdown").entrySet()) {
            List<String> locators = PageFiles.read(old).elements().get(n.getKey());
            Assert.assertTrue(locators.size() > 1, n.getKey() + ": " + locators);
            old = PageFiles.replaceBlock(old, n.getKey(), n.getValue(), locators.subList(1, locators.size()));
        }
        Files.writeString(file, old);
        scan("--merge");
        Assert.assertEquals(Files.readString(file), old, "nothing is new");
    }

    @Test
    public void aPageKeepsTheFileItHas() throws Exception {
        String url = "http://x.test/web/index.php/pim/addEmployee";
        String saved = System.getProperty("base.url");
        System.setProperty("base.url", "http://x.test");
        try {
            Assert.assertEquals(PageFiles.nameFor(dir, url), "Pim Add Employee");
            Files.writeString(dir.resolve("login.yaml"), "url: /web/index.php/pim/addEmployee\nelements: {}\n");
            Assert.assertEquals(PageFiles.nameFor(dir, url), "Pim Add Employee", "a sign-in form can be at any address");
            Files.writeString(dir.resolve("web-pim-addemployee-error.yaml"), "url: \"/web/index.php/pim/addEmployee\"\nelements: {}\n");
            Files.writeString(dir.resolve("web-pim-addemployee.yaml"), "url: /web/index.php/pim/addEmployee\nelements: {}\n");
            Assert.assertEquals(PageFiles.nameFor(dir, url), "Web Pim Addemployee", "the page, not one of its states");
            Files.writeString(dir.resolve("web-order.yaml"), "url: /orders/{id}\nelements: {}\n");
            Assert.assertEquals(PageFiles.nameFor(dir, "http://x.test/orders/17?tab=2"), "Web Order");
            Files.writeString(dir.resolve("pim-add-employee.yaml"), "url: /web/index.php/pim/addEmployee\nelements: {}\n");
            Assert.assertEquals(PageFiles.nameFor(dir, url), "Pim Add Employee");
        } finally {
            if (saved == null) {
                System.clearProperty("base.url");
            } else {
                System.setProperty("base.url", saved);
            }
        }
    }

    /** The extension names a page as the command line does. */
    @Test
    public void thePanelUsesTheSameNames() throws Exception {
        DriverManager.start();
        JavascriptExecutor js = (JavascriptExecutor) DriverManager.getDriver();
        String model = ExtensionWriter.resource("extension/model.js");
        for (String url : List.of("https://a.test/web/index.php/pim/addEmployee", "https://a.test/orders/17", "https://a.test/viewPDFList",
                "https://a.test/", "https://a.test/#/my_settings", "https://a.test/web/index.php/dashboard/index")) {
            Assert.assertEquals(js.executeScript(model + "; return accPageName(arguments[0], { id: arguments[1] });", url, Urls.ID.pattern()),
                    Urls.pageName(url), url);
        }
        Assert.assertEquals(js.executeScript(model + "; return accPageName(arguments[0], { id: arguments[1], pages: { '/orders/{id}': 'Web Order' } });",
                "https://a.test/orders/17?tab=2", Urls.ID.pattern()), "Web Order", "the project's own file");
    }
}
