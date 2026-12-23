package com.accelerator.model;

import org.testng.Assert;
import org.testng.annotations.Test;

import java.util.List;
import java.util.Map;

public class UrlPatternTest {

    @Test
    public void parametersAreNamesInBraces() {
        Assert.assertTrue(UrlPattern.isPattern("/orders/{id}"));
        Assert.assertFalse(UrlPattern.isPattern("/orders/${id}"), "${...} is a step value, not a parameter");
        Assert.assertFalse(UrlPattern.isPattern("/orders"));
        Assert.assertFalse(UrlPattern.isPattern(null));
        Assert.assertEquals(UrlPattern.names("/customers/{id}/orders/{id2}/{id}"), List.of("id", "id2"));
    }

    @Test
    public void fillTakesTheValuesAndNamesWhatIsMissing() {
        Assert.assertEquals(UrlPattern.fill("/orders/{id}?tab=2", Map.of("id", "17")::get), "/orders/17?tab=2");
        Assert.assertEquals(UrlPattern.fill("/a/{x}", Map.of("x", "$1\\y")::get), "/a/$1\\y");
        IllegalArgumentException e = Assert.expectThrows(IllegalArgumentException.class,
                () -> UrlPattern.fill("/customers/{id}/orders/{order}", Map.of("id", "5")::get));
        Assert.assertTrue(e.getMessage().contains("{order}"), e.getMessage());
    }

    @Test
    public void matchesAnyValueWhereAParameterIs() {
        Assert.assertTrue(UrlPattern.matches("/orders/{id}", "https://app.test/orders/17"));
        Assert.assertTrue(UrlPattern.matches("/orders/{id}", "https://app.test/orders/17?tab=2"));
        Assert.assertTrue(UrlPattern.matches("/orders/{id}/items", "https://app.test/orders/17/items"));
        Assert.assertFalse(UrlPattern.matches("/orders/{id}/items", "https://app.test/orders/17/items-archive"));
        Assert.assertFalse(UrlPattern.matches("/orders/{id}", "https://app.test/orders"));
        Assert.assertFalse(UrlPattern.matches("/orders/{id}", "https://app.test/customers/17"));
        // without parameters: the url's path is in the current url, as before
        Assert.assertTrue(UrlPattern.matches("/login?next=x", "https://app.test/login"));
        Assert.assertTrue(UrlPattern.matches("/login", "https://app.test/login.php"));
    }
}
