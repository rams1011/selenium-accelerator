package com.accelerator.bdd.repository;

import org.openqa.selenium.By;
import org.testng.Assert;
import org.testng.annotations.Test;

public class LocatorParserTest {

    @Test
    public void prefixesBecomeTheMatchingBy() {
        Assert.assertEquals(LocatorParser.parse("id=username"), By.id("username"));
        Assert.assertEquals(LocatorParser.parse("name = q"), By.name("q"));
        Assert.assertEquals(LocatorParser.parse("css=button.primary"), By.cssSelector("button.primary"));
        Assert.assertEquals(LocatorParser.parse("xpath=//a[1]"), By.xpath("//a[1]"));
        Assert.assertEquals(LocatorParser.parse("link=Sign out"), By.linkText("Sign out"));
        Assert.assertEquals(LocatorParser.parse("partialLink=Sign"), By.partialLinkText("Sign"));
        Assert.assertEquals(LocatorParser.parse("class=btn"), By.className("btn"));
        Assert.assertEquals(LocatorParser.parse("tag=h1"), By.tagName("h1"));
    }

    @Test
    public void bareValuesAreXpathOrCss() {
        Assert.assertEquals(LocatorParser.parse("//div[@id='x']"), By.xpath("//div[@id='x']"));
        Assert.assertEquals(LocatorParser.parse("(//li)[2]"), By.xpath("(//li)[2]"));
        Assert.assertEquals(LocatorParser.parse("input[name=q]"), By.cssSelector("input[name=q]"));
        Assert.assertEquals(LocatorParser.parse("#main"), By.cssSelector("#main"));
    }

    @Test
    public void textLocatorsFindTheDeepestElement() {
        String xpath = LocatorParser.parse("text=Save").toString();
        Assert.assertTrue(xpath.contains("normalize-space()='Save'"), xpath);
        Assert.assertTrue(xpath.contains("not(*["), "deepest element only: " + xpath);
        Assert.assertTrue(LocatorParser.parse("contains=Welcome").toString().contains("contains(normalize-space(),'Welcome')"));
    }

    @Test
    public void quotesInTextAreEscaped() {
        Assert.assertEquals(LocatorParser.xpathLiteral("plain"), "'plain'");
        Assert.assertEquals(LocatorParser.xpathLiteral("it's"), "\"it's\"");
        Assert.assertEquals(LocatorParser.xpathLiteral("it's \"x\""), "concat('it',\"'\",'s \"x\"')");
    }

    @Test
    public void shadowLocatorsWalkShadowRoots() {
        By by = LocatorParser.parse("shadow=app-shell >> user-menu >> button.sign-out");
        Assert.assertTrue(by instanceof ShadowBy);
        Assert.assertEquals(by.toString(), "By.shadow: app-shell >> user-menu >> button.sign-out");
        Assert.expectThrows(IllegalArgumentException.class, () -> LocatorParser.parse("shadow=only-host"));
    }

    @Test
    public void explicitLocatorsAreRecognised() {
        Assert.assertTrue(LocatorParser.isExplicitLocator("css=.x"));
        Assert.assertTrue(LocatorParser.isExplicitLocator("shadow=a >> b"));
        Assert.assertTrue(LocatorParser.isExplicitLocator("//button"));
        Assert.assertFalse(LocatorParser.isExplicitLocator("Login button"));
        Assert.assertFalse(LocatorParser.isExplicitLocator("Travel billable to client? dropdown"));
    }
}
