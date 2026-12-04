package com.accelerator.generator;

import org.testng.Assert;
import org.testng.annotations.Test;

import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

public class CodeGeneratorTest {

    @Test
    public void namesBecomeJavaIdentifiers() {
        Assert.assertEquals(CodeGenerator.identifier("Travel billable to client?", false), "travelBillableToClient");
        Assert.assertEquals(CodeGenerator.identifier("1 Trip and business case", true), "E1TripAndBusinessCase");
        Assert.assertEquals(CodeGenerator.identifier("Class", false), "classElement");
        Assert.assertEquals(CodeGenerator.identifier("PNR number", false), "pnrNumber");
        Assert.assertEquals(CodeGenerator.kind("Login button"), new String[]{"Login", "CLICK"});
        Assert.assertEquals(CodeGenerator.kind("Hotel needed checkbox"), new String[]{"Hotel needed", "CHECK"});
        Assert.assertEquals(CodeGenerator.kind("Form error"), new String[]{"Form error", "READ"});
        Assert.assertEquals(CodeGenerator.kind("Username"), new String[]{"Username", "FIELD"});
        Assert.assertEquals(CodeGenerator.kind("Table"), new String[]{"Table", "READ"});
    }

    @Test
    public void everySamplePageGivesACompilablePageObjectAndAFeature() throws Exception {
        Path out = Files.createTempDirectory("codegen");
        int exit = CodeGenerator.run(new String[]{"--code", "src/test/resources/pages", "--package", "gen.pages",
                "--java-out", out.resolve("java").toString(), "--feature", "--feature-out", out.resolve("features").toString(),
                "--test"});
        Assert.assertEquals(exit, 0);

        List<Path> sources;
        try (Stream<Path> s = Files.walk(out.resolve("java"))) {
            sources = s.filter(p -> p.toString().endsWith(".java")).toList();
        }
        Assert.assertTrue(sources.size() >= 8, "one class per page file: " + sources);
        String login = Files.readString(out.resolve("java/gen/pages/LoginPageBase.java"));
        Assert.assertTrue(login.contains("public abstract class LoginPageBase extends BasePage"), login);
        Assert.assertTrue(login.contains("protected final SmartElement loginButton = element(\"Login button\");"), login);
        Assert.assertTrue(login.contains("public LoginPage clickLogin()"), login);
        Assert.assertTrue(login.contains("public LoginPage enterUsername(String value)"), login);
        Assert.assertTrue(login.contains("public String usernameValue()"), login);
        Assert.assertTrue(login.contains("return \"Login\";"), login);
        Assert.assertTrue(login.contains("public LoginPage waitUntilLoaded()") && login.contains("protected void onOpened()"), login);
        Assert.assertEquals(Files.readString(out.resolve("java/gen/pages/LoginPage.java")).trim().lines().filter(l -> l.startsWith("public class")).toList(),
                List.of("public class LoginPage extends LoginPageBase {"));

        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        List<String> args = new ArrayList<>(List.of("-d", out.resolve("classes").toString(), "-cp", System.getProperty("java.class.path")));
        sources.forEach(p -> args.add(p.toString()));
        ByteArrayOutputStream errors = new ByteArrayOutputStream();
        int compiled = compiler.run(null, null, errors, args.toArray(String[]::new));
        Assert.assertEquals(compiled, 0, "generated page objects compile:\n" + errors);

        Assert.assertTrue(Files.exists(out.resolve("java/gen/pages/CommonPageBase.java")), "common.yaml becomes CommonPage");
        Assert.assertTrue(login.contains("public CommonPage common()"), login);
        String test = Files.readString(out.resolve("java/gen/tests/LoginTest.java"));
        Assert.assertTrue(test.contains("public class LoginTest extends BaseTest") && test.contains("LoginPage page = new LoginPage().open();"), test);

        String feature = Files.readString(out.resolve("features/login.feature"));
        Assert.assertTrue(feature.contains("Given I am on the \"Login\" page"), feature);
        Assert.assertTrue(feature.contains("| Username"), feature);
        Assert.assertTrue(feature.contains("And I click \"Login button\""), feature);
    }

    @Test
    public void existingFilesAreKept() throws Exception {
        Path out = Files.createTempDirectory("codegen");
        Path target = out.resolve("gen/pages/LoginPage.java");
        Files.createDirectories(target.getParent());
        Files.writeString(target, "// mine");
        CodeGenerator.run(new String[]{"--code", "src/test/resources/pages/login.yaml", "--package", "gen.pages",
                "--java-out", out.toString()});
        Assert.assertEquals(Files.readString(target), "// mine");
        Assert.assertTrue(Files.exists(out.resolve("gen/pages/LoginPageBase.java")), "the generated base is always written");
    }

    @Test
    public void theBaseFollowsThePageFileAndYourClassIsKept() throws Exception {
        Path pages = Files.createTempDirectory("pages");
        Path out = Files.createTempDirectory("codegen");
        Path yaml = pages.resolve("orders-details.yaml");
        Files.writeString(yaml, "url: /orders/17\nelements:\n  Status:\n    - id=status\n");
        String[] args = {"--code", yaml.toString(), "--package", "gen.pages", "--java-out", out.toString()};
        CodeGenerator.run(args);
        Path own = out.resolve("gen/pages/OrdersDetailsPage.java");
        Files.writeString(own, Files.readString(own).replace("{\n}", "{\n    // mine\n}"));

        Files.writeString(yaml, "url: /orders/17\nelements:\n  Status:\n    - id=status\n  Gift wrap checkbox:\n    - id=gift\n");
        CodeGenerator.run(args);
        String base = Files.readString(out.resolve("gen/pages/OrdersDetailsPageBase.java"));
        Assert.assertTrue(base.contains("public boolean isGiftWrap()"), "new element in the base: " + base);
        Assert.assertTrue(Files.readString(own).contains("// mine"), "your class is kept");
    }

    @Test
    public void gettersLoadedCheckAndOpenForARecord() throws Exception {
        CodeGenerator.Page page = new CodeGenerator.Page("Orders Details", "orders-details", "/shop/orders/17/items?tab=2", List.of(
                element("Order 17 heading", "text=Order 17"),
                element("Back link", "css=main > div:nth-of-type(1) > a"),
                element("Error message", "id=error"),
                element("Note", "id=note"),
                element("Size dropdown", "id=size"),
                element("Gift wrap checkbox", "id=gift"),
                element("Express radio", "id=express")));
        String code = CodeGenerator.javaClass(page, "gen.pages", "OrdersDetailsPageBase", "OrdersDetailsPage");
        Assert.assertTrue(code.contains("public String noteValue() {\n        return note.getValue();"), code);
        Assert.assertTrue(code.contains("public String sizeValue() {\n        return sizeDropdown.selectedText();"), code);
        Assert.assertTrue(code.contains("public boolean isGiftWrap() {\n        return giftWrapCheckbox.isSelected();"), code);
        Assert.assertTrue(code.contains("public boolean isExpress()"), code);
        Assert.assertTrue(code.contains("if (!note.isDisplayed(ConfigManager.explicitTimeout()))"),
                "the first stable element: not the record's heading, the positional link or the message: " + code);
        CodeGenerator.Page claim = new CodeGenerator.Page("Claim", "claim", "/claims/17", List.of(
                element("ClientVisit EC-2026-00002 heading", "text=ClientVisit EC-2026-00002"),
                element("Add expense button", "text=Add expense"),
                element("Category dropdown", "id=category")));
        Assert.assertEquals(CodeGenerator.anchor(claim).name(), "Add expense button", "page elements before dialog fields");
        // the page's own h1 wins over <body> and header links, which a sign-in screen has too
        CodeGenerator.Page entities = new CodeGenerator.Page("Entities", "entities", "/admin/entities", List.of(
                element("Page body", "tag=body"),
                element("Home link", "css=a[aria-label='Home']"),
                element("Sign out button", "text=Sign out"),
                element("Legal entities heading", "xpath=//h1[normalize-space()='Legal entities']", "css=main > div > h1"),
                element("About entities heading", "text=About entities")));
        Assert.assertEquals(CodeGenerator.anchor(entities).name(), "Legal entities heading");
        CodeGenerator.Page noH1 = new CodeGenerator.Page("Plain", "plain", "/plain", List.of(
                element("Page body", "tag=body"), element("Search", "id=q")));
        Assert.assertEquals(CodeGenerator.anchor(noH1).name(), "Search", "not <body>, which every page has");
        CodeGenerator.Page onlyBody = new CodeGenerator.Page("Home", "home", "/", List.of(element("Page body", "tag=body")));
        Assert.assertEquals(CodeGenerator.anchor(onlyBody).name(), "Page body", "still a loaded check when nothing else");
        Assert.assertTrue(code.contains("public OrdersDetailsPage open(String id) {\n        return openPath(\"/shop/orders/\" + id + \"/items?tab=2\");"), code);
        Assert.assertTrue(code.contains("return self();"), code);

        String placeholders = CodeGenerator.javaClass(new CodeGenerator.Page("Trip", "trip", "/#/trips/${tripNo}", List.of()), "p", "TripPage", "TripPage");
        Assert.assertTrue(placeholders.contains("public TripPage open(String tripNo) {\n        return openPath(path().replace(\"${tripNo}\", tripNo));"), placeholders);
        String hash = CodeGenerator.javaClass(new CodeGenerator.Page("Trip", "trip", "/#/trips/TR-2026-00123", List.of()), "p", "TripPage", "TripPage");
        Assert.assertTrue(hash.contains("return openPath(\"/#/trips/\" + id);"), hash);
        Assert.assertTrue(hash.contains("return this;") || !hash.contains("self()"), "one class: no self()");
        String plain = CodeGenerator.javaClass(new CodeGenerator.Page("Trips", "trips", "/trips", List.of()), "p", "TripsPage", "TripsPage");
        Assert.assertFalse(plain.contains("open(String"), plain);
    }

    @Test
    public void linksPlaceholdersAndInputKinds() {
        CodeGenerator.Page orders = new CodeGenerator.Page("Orders", "orders", "/orders", List.of());
        CodeGenerator.Page order = new CodeGenerator.Page("Order", "order", "/orders/17", List.of(
                withAttrs(element("Back to orders link", "text=Back to orders"), Map.of("href", "/orders/", "tag", "a")),
                withAttrs(element("This order link", "text=This order"), Map.of("href", "/orders/18", "tag", "a")),
                element("Remove item button", "xpath=//tr[td='${item}']//button"),
                element("Quantity", "xpath=//tr[td='${item}']//input"),
                withAttrs(element("Deliver on", "id=deliver"), Map.of("type", "date", "tag", "input")),
                withAttrs(element("Receipt", "id=receipt"), Map.of("type", "file", "tag", "input")),
                element("Items table", "css=table.items"),
                element("Saved message", "css=.alert")));
        CodeGenerator.Page linked = CodeGenerator.withLinks(order, List.of(orders, order), false, c -> true);
        String code = CodeGenerator.javaClass(linked, "gen.pages", "OrderPageBase", "OrderPage");
        Assert.assertTrue(code.contains("public OrdersPage clickBackToOrders() {\n        backToOrdersLink.click();\n"
                + "        return new OrdersPage().whenLoaded();"), code);
        Assert.assertTrue(code.contains("public OrderPage clickThisOrder() {"), "a link to the same page returns it: " + code);
        Assert.assertTrue(code.contains("public OrderPage clickRemoveItem(String item) {\n        removeItemButton(item).click();"), code);
        Assert.assertTrue(code.contains("public OrderPage enterQuantity(String item, String value)"), code);
        Assert.assertTrue(code.contains("public OrderPage enterDeliverOn(LocalDate date) {\n        this.deliverOn.setValue(date.toString());"), code);
        // a field called "Date" is not hidden by the parameter of the same name
        CodeGenerator.Page dated = new CodeGenerator.Page("Claim", "claim", "/claim",
                List.of(withAttrs(element("Date", "id=date"), Map.of("type", "date"))));
        Assert.assertTrue(CodeGenerator.javaClass(dated, "p", "ClaimPage", "ClaimPage").contains("this.date.setValue(date.toString());"));
        Assert.assertTrue(code.contains("public OrderPage uploadReceipt(Path file)") && !code.contains("enterReceipt"), code);
        Assert.assertTrue(code.contains("public WebTable itemsTable() {\n        return new WebTable(itemsTable.by());"), code);
        Assert.assertTrue(code.contains("public boolean isSavedDisplayed()"), code);
        Assert.assertTrue(code.contains("import java.time.LocalDate;") && code.contains("import java.nio.file.Path;")
                && code.contains("import com.accelerator.components.WebTable;"), code);

        String feature = CodeGenerator.feature(order);
        Assert.assertTrue(feature.contains("I set the value \"<yyyy-mm-dd>\" into \"Deliver on\""), feature);
        Assert.assertTrue(feature.contains("Then \"Saved message\" should contain the text"), feature);
    }

    @Test
    public void aNameWithoutAKindWordUsesTheTag() {
        Assert.assertEquals(CodeGenerator.tagOf("tag=body"), "body");
        Assert.assertEquals(CodeGenerator.tagOf("css=main"), "main");
        Assert.assertEquals(CodeGenerator.tagOf("id=username"), "");
        Assert.assertEquals(CodeGenerator.tagOf("css=input#q"), "");
        Assert.assertEquals(CodeGenerator.byTag("body", Map.of()), CodeGenerator.Kind.READ);
        Assert.assertEquals(CodeGenerator.byTag("", Map.of()), CodeGenerator.Kind.FIELD);
        Assert.assertEquals(CodeGenerator.byTag("input", Map.of()), CodeGenerator.Kind.FIELD);
        Assert.assertEquals(CodeGenerator.byTag("select", Map.of()), CodeGenerator.Kind.SELECT);
        Assert.assertEquals(CodeGenerator.byTag("div", Map.of("contenteditable", "true")), CodeGenerator.Kind.FIELD);
        Assert.assertEquals(CodeGenerator.byTag("div", Map.of("role", "combobox")), CodeGenerator.Kind.FIELD);
    }

    private static CodeGenerator.Element withAttrs(CodeGenerator.Element e, Map<String, String> attrs) {
        return new CodeGenerator.Element(e.name(), e.base(), e.kind(), e.placeholders(), e.locators(), attrs);
    }

    private static CodeGenerator.Element element(String name, String... locators) {
        String[] kind = CodeGenerator.kind(name);
        java.util.Set<String> placeholders = new java.util.LinkedHashSet<>();
        for (String l : locators) {
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\$\\{(\\w+)}").matcher(l);
            while (m.find()) {
                placeholders.add(m.group(1));
            }
        }
        return new CodeGenerator.Element(name, kind[0], CodeGenerator.Kind.valueOf(kind[1]), List.copyOf(placeholders), List.of(locators));
    }

    @Test
    public void crawlNamesAndKeys() {
        Assert.assertEquals(Crawler.pageName("http://x.test/trips/new"), "Trips New");
        Assert.assertEquals(Crawler.pageName("http://x.test/orders/17"), "Orders Details");
        Assert.assertEquals(Crawler.pageName("http://x.test/"), "Home");
        Assert.assertEquals(Crawler.pageName("http://x.test/my_profile.html"), "My Profile");
        Assert.assertEquals(Crawler.key("http://x.test/orders/17?tab=2#top"), Crawler.key("http://x.test/orders/18"));
        Assert.assertEquals(Crawler.key("http://x.test/trips/TR-2026-00123"), Crawler.key("http://x.test/trips/TR-2026-00124"));
        // hash routes are pages; other fragments are not
        Assert.assertEquals(Crawler.clean("http://x.test/#top"), "http://x.test/");
        Assert.assertEquals(Crawler.clean("http://x.test/#/orders"), "http://x.test/#/orders");
        Assert.assertNotEquals(Crawler.key("http://x.test/#/orders"), Crawler.key("http://x.test/#/settings"));
        Assert.assertEquals(Crawler.key("http://x.test/#!/orders/17"), Crawler.key("http://x.test/#!/orders/18"));
        Assert.assertEquals(Crawler.pageName("http://x.test/index.html#/settings/billing"), "Settings Billing");
    }

    @Test
    public void destructiveWordsAreRecognised() {
        java.util.regex.Pattern p = java.util.regex.Pattern.compile("\\b(" + Crawler.DESTRUCTIVE + ")\\b",
                java.util.regex.Pattern.CASE_INSENSITIVE);
        for (String risky : new String[]{"Delete account", "Sign out", "Log out", "Submit request", "Pay now",
                "Approve", "Save changes", "Cancel trip", "Download report"}) {
            Assert.assertTrue(p.matcher(risky).find(), risky);
        }
        for (String fine : new String[]{"Orders", "Preferences", "Help", "Open order 17", "Next", "Filters"}) {
            Assert.assertFalse(p.matcher(fine).find(), fine);
        }
    }
}
