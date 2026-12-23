package com.accelerator.model;

import org.testng.Assert;
import org.testng.annotations.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.xpath.XPathConstants;
import javax.xml.xpath.XPathFactory;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

public class LocatorTest {

    @Test
    public void prefixesAreRead() {
        Assert.assertEquals(Locator.parse("id=username"), new Locator(Locator.Strategy.ID, "username"));
        Assert.assertEquals(Locator.parse("partiallink=Sign").strategy(), Locator.Strategy.PARTIAL_LINK);
        Assert.assertEquals(Locator.parse("  text = Save ").value(), "Save");
        Assert.assertEquals(Locator.parse("//div[@id='x']").strategy(), Locator.Strategy.XPATH);
        Assert.assertEquals(Locator.parse("(//a)[2]").strategy(), Locator.Strategy.XPATH);
        // an '=' inside a CSS attribute selector is not a prefix
        Assert.assertEquals(Locator.parse("input[name=q]"), new Locator(Locator.Strategy.CSS, "input[name=q]"));
        Assert.assertTrue(Locator.isExplicit("role=button"));
        Assert.assertFalse(Locator.isExplicit("Login button"));
        Assert.assertThrows(IllegalArgumentException.class, () -> Locator.parse(" "));
        Assert.assertThrows(IllegalArgumentException.class, () -> Locator.parse("id="));
    }

    @Test
    public void everyStrategyCompilesToCssOrXpath() {
        Assert.assertEquals(Locator.parse("id=user name").compile().expression(), "*[id=\"user name\"]");
        Assert.assertEquals(Locator.parse("name=q\"x").compile().expression(), "*[name=\"q\\\"x\"]");
        Assert.assertEquals(Locator.parse("class=btn  primary").compile().expression(), ".btn.primary");
        Assert.assertEquals(Locator.parse("class=2col").compile().expression(), ".\\32 col");
        Assert.assertEquals(Locator.parse("tag=H1").compile().expression(), "h1");
        Assert.assertEquals(Locator.parse("link=Sign out").compile().expression(), "//a[normalize-space()='Sign out']");
        Assert.assertEquals(Locator.parse("text=It's").compile().kind(), Locator.Compiled.Kind.XPATH);
        Locator.Compiled shadow = Locator.parse("shadow=app-shell >> user-menu >> button").compile();
        Assert.assertEquals(shadow.kind(), Locator.Compiled.Kind.SHADOW);
        Assert.assertEquals(shadow.shadowPath(), List.of("app-shell", "user-menu", "button"));
        Assert.assertThrows(IllegalArgumentException.class, () -> Locator.parse("shadow=app-shell").compile());
        Assert.assertThrows(IllegalArgumentException.class, () -> Locator.parse("tag=h1 > a").compile());
        Assert.assertThrows(IllegalArgumentException.class, () -> Locator.parse("role=Button Pay").compile());
    }

    @Test
    public void xpathLiteralsHandleBothQuotes() {
        Assert.assertEquals(Locator.xpathLiteral("a"), "'a'");
        Assert.assertEquals(Locator.xpathLiteral("it's"), "\"it's\"");
        Assert.assertEquals(Locator.xpathLiteral("it's \"x\""), "concat('it',\"'\",'s \"x\"')");
    }

    private static final String PAGE = """
            <html><body>
              <button id="b1">Pay</button>
              <input id="b2" type="submit" value="Pay"/>
              <div id="b3" role="button" aria-label="Pay">$</div>
              <a id="l1" href="/pay">Pay</a>
              <a id="l2">Pay</a>
              <div id="d1" role="link">Pay</div>
              <label for="email">Email</label><input id="email" type="email"/>
              <label>Name <input id="name"/></label>
              <input id="pw" type="password" aria-label="Password"/>
              <span id="hint">Card number</span><input id="card" aria-labelledby="hint"/>
              <select id="country"><option>India</option></select>
              <select id="tags" multiple="multiple"><option>x</option></select>
              <h2 id="h">Orders</h2>
              <p id="t1"><span id="t2">It's done</span></p>
            </body></html>
            """;

    private static List<String> ids(String locator) throws Exception {
        Document doc = DocumentBuilderFactory.newInstance().newDocumentBuilder()
                .parse(new ByteArrayInputStream(PAGE.getBytes(StandardCharsets.UTF_8)));
        Locator.Compiled c = Locator.parse(locator).compile();
        Assert.assertEquals(c.kind(), Locator.Compiled.Kind.XPATH, locator);
        NodeList nodes = (NodeList) XPathFactory.newInstance().newXPath().evaluate(c.expression(), doc, XPathConstants.NODESET);
        List<String> out = new ArrayList<>();
        for (int i = 0; i < nodes.getLength(); i++) {
            out.add(((Element) nodes.item(i)).getAttribute("id"));
        }
        return out;
    }

    @Test
    public void rolesMatchExplicitAndImplicitRolesWithTheirName() throws Exception {
        Assert.assertEquals(ids("role=button[name='Pay']"), List.of("b1", "b2", "b3"));
        Assert.assertEquals(ids("role=link[name=\"Pay\"]"), List.of("l1", "d1"));
        Assert.assertEquals(ids("role=textbox[name='Email']"), List.of("email"));
        Assert.assertEquals(ids("role=textbox[name='Name']"), List.of("name"));
        Assert.assertEquals(ids("role=textbox[name='Card number']"), List.of("card"));
        Assert.assertEquals(ids("role=textbox[name=Password]"), List.of(), "a password field has no role");
        Assert.assertEquals(ids("role=combobox"), List.of("country"));
        Assert.assertEquals(ids("role=listbox"), List.of("tags"));
        Assert.assertEquals(ids("role=heading[name='Orders']"), List.of("h"));
    }

    @Test
    public void textLocatorsFindTheDeepestElement() throws Exception {
        Assert.assertEquals(ids("text=It's done"), List.of("t2"));
        Assert.assertEquals(ids("contains=done"), List.of("t2"));
        Assert.assertEquals(ids("link=Pay"), List.of("l1", "l2"));
        Assert.assertEquals(ids("partialLink=Pa"), List.of("l1", "l2"));
    }
}
