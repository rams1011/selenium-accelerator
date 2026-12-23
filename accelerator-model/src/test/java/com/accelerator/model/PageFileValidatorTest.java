package com.accelerator.model;

import org.testng.Assert;
import org.testng.annotations.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

public class PageFileValidatorTest {

    private static String all(Path dir) throws Exception {
        return String.join("\n", PageFileValidator.validate(dir).stream().map(Object::toString).toList());
    }

    @Test
    public void mistakesAreFound() throws Exception {
        Path dir = Files.createTempDirectory("pages");
        Files.writeString(dir.resolve("common.yaml"), "schemaVersion: 2\nelements:\n  Sign out: text=Sign out\n");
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
                  Pay: role=Pay now
                """);
        Files.writeString(dir.resolve("dupes.yaml"), "schemaVersion: 2\nelements:\n  A: id=a\n  A: id=b\n");

        String all = all(dir);
        Assert.assertTrue(all.contains("ERROR broken.yaml > Username: unknown locator prefix 'ccs=', did you mean 'css='?"), all);
        Assert.assertTrue(all.contains("ERROR broken.yaml > Password: invalid XPath"), all);
        Assert.assertTrue(all.contains("ERROR broken.yaml > Row: unclosed placeholder"), all);
        Assert.assertTrue(all.contains("ERROR broken.yaml > Empty: needs a locator"), all);
        Assert.assertTrue(all.contains("WARNING broken.yaml > Sign out: common.yaml has an element with the same name"), all);
        Assert.assertTrue(all.contains("WARNING broken.yaml > Save again: same locator as 'Save'"), all);
        Assert.assertTrue(all.contains("ERROR broken.yaml > Menu: shadow= needs host >> selector"), all);
        Assert.assertTrue(all.contains("ERROR broken.yaml > Pay: role= needs a role"), all);
        Assert.assertTrue(all.contains("ERROR broken.yaml: unknown key 'title'"), all);
        Assert.assertTrue(all.contains("WARNING broken.yaml: url should start with /"), all);
        Assert.assertTrue(all.contains("WARNING broken.yaml: no schemaVersion"), all);
        Assert.assertTrue(all.contains("ERROR dupes.yaml: duplicate name 'A'"), all);
        Assert.expectThrows(AssertionError.class, () -> PageFileValidator.assertValid(dir));
    }

    @Test
    public void version2PartsAreChecked() throws Exception {
        Path dir = Files.createTempDirectory("pages");
        Files.writeString(dir.resolve("checkout.yaml"), """
                schemaVersion: 2
                url: /checkout
                extends: [layout]
                frames:
                  payment: "xpath=//iframe["
                ready:
                  visible: [Pay button, Nothing here]
                  gone: [css=.spinner]
                elements:
                  Card: {kind: field, frame: billing, locators: name=card}
                  Pay button: {kind: button, locators: text=Pay, rules: {required: true}, data: pay}
                  Odd: {kind: widget, locators: id=odd}
                """);
        String all = all(dir);
        Assert.assertTrue(all.contains("ERROR checkout.yaml: extends 'layout', but there is no layout.yaml"), all);
        Assert.assertTrue(all.contains("ERROR checkout.yaml > frame payment: invalid XPath"), all);
        Assert.assertTrue(all.contains("ERROR checkout.yaml: ready.visible: 'Nothing here' is not an element of this page"), all);
        Assert.assertFalse(all.contains("ready.gone"), all);
        Assert.assertTrue(all.contains("ERROR checkout.yaml > Card: frame 'billing' is not in this page's frames"), all);
        Assert.assertTrue(all.contains("WARNING checkout.yaml > Pay button: rules on a button are not used"), all);
        Assert.assertTrue(all.contains("WARNING checkout.yaml > Pay button: data: on a button is not used"), all);
        Assert.assertTrue(all.contains("ERROR checkout.yaml > Odd: unknown kind 'widget'"), all);
    }

    @Test
    public void waitForIsChecked() throws Exception {
        Path dir = Files.createTempDirectory("pages");
        Files.writeString(dir.resolve("orders.yaml"), """
                schemaVersion: 2
                elements:
                  Saved message: id=saved
                  Save: {kind: button, locators: id=save, waitFor: api POST /api/orders}
                  Show: {kind: button, locators: id=show, waitFor: Saved message}
                  Load: {kind: button, locators: id=load, waitFor: gone css=.spinner}
                  Next: {kind: button, locators: id=next, waitFor: "url /orders/{id}"}
                  Typo: {kind: button, locators: id=typo, waitFor: visible Saved mesage}
                  Bad locator: {kind: button, locators: id=bad, waitFor: "gone xpath=//div["}
                  No url: {kind: button, locators: id=none, waitFor: api}
                """);
        String all = all(dir);
        Assert.assertTrue(all.contains("Typo: waitFor: 'Saved mesage' is not an element of this page"), all);
        Assert.assertTrue(all.contains("Bad locator: waitFor"), all);
        Assert.assertTrue(all.contains("No url: waitFor: api needs part of the request's url"), all);
        for (String fine : new String[] {"Save:", "Show:", "Load:", "Next:"}) {
            Assert.assertFalse(all.contains(fine), all);
        }
    }

    @Test
    public void elementsThatOnlyLookRightAreFlagged() throws Exception {
        Path dir = Files.createTempDirectory("pages");
        Files.writeString(dir.resolve("trips.yaml"), """
                schemaVersion: 2
                url: /trips
                elements:
                  Page body: tag=body
                  Password:
                    - id=login-password
                    - css=input[type='password']
                  Signing in… button: css=button[type='submit']
                  Trips heading: "xpath=//h1[normalize-space()='My trips']"
                """);
        Files.writeString(dir.resolve("login.yaml"), "schemaVersion: 2\nurl: /\nelements:\n  Password: css=input[type='password']\n");
        Files.writeString(dir.resolve("home.yaml"), "# placeholder: replaced by the first scan\nschemaVersion: 2\nurl: /\nelements:\n  Page body: tag=body\n");

        String all = all(dir);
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
                schemaVersion: 2
                url: /claims/4a3a463d-1ac1-420e-9ee0-b1a44d2ecbc9
                elements:
                  ClientVisit EC-2026-00002 heading: text=ClientVisit EC-2026-00002
                  Order 17 heading: "xpath=//h1[normalize-space()='Order 17']"
                  Add expense button: text=Add expense
                """);
        Files.writeString(dir.resolve("list.yaml"), "schemaVersion: 2\nurl: /claims\nelements:\n  Top 10 heading: text=Top 10\n");
        String all = all(dir);
        Assert.assertTrue(all.contains("WARNING claim.yaml > ClientVisit EC-2026-00002 heading: the text has a record number (EC-2026-00002)"), all);
        Assert.assertTrue(all.contains("WARNING claim.yaml > Order 17 heading: the text has a record number (17)"), all);
        Assert.assertFalse(all.contains("Add expense"), all);
        Assert.assertFalse(all.contains("Top 10"), "a plain number only counts on a page for one record: " + all);
    }

    @Test
    public void cssAttributeSelectorsAreNotPrefixes() throws Exception {
        Path dir = Files.createTempDirectory("pages");
        Files.writeString(dir.resolve("ok.yaml"), "schemaVersion: 2\nurl: /x\nelements:\n  Q: input[name=q]\n  B: \"[data-testid=save]\"\n");
        Assert.assertEquals(PageFileValidator.validate(dir), List.of());
    }
}
