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
    public void cssAttributeSelectorsAreNotPrefixes() throws Exception {
        Path dir = Files.createTempDirectory("pages");
        Files.writeString(dir.resolve("ok.yaml"), "url: /x\nelements:\n  Q: input[name=q]\n  B: \"[data-testid=save]\"\n");
        Assert.assertEquals(PageFileValidator.validate(dir), List.of());
    }
}
