package com.accelerator.bdd.repository;

import org.testng.Assert;
import org.testng.annotations.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

public class PageFileValidatorTest {

    @Test
    public void theSamplePageFilesAreValid() throws Exception {
        PageFileValidator.assertValid(Path.of("src/test/resources/pages"));
    }

    @Test
    public void mistakesAreFound() throws Exception {
        Path dir = Files.createTempDirectory("pages");
        Files.writeString(dir.resolve("common.yaml"), "elements:\n  Sign out: text=Sign out\n");
        Files.writeString(dir.resolve("broken.yaml"), """
                url: login
                title: Login
                elements:
                  Username: ccs=#user
                  Password: "xpath=//input[@type='password'"
                  Row: "xpath=//tr[td='${orderId'"
                  Empty: []
                  Sign out: id=logout
                  Save: id=save
                  Save again: id=save
                  Menu: shadow=app-menu
                """);
        Files.writeString(dir.resolve("dupes.yaml"), "elements:\n  A: id=a\n  A: id=b\n");

        List<PageFileValidator.Problem> problems = PageFileValidator.validate(dir);
        String all = String.join("\n", problems.stream().map(Object::toString).toList());

        Assert.assertTrue(all.contains("ERROR broken.yaml > Username: unknown locator prefix 'ccs=', did you mean 'css='?"), all);
        Assert.assertTrue(all.contains("ERROR broken.yaml > Password: invalid XPath"), all);
        Assert.assertTrue(all.contains("ERROR broken.yaml > Row: unclosed placeholder"), all);
        Assert.assertTrue(all.contains("ERROR broken.yaml > Empty: needs a locator"), all);
        Assert.assertTrue(all.contains("WARNING broken.yaml > Sign out: common.yaml has an element with the same name"), all);
        Assert.assertTrue(all.contains("WARNING broken.yaml > Save again: same locator as 'Save'"), all);
        Assert.assertTrue(all.contains("ERROR broken.yaml > Menu: shadow= needs host >> selector"), all);
        Assert.assertTrue(all.contains("WARNING broken.yaml: unknown key 'title'"), all);
        Assert.assertTrue(all.contains("WARNING broken.yaml: url should start with /"), all);
        Assert.assertTrue(all.contains("ERROR dupes.yaml: duplicate element name 'A'"), all);
        Assert.expectThrows(AssertionError.class, () -> PageFileValidator.assertValid(dir));
    }

    @Test
    public void elementsThatOnlyLookRightAreFlagged() throws Exception {
        Path dir = Files.createTempDirectory("pages");
        Files.writeString(dir.resolve("trips.yaml"), """
                url: /trips
                elements:
                  Page body: tag=body
                  Password:
                    - id=login-password
                    - css=input[type='password']
                  Signing in… button: css=button[type='submit']
                  Trips heading: "xpath=//h1[normalize-space()='My trips']"
                """);
        Files.writeString(dir.resolve("login.yaml"), "url: /\nelements:\n  Password: css=input[type='password']\n");
        Files.writeString(dir.resolve("home.yaml"), "# placeholder: replaced by the first scan\nurl: /\nelements:\n  Page body: tag=body\n");

        String all = String.join("\n", PageFileValidator.validate(dir).stream().map(Object::toString).toList());
        Assert.assertTrue(all.contains("WARNING trips.yaml > Page body: found on every page"), all);
        Assert.assertTrue(all.contains("WARNING trips.yaml > Signing in… button: looks like a control caught in the middle of an action"), all);
        Assert.assertTrue(all.contains("WARNING trips.yaml > Password: a password field: if the app showed its sign-in form here, move"), all);
        Assert.assertFalse(all.contains("login.yaml > Password"), "the sign-in page may have one: " + all);
        Assert.assertFalse(all.contains("home.yaml > Page body"), "the template's placeholder is fine: " + all);
        Assert.assertFalse(all.contains("Trips heading"), all);
    }

    @Test
    public void textWithARecordNumberIsFlagged() throws Exception {
        Path dir = Files.createTempDirectory("pages");
        Files.writeString(dir.resolve("claim.yaml"), """
                url: /claims/4a3a463d-1ac1-420e-9ee0-b1a44d2ecbc9
                elements:
                  ClientVisit EC-2026-00002 heading: text=ClientVisit EC-2026-00002
                  Order 17 heading: "xpath=//h1[normalize-space()='Order 17']"
                  Add expense button: text=Add expense
                """);
        Files.writeString(dir.resolve("list.yaml"), "url: /claims\nelements:\n  Top 10 heading: text=Top 10\n");
        String all = String.join("\n", PageFileValidator.validate(dir).stream().map(Object::toString).toList());
        Assert.assertTrue(all.contains("WARNING claim.yaml > ClientVisit EC-2026-00002 heading: the text has a record number (EC-2026-00002)"), all);
        Assert.assertTrue(all.contains("WARNING claim.yaml > Order 17 heading: the text has a record number (17)"), all);
        Assert.assertFalse(all.contains("Add expense"), all);
        Assert.assertFalse(all.contains("Top 10"), "a plain number only counts on a page for one record: " + all);
    }

    @Test
    public void cssAttributeSelectorsAreNotPrefixes() throws Exception {
        Path dir = Files.createTempDirectory("pages");
        Files.writeString(dir.resolve("ok.yaml"), "url: /x\nelements:\n  Q: input[name=q]\n  B: \"[data-testid=save]\"\n");
        Assert.assertEquals(PageFileValidator.validate(dir), List.of());
    }
}
