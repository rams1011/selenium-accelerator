package com.accelerator.locator;

import org.openqa.selenium.By;
import org.testng.Assert;
import org.testng.annotations.Test;

public class LocatorParserTest {

    private static By compiled(String locator) {
        By by = LocatorParser.parse(locator);
        Assert.assertTrue(by instanceof LocatorBy, by.getClass().getName());
        return ((LocatorBy) by).compiled();
    }

    @Test
    public void everyPrefixBecomesCssOrXpath() {
        Assert.assertEquals(compiled("id=username"), By.cssSelector("*[id=\"username\"]"));
        Assert.assertEquals(compiled("name = q"), By.cssSelector("*[name=\"q\"]"));
        Assert.assertEquals(compiled("css=button.primary"), By.cssSelector("button.primary"));
        Assert.assertEquals(compiled("xpath=//a[1]"), By.xpath("//a[1]"));
        Assert.assertEquals(compiled("link=Sign out"), By.xpath("//a[normalize-space()='Sign out']"));
        Assert.assertEquals(compiled("partialLink=Sign"), By.xpath("//a[contains(normalize-space(),'Sign')]"));
        Assert.assertEquals(compiled("class=btn"), By.cssSelector(".btn"));
        Assert.assertEquals(compiled("tag=h1"), By.cssSelector("h1"));
        Assert.assertTrue(compiled("role=button[name='Pay']").toString().startsWith("By.xpath: //*[(@role='button'"));
    }

    @Test
    public void locatorsPrintAsWrittenInThePageFile() {
        Assert.assertEquals(LocatorParser.parse("id=username").toString(), "id=username");
        Assert.assertEquals(LocatorParser.parse("#main").toString(), "css=#main");
        Assert.assertEquals(LocatorParser.parse("id=a"), LocatorParser.parse("id = a"));
        Assert.assertTrue(LocatorParser.parse("id=a") instanceof By.Remotable);
        Assert.assertFalse(LocatorParser.parse("shadow=app-shell >> button") instanceof By.Remotable,
                "a shadow chain must not be sent as one remote call");
    }

    @Test
    public void bareValuesAreXpathOrCss() {
        Assert.assertEquals(compiled("//div[@id='x']"), By.xpath("//div[@id='x']"));
        Assert.assertEquals(compiled("(//li)[2]"), By.xpath("(//li)[2]"));
        Assert.assertEquals(compiled("input[name=q]"), By.cssSelector("input[name=q]"));
        Assert.assertEquals(compiled("#main"), By.cssSelector("#main"));
    }

    @Test
    public void textLocatorsFindTheDeepestElement() {
        String xpath = compiled("text=Save").toString();
        Assert.assertTrue(xpath.contains("normalize-space()='Save'"), xpath);
        Assert.assertTrue(xpath.contains("not(*["), "deepest element only: " + xpath);
        Assert.assertTrue(compiled("contains=Welcome").toString().contains("contains(normalize-space(),'Welcome')"));
    }

    @Test
    public void quotesInTextAreEscaped() {
        Assert.assertEquals(LocatorParser.xpathLiteral("plain"), "'plain'");
        Assert.assertEquals(LocatorParser.xpathLiteral("it's"), "\"it's\"");
        Assert.assertEquals(LocatorParser.xpathLiteral("it's \"x\""), "concat('it',\"'\",'s \"x\"')");
    }

    @Test
    public void shadowLocatorsWalkShadowRoots() {
        By by = compiled("shadow=app-shell >> user-menu >> button.sign-out");
        Assert.assertTrue(by instanceof ShadowBy);
        Assert.assertEquals(by.toString(), "By.shadow: app-shell >> user-menu >> button.sign-out");
        Assert.expectThrows(IllegalArgumentException.class, () -> LocatorParser.parse("shadow=only-host"));
    }

    @Test
    public void explicitLocatorsAreRecognised() {
        Assert.assertTrue(LocatorParser.isExplicitLocator("css=.x"));
        Assert.assertTrue(LocatorParser.isExplicitLocator("shadow=a >> b"));
        Assert.assertTrue(LocatorParser.isExplicitLocator("role=button"));
        Assert.assertTrue(LocatorParser.isExplicitLocator("//button"));
        Assert.assertFalse(LocatorParser.isExplicitLocator("Login button"));
        Assert.assertFalse(LocatorParser.isExplicitLocator("Travel billable to client? dropdown"));
    }
}
