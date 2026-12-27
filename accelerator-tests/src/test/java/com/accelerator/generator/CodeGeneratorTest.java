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

    /** Sets system properties for the length of {@code body} (the suite's LocalSiteSetup sets auth.* too). */
    private static void withProperties(Map<String, String> props, ThrowingRunnable body) throws Exception {
        Map<String, String> old = new java.util.HashMap<>();
        props.forEach((k, v) -> {
            old.put(k, System.getProperty(k));
            System.setProperty(k, v);
        });
        try {
            body.run();
        } finally {
            old.forEach((k, v) -> {
                if (v == null) {
                    System.clearProperty(k);
                } else {
                    System.setProperty(k, v);
                }
            });
        }
    }

    private interface ThrowingRunnable {
        void run() throws Exception;
    }

    private static final Map<String, String> SAMPLE_SIGN_IN = Map.of("auth.page", "Login", "auth.username", "Username",
            "auth.password", "Password", "auth.submit", "Login button", "auth.signed.in", "Secure Area > Logout button");

    @Test
    public void anOptionWithoutItsValueSaysSo() {
        for (String option : List.of("--package", "--java-out", "--feature-out", "--test-package")) {
            IllegalArgumentException e = Assert.expectThrows(IllegalArgumentException.class,
                    () -> CodeGenerator.run(new String[]{"--code", option}));
            Assert.assertTrue(e.getMessage().contains(option), e.getMessage());
        }
    }

    @Test
    public void everySamplePageGivesACompilablePageObjectAndAFeature() throws Exception {
        withProperties(SAMPLE_SIGN_IN, this::samplePages);
    }

    private void samplePages() throws Exception {
        Path out = Files.createTempDirectory("codegen");
        // no folder: the project's page files
        int exit = CodeGenerator.run(new String[]{"--code", "--package", "gen.pages",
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
        Assert.assertTrue(login.contains("protected final PageElement loginButton = element(\"Login button\");"), login);
        Assert.assertTrue(login.contains("public LoginPage clickLogin()"), login);
        Assert.assertTrue(login.contains("public LoginPage fillUsername(String value)"), login);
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
        // the sign-in page (auth.page) starts signed out and gets a sign-in test; the other pages sign in first
        Assert.assertTrue(test.contains("public void validCredentialsSignIn()"), test);
        Assert.assertTrue(test.contains("page.fillUsername(user.username())") && test.contains(".fillPassword(user.password())")
                && test.contains(".clickLogin();"), test);
        Assert.assertTrue(test.contains("new com.accelerator.auth.FormSignIn().isSignedIn(driver())"), test);
        String secure = Files.readString(out.resolve("java/gen/tests/SecureAreaTest.java"));
        Assert.assertTrue(secure.contains("import com.accelerator.base.SignedInTest;")
                && secure.contains("public class SecureAreaTest extends SignedInTest"), secure);
        Assert.assertFalse(secure.contains("validCredentialsSignIn"), secure);

        String feature = Files.readString(out.resolve("features/login.feature"));
        Assert.assertTrue(feature.contains("Given I am on the \"Login\" page"), feature);
        Assert.assertTrue(feature.contains("| Username"), feature);
        Assert.assertTrue(feature.contains("And I click \"Login button\""), feature);
    }

    private static CodeGenerator.Page page(String name, String file, CodeGenerator.Element... elements) {
        return new CodeGenerator.Page(name, file, "/" + file, List.of(elements));
    }

    private static CodeGenerator.Element field(String name, String locator) {
        return new CodeGenerator.Element(name, name, CodeGenerator.Kind.FIELD, List.of(), List.of(locator));
    }

    private static CodeGenerator.Element button(String name) {
        return new CodeGenerator.Element(name, name.replace(" button", ""), CodeGenerator.Kind.CLICK, List.of(), List.of("id=go"));
    }

    @Test
    public void withoutASignInPageEveryTestStartsSignedOut() throws Exception {
        withProperties(Map.of("auth.page", "Login"), () -> {
            CodeGenerator.Page home = page("Home", "home", field("Search", "id=q"));
            CodeGenerator.SignIn none = CodeGenerator.SignIn.of(List.of(home));
            Assert.assertNull(none.page(), "no Login page file and no password field");
            String test = CodeGenerator.testClass(home, "gen.pages", "gen.tests", none);
            Assert.assertTrue(test.contains("public class HomeTest extends BaseTest"), test);
            Assert.assertTrue(test.contains("No sign-in page was found"), test);
        });
    }

    @Test
    public void aPasswordFieldMarksTheSignInPage() throws Exception {
        withProperties(Map.of("auth.page", "Nothing by this name", "auth.username", "Email", "auth.password", "Secret",
                "auth.submit", "Enter button"), () -> {
            CodeGenerator.Page signIn = page("Welcome", "welcome", field("Email", "id=email"),
                    field("Secret", "css=input[type='password']"), button("Enter button"));
            CodeGenerator.Page orders = page("Orders", "orders", field("Search", "id=q"));
            CodeGenerator.SignIn found = CodeGenerator.SignIn.of(List.of(orders, signIn));
            Assert.assertEquals(found.page(), signIn);

            String welcome = CodeGenerator.testClass(signIn, "gen.pages", "gen.tests", found);
            Assert.assertTrue(welcome.contains("public class WelcomeTest extends BaseTest"), welcome);
            Assert.assertTrue(welcome.contains("page.fillEmail(user.username())") && welcome.contains(".fillSecret(user.password())")
                    && welcome.contains(".clickEnter();"), welcome);
            String ordersTest = CodeGenerator.testClass(orders, "gen.pages", "gen.tests", found);
            Assert.assertTrue(ordersTest.contains("public class OrdersTest extends SignedInTest"), ordersTest);
        });
    }

    @Test
    public void signInNamesThePageLacksGiveACommentNotATest() throws Exception {
        withProperties(Map.of("auth.page", "Login", "auth.username", "Username", "auth.password", "Password",
                "auth.submit", "Go button"), () -> {
            CodeGenerator.Page login = page("Login", "login", field("Username", "id=u"), field("Password", "id=p"),
                    button("Login button"));
            String test = CodeGenerator.testClass(login, "gen.pages", "gen.tests", CodeGenerator.SignIn.of(List.of(login)));
            Assert.assertFalse(test.contains("validCredentialsSignIn()"), test);
            Assert.assertTrue(test.contains("No validCredentialsSignIn test") && test.contains("(Go button)"), test);
            Assert.assertFalse(test.contains("import com.accelerator.auth.Credentials;"), test);
        });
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
        Assert.assertTrue(code.contains("public String noteValue() {\n        return note.value();"), code);
        Assert.assertTrue(code.contains("public String sizeValue() {\n        return sizeDropdown.selectedText();"), code);
        Assert.assertTrue(code.contains("public boolean isGiftWrap() {\n        return giftWrapCheckbox.isChecked();"), code);
        Assert.assertTrue(code.contains("public boolean isExpress()"), code);
        Assert.assertTrue(code.contains("if (!note.becomesVisible(ConfigManager.explicitTimeout()))"),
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
    public void isLoadedChecksWhatNoOtherPageHas() {
        CodeGenerator.Element logo = element("Logo link", "css=a.logo");
        CodeGenerator.Element title = element("Page heading", "css=main h1");
        CodeGenerator.Page login = new CodeGenerator.Page("Login", "login", "/", List.of(logo, title,
                element("Email", "id=email"), element("Password", "css=input[type='password']")));
        CodeGenerator.Page orders = new CodeGenerator.Page("Orders", "orders", "/orders", List.of(logo, title,
                element("Search", "id=q"), element("New order button", "text=New order")));
        CodeGenerator.Page people = new CodeGenerator.Page("People", "people", "/people", List.of(logo, title,
                element("Search people", "id=q"), element("People heading", "xpath=//h1[normalize-space()='People']")));
        CodeGenerator.Page copy = new CodeGenerator.Page("Home", "home", "/home", List.of(logo, title));
        List<CodeGenerator.Page> all = List.of(login, orders, people, copy);
        CodeGenerator.SignIn signIn = CodeGenerator.SignIn.of(all);

        Assert.assertEquals(CodeGenerator.anchor(orders).name(), "Page heading", "on its own: the h1");
        Assert.assertEquals(CodeGenerator.anchor(orders, all, signIn).name(), "New order button", "not the heading, logo or search others have");
        Assert.assertEquals(CodeGenerator.anchor(people, all, signIn).name(), "People heading");
        Assert.assertEquals(CodeGenerator.anchor(copy, all, signIn).name(), "Page heading", "nothing of its own: as before");
        Assert.assertEquals(CodeGenerator.anchor(login, all, signIn).name(), "Email", "the sign-in page: the user name field");
        String code = CodeGenerator.javaClass(orders.loadedBy(all, signIn), "gen.pages", "OrdersPageBase", "OrdersPage");
        Assert.assertTrue(code.contains("public boolean isLoaded() {\n        return newOrderButton.isVisible();"), code);
    }

    @Test
    public void opensChecksOnlyWhatThePageShowsWhenItOpens() throws Exception {
        Path pages = Files.createTempDirectory("pages");
        // as the generator writes them: the first scan, then elements captured later (a form step, a dialog)
        Files.writeString(pages.resolve("claims.yaml"), """
                url: claims
                elements:
                  My claims heading:
                    - text=My claims
                    - css=main > div:nth-of-type(1) > h1
                  New claim button:
                    - text=New claim
                  # Added by PageGenerator on 2026-12-08 07:52
                  New expense claim heading:
                    - text=New expense claim
                    - css=main > div:nth-of-type(2) > h2
                  'Receipt ''optional'' heading':
                    - text=Receipt
                """);
        Files.writeString(pages.resolve("claims-details.yaml"), """
                url: claims/{id}
                elements:
                  Settlement heading:
                    - text=Settlement
                """);
        CodeGenerator.Page claims = CodeGenerator.read(pages.resolve("claims.yaml"));
        Assert.assertEquals(claims.addedLater(), java.util.Set.of("New expense claim heading", "Receipt 'optional' heading"));
        Assert.assertEquals(CodeGenerator.anchor(claims).name(), "My claims heading");
        Assert.assertTrue(CodeGenerator.read(pages.resolve("claims-details.yaml")).addedLater().isEmpty(), "no later block");

        Path out = Files.createTempDirectory("codegen");
        Assert.assertEquals(CodeGenerator.run(new String[]{"--code", pages.toString(), "--package", "gen.pages",
                "--java-out", out.toString(), "--test"}), 0);
        String test = Files.readString(out.resolve("gen/tests/ClaimsTest.java"));
        Assert.assertTrue(test.contains("\"My claims heading says My claims\""), test);
        Assert.assertFalse(test.contains("New expense claim heading says"), "shown only after New claim: " + test);
        Assert.assertTrue(test.contains("// Not checked here: added to the page file after its first scan")
                && test.contains("//   New expense claim heading, Receipt 'optional' heading"), test);

        String record = Files.readString(out.resolve("gen/tests/ClaimsDetailsTest.java"));
        Assert.assertTrue(record.contains("if (!Variables.has(\"id\")) {")
                && record.contains("throw new SkipException(\"Claims Details: claims/{id} needs a value for each of id: set it"
                + " first, e.g. Variables.put(\\\"id\\\", \\\"17\\\");\");"), record);

        List<String> args = new ArrayList<>(List.of("-d", out.resolve("classes").toString(), "-cp", System.getProperty("java.class.path")));
        try (Stream<Path> s = Files.walk(out)) {
            s.filter(p -> p.toString().endsWith(".java")).forEach(p -> args.add(p.toString()));
        }
        ByteArrayOutputStream errors = new ByteArrayOutputStream();
        Assert.assertEquals(ToolProvider.getSystemJavaCompiler().run(null, null, errors, args.toArray(String[]::new)), 0,
                "the generated tests compile:\n" + errors);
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
        Assert.assertTrue(code.contains("public OrderPage fillQuantity(String item, String value)"), code);
        Assert.assertTrue(code.contains("public OrderPage fillDeliverOn(LocalDate date) {\n        this.deliverOn.fill(date.toString());"), code);
        // a field called "Date" is not hidden by the parameter of the same name
        CodeGenerator.Page dated = new CodeGenerator.Page("Claim", "claim", "/claim",
                List.of(withAttrs(element("Date", "id=date"), Map.of("type", "date"))));
        Assert.assertTrue(CodeGenerator.javaClass(dated, "p", "ClaimPage", "ClaimPage").contains("this.date.fill(date.toString());"));
        Assert.assertTrue(code.contains("public OrderPage uploadReceipt(Path file)") && !code.contains("fillReceipt"), code);
        Assert.assertTrue(code.contains("public WebTable itemsTable() {\n        return new WebTable(itemsTable);"), code);
        Assert.assertTrue(code.contains("public boolean isSavedVisible()"), code);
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
        Assert.assertEquals(Urls.pageName("http://x.test/trips/new"), "Trips New");
        Assert.assertEquals(Urls.pageName("http://x.test/orders/17"), "Orders Details");
        Assert.assertEquals(Urls.pageName("http://x.test/"), "Home");
        Assert.assertEquals(Urls.pageName("http://x.test/my_profile.html"), "My Profile");
        Assert.assertEquals(Urls.key("http://x.test/orders/17?tab=2#top"), Urls.key("http://x.test/orders/18"));
        Assert.assertEquals(Urls.key("http://x.test/trips/TR-2026-00123"), Urls.key("http://x.test/trips/TR-2026-00124"));
        // hash routes are pages; other fragments are not
        Assert.assertEquals(Urls.clean("http://x.test/#top"), "http://x.test/");
        Assert.assertEquals(Urls.clean("http://x.test/#/orders"), "http://x.test/#/orders");
        Assert.assertNotEquals(Urls.key("http://x.test/#/orders"), Urls.key("http://x.test/#/settings"));
        Assert.assertEquals(Urls.key("http://x.test/#!/orders/17"), Urls.key("http://x.test/#!/orders/18"));
        Assert.assertEquals(Urls.pageName("http://x.test/index.html#/settings/billing"), "Settings Billing");
    }

    @Test
    public void destructiveWordsAreRecognised() {
        java.util.regex.Pattern p = java.util.regex.Pattern.compile("\\b(" + Explorer.DESTRUCTIVE + ")\\b",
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
