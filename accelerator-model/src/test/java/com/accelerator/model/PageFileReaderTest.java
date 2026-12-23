package com.accelerator.model;

import org.testng.Assert;
import org.testng.annotations.Test;

import java.util.List;
import java.util.Map;

public class PageFileReaderTest {

    @Test
    public void version1FilesAreReadAsTheShortForm() {
        PageModel page = PageFileReader.read("Login", """
                url: /login
                elements:
                  Username: id=username
                  Login button:
                    - css=button[type='submit']
                    - text=Login
                """, "login.yaml");
        Assert.assertEquals(page.schemaVersion(), 1);
        Assert.assertEquals(page.file(), "login");
        Assert.assertEquals(page.url(), "/login");
        Assert.assertEquals(page.locators("Login button"), List.of("css=button[type='submit']", "text=Login"));
        Assert.assertTrue(page.element("Username").orElseThrow().isShortForm());
    }

    @Test
    public void version2HasFramesReadyExtendsAndLongFormElements() {
        PageModel page = PageFileReader.read("Checkout", """
                schemaVersion: 2
                url: /checkout/{id}
                extends: common
                frames:
                  payment: css=iframe#stripe
                ready:
                  visible: Pay button
                  gone: [css=.spinner]
                elements:
                  Email field:
                    kind: field
                    locators: [id=email, name=email]
                    rules: {required: true, minLength: 5, maxLength: 50, pattern: "^.+@.+$"}
                    data: email
                  Card number:
                    kind: field
                    frame: payment
                    locators: name=cardnumber
                  Country dropdown:
                    kind: dropdown
                    locators: id=country
                    rules: {options: [IN, US, 44]}
                  Pay button:
                    locators: [text=Pay]
                    waitFor: api /api/orders
                """, "checkout.yaml");
        Assert.assertEquals(page.schemaVersion(), 2);
        Assert.assertEquals(page.extendsPages(), List.of("common"));
        Assert.assertEquals(page.frames(), Map.of("payment", "css=iframe#stripe"));
        Assert.assertEquals(page.ready().visible(), List.of("Pay button"));
        Assert.assertEquals(page.ready().gone(), List.of("css=.spinner"));
        ElementModel email = page.element("Email field").orElseThrow();
        Assert.assertEquals(email.kind(), Kind.FIELD);
        Assert.assertTrue(email.rules().isRequired());
        Assert.assertEquals(email.rules().maxLength(), Integer.valueOf(50));
        Assert.assertEquals(email.data(), "email");
        Assert.assertFalse(email.isShortForm());
        Assert.assertEquals(page.element("Card number").orElseThrow().frame(), "payment");
        Assert.assertEquals(page.element("Country dropdown").orElseThrow().rules().options(), List.of("IN", "US", "44"));
        Assert.assertEquals(page.element("Pay button").orElseThrow().waitFor(), "api /api/orders");
    }

    private static String error(String yaml) {
        try {
            PageFileReader.read("X", yaml, "x.yaml");
        } catch (PageFileReader.PageFileException e) {
            return e.getMessage();
        }
        throw new AssertionError("no error for:\n" + yaml);
    }

    @Test
    public void mistakesAreRefusedWithFileAndElement() {
        Assert.assertTrue(error("title: X\n").startsWith("x.yaml: unknown key 'title'"));
        Assert.assertTrue(error("schemaVersion: 3\n").contains("newer than this accelerator reads"));
        Assert.assertTrue(error("elements:\n  A: {kind: field}\n").startsWith("x.yaml > A: needs locators:"));
        Assert.assertTrue(error("elements:\n  A: {locators: id=a, kind: widget}\n").contains("unknown kind 'widget'"));
        Assert.assertTrue(error("elements:\n  A: {locators: id=a, frame: pay}\n").contains("frame 'pay' is not in this page's frames"));
        Assert.assertTrue(error("elements:\n  A: {locators: id=a, rules: {max_length: 3}}\n").contains("unknown rule 'max_length'"));
        Assert.assertTrue(error("elements:\n  A: {locators: id=a, rules: {minLength: 5, maxLength: 3}}\n").contains("more than maxLength"));
        Assert.assertTrue(error("elements:\n  A: {locators: id=a, rules: {pattern: '[a-'}}\n").contains("not a valid regular expression"));
        Assert.assertTrue(error("elements:\n  A: []\n").contains("needs at least one locator"));
        Assert.assertTrue(error("elements:\n  A: id=a\n  A: id=b\n").contains("duplicate name 'A'"));
        Assert.assertTrue(error("ready: {shown: [A]}\n").contains("unknown key 'ready.shown'"));
        Assert.assertTrue(error("engine: fast\n").contains("engine is smart or standard, not 'fast'"));
        Assert.assertTrue(error("elements:\n  A: {locators: id=a, engine: fast}\n").startsWith("x.yaml > A: engine is smart or standard"));
    }

    @Test
    public void theEngineIsReadForThePageAndForOneElement() {
        PageModel page = PageFileReader.read("X", "engine: standard\nelements:\n  A: id=a\n  B: {locators: id=b, engine: smart}\n", "x.yaml");
        Assert.assertEquals(page.engine(), "standard");
        Assert.assertNull(page.elements().get("A").engine());
        Assert.assertEquals(page.elements().get("B").engine(), "smart");
        Assert.assertFalse(page.elements().get("B").isShortForm());
    }

    @Test
    public void anEmptyFileIsAnEmptyPage() {
        PageModel page = PageFileReader.read("Common", "", "common.yaml");
        Assert.assertTrue(page.elements().isEmpty());
        Assert.assertEquals(PageModel.fileName("  Secure   Area "), "secure-area");
    }
}
