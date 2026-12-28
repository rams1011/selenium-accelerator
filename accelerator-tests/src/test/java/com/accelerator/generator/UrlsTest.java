package com.accelerator.generator;

import org.testng.Assert;
import org.testng.annotations.Test;

/** How the generator names pages and decides that two addresses are the same page. */
public class UrlsTest {

    @Test
    public void fragmentsAreDroppedUnlessTheyAreRoutes() {
        Assert.assertEquals(Urls.clean("https://a.test/x#top"), "https://a.test/x");
        Assert.assertEquals(Urls.clean("https://a.test/#/orders/17"), "https://a.test/#/orders/17");
        Assert.assertEquals(Urls.clean("https://a.test/#!/orders"), "https://a.test/#!/orders");
        Assert.assertEquals(Urls.clean("https://a.test/x"), "https://a.test/x");
    }

    @Test
    public void pageNames() {
        Assert.assertEquals(Urls.pageName("https://a.test/trips/new"), "Trips New");
        Assert.assertEquals(Urls.pageName("https://a.test/orders/17"), "Orders Details");
        Assert.assertEquals(Urls.pageName("https://a.test/claims/EC-2026-00002"), "Claims Details");
        Assert.assertEquals(Urls.pageName("https://a.test/"), "Home");
        Assert.assertEquals(Urls.pageName("https://a.test/index.html"), "Home");
        Assert.assertEquals(Urls.pageName("https://a.test/#/settings"), "Settings");
        Assert.assertEquals(Urls.pageName("https://a.test/admin/people.aspx"), "Admin People");
        Assert.assertEquals(Urls.pageName("https://a.test/my_leave-balance?tab=2"), "My Leave Balance");
        Assert.assertEquals(Urls.pageName("https://a.test/web/index.php/pim/addEmployee"), "Pim Add Employee");
        Assert.assertEquals(Urls.pageName("https://a.test/web/index.php/dashboard/index"), "Dashboard");
        Assert.assertEquals(Urls.pageName("https://a.test/web/index.php"), "Web");
        Assert.assertEquals(Urls.pageName("https://a.test/viewPDFList"), "View Pdf List");
        // what only names the id after it is left out, and "details" isn't said twice
        Assert.assertEquals(Urls.pageName("https://a.test/web/index.php/pim/viewPersonalDetails/empNumber/7"), "Pim View Personal Details");
        Assert.assertEquals(Urls.pageName("https://a.test/pim/viewDependents/empNumber/7"), "Pim View Dependents Details");
        Assert.assertEquals(Urls.pageName("https://a.test/orders/order_id/17"), "Orders Details");
        Assert.assertEquals(Urls.pageName("https://a.test/id/5"), "Details");
        Assert.assertEquals(Urls.pageName("https://a.test/empNumber"), "Emp Number");
        Assert.assertEquals(Urls.pageName("https://a.test/customers/5/orders/17"), "Customers Details Orders Details");
    }

    @Test
    public void addressesThatDifferOnlyByIdsAreOnePage() {
        Assert.assertEquals(Urls.key("https://a.test/trips/17?x=1"), "/trips/{id}");
        Assert.assertEquals(Urls.key("https://a.test/trips/18#top"), "/trips/{id}");
        Assert.assertEquals(Urls.key("https://a.test/#/orders/17"), "/#/orders/{id}");
        Assert.assertNotEquals(Urls.key("https://a.test/trips/new"), Urls.key("https://a.test/trips/17"));
    }

    @Test
    public void origins() {
        Assert.assertEquals(Urls.origin("https://a.test:8443/x?y=1"), "https://a.test:8443");
        Assert.assertEquals(Urls.origin("http://127.0.0.1:5000/"), "http://127.0.0.1:5000");
    }

    @Test
    public void signOutAndDownloadAddressesAreSkipped() {
        for (String url : new String[]{"/logout", "/sign-out", "/account/signout", "/report.pdf", "/items/delete/3", "/export.xlsx"}) {
            Assert.assertTrue(Urls.SKIP.matcher(url).find(), url);
        }
        for (String url : new String[]{"/orders", "/trips/17", "/reports"}) {
            Assert.assertFalse(Urls.SKIP.matcher(url).find(), url);
        }
    }

    @Test
    public void addressesRelativeToTheApplication() {
        Assert.assertEquals(Urls.relativeTo("https://a.test/orders?x=1", "https://a.test"), "/orders?x=1");
        Assert.assertEquals(Urls.relativeTo("https://a.test", "https://a.test"), "/");
        Assert.assertEquals(Urls.relativeTo("https://b.test/x", "https://a.test"), "https://b.test/x");
        Assert.assertEquals(Urls.relativeTo("https://a.test/x", null), "https://a.test/x");
        Assert.assertEquals(Urls.absolute("https://b.test/x"), "https://b.test/x");
        Assert.assertEquals(Urls.absolute("file:/tmp/x.html"), "file:/tmp/x.html");
    }

    @Test
    public void recordIdsBecomeParameters() {
        Assert.assertEquals(Urls.parameters("/orders/17"), "/orders/{id}");
        Assert.assertEquals(Urls.parameters("/customers/5/orders/TR-2026-00123?tab=2"), "/customers/{id}/orders/{id2}?tab=2");
        Assert.assertEquals(Urls.parameters("/#/orders/17"), "/#/orders/{id}");
        Assert.assertEquals(Urls.parameters("/orders/new"), "/orders/new");
        Assert.assertEquals(Urls.parameters("/"), "/");
        // a page file written with a pattern is the same page as the urls it stands for
        Assert.assertEquals(Urls.key("https://a.test" + Urls.parameters("/orders/17")), Urls.key("https://a.test/orders/18"));
    }

    @Test
    public void stateNames() {
        Assert.assertEquals(Explorer.stateName("Checkout", "Payment details"), "Checkout Payment details");
        Assert.assertEquals(Explorer.stateName("Checkout", "Checkout: step 2"), "Checkout step 2");
        Assert.assertEquals(Explorer.stateName("Wizard", "Delivery"), "Wizard Delivery");
    }

    @Test
    public void aStateIsAnotherPageWhenItsHeadingAndMostFieldsChange() {
        PageState details = new PageState("Your details", java.util.Set.of("name", "email"), "a");
        Assert.assertTrue(details.replacedBy(new PageState("Delivery", java.util.Set.of("address", "city"), "b")));
        Assert.assertFalse(details.replacedBy(new PageState("Delivery", java.util.Set.of("name", "email", "city"), "c")),
                "the fields are still there: a panel opened");
        Assert.assertFalse(details.replacedBy(new PageState("Your details", java.util.Set.of("address"), "d")),
                "same heading");
        Assert.assertFalse(details.replacedBy(new PageState("", java.util.Set.of(), "e")), "no heading");
    }
}
