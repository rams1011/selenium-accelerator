package com.example.local;

import com.accelerator.model.ElementModel;
import com.accelerator.model.Kind;
import com.accelerator.model.PageFileReader;
import com.accelerator.model.PageFileValidator;
import com.accelerator.model.PageModel;
import org.testng.Assert;
import org.testng.annotations.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * What the scanner reads besides the page itself: the rules fields declare (required, lengths, pattern, options),
 * the content of iframes, and the content of web components (open shadow roots).
 */
@Test(singleThreaded = true)
public class GeneratorDiscoveryTest {

    @Test
    public void fieldRulesAreWrittenWithTheElement() throws Exception {
        Path out = Files.createTempDirectory("rules");
        Assert.assertEquals(invoke("--url", "/forms.html", "--name", "Checkout", "--out", out.toString(),
                "-Dhealing.store.update=false"), 0);
        String yaml = Files.readString(out.resolve("checkout.yaml"));
        PageModel page = PageFileReader.read("Checkout", yaml, "checkout.yaml");

        ElementModel email = element(page, "Email");
        Assert.assertEquals(email.kind(), Kind.FIELD, yaml);
        Assert.assertTrue(email.rules().isRequired(), yaml);
        Assert.assertEquals(email.rules().maxLength(), Integer.valueOf(50), yaml);

        ElementModel postcode = element(page, "Postcode");
        Assert.assertEquals(postcode.rules().pattern(), "[A-Z]{2}[0-9]{3}", yaml);
        Assert.assertEquals(postcode.rules().minLength(), Integer.valueOf(5), yaml);

        ElementModel guests = element(page, "Guests");
        Assert.assertEquals(guests.rules().min(), "1", yaml);
        Assert.assertEquals(guests.rules().max(), "8", yaml);

        ElementModel country = element(page, "Country dropdown");
        Assert.assertEquals(country.kind(), Kind.DROPDOWN, yaml);
        Assert.assertEquals(country.rules().options(), List.of("India", "United Kingdom", "Bermuda, Atlantic"),
                "the disabled prompt is not an option: " + yaml);

        Assert.assertTrue(element(page, "Reference").rules().isReadonly(), yaml);
        // nothing declared: the short form, as before
        Assert.assertTrue(element(page, "Notes").isShortForm(), yaml);
        Assert.assertTrue(PageFileValidator.validate(out).stream().noneMatch(p -> p.severity() == PageFileValidator.Severity.ERROR),
                PageFileValidator.validate(out).toString());
    }

    @Test
    public void elementsInIframesNameTheirFrame() throws Exception {
        Path out = Files.createTempDirectory("frames");
        Assert.assertEquals(invoke("--url", "/forms.html", "--name", "Checkout", "--out", out.toString(),
                "-Dhealing.store.update=false"), 0);
        String yaml = Files.readString(out.resolve("checkout.yaml"));
        PageModel page = PageFileReader.read("Checkout", yaml, "checkout.yaml");
        Assert.assertEquals(page.frames(), java.util.Map.of("Payment", "id=payment"), "the 1x1 tracker is left out: " + yaml);
        ElementModel card = element(page, "Card number");
        Assert.assertEquals(card.frame(), "Payment", yaml);
        Assert.assertTrue(card.rules().isRequired(), yaml);
        Assert.assertEquals(element(page, "Pay now button").frame(), "Payment", yaml);
        Assert.assertEquals(element(page, "Email").frame(), null, "the page's own fields have no frame: " + yaml);
    }

    @Test
    public void mergeAddsTheFrameSection() throws Exception {
        Path out = Files.createTempDirectory("merge-frames");
        Assert.assertEquals(invoke("--url", "/forms.html", "--name", "Checkout", "--no-frames", "--out", out.toString(),
                "-Dhealing.store.update=false"), 0);
        String first = Files.readString(out.resolve("checkout.yaml"));
        Assert.assertFalse(first.contains("frames:"), first);
        Assert.assertFalse(first.contains("Card number"), "--no-frames: " + first);

        Assert.assertEquals(invoke("--url", "/forms.html", "--name", "Checkout", "--merge", "--out", out.toString(),
                "-Dhealing.store.update=false"), 0);
        String merged = Files.readString(out.resolve("checkout.yaml"));
        PageModel page = PageFileReader.read("Checkout", merged, "checkout.yaml");
        Assert.assertEquals(page.frames(), java.util.Map.of("Payment", "id=payment"), merged);
        Assert.assertEquals(element(page, "Card number").frame(), "Payment", merged);
        Assert.assertTrue(merged.indexOf("frames:") < merged.indexOf("elements:"), merged);
    }

    @Test
    public void elementsInsideWebComponents() throws Exception {
        Path out = Files.createTempDirectory("shadow");
        Assert.assertEquals(invoke("--url", "/shadow.html", "--name", "Shadow", "--out", out.toString(),
                "-Dhealing.store.update=false"), 0);
        String yaml = Files.readString(out.resolve("shadow.yaml"));
        PageModel page = PageFileReader.read("Shadow", yaml, "shadow.yaml");
        Assert.assertEquals(page.locators("Sign out button"), List.of("shadow=app-shell >> user-menu >> button"), yaml);

        Path none = Files.createTempDirectory("no-shadow");
        Assert.assertEquals(invoke("--url", "/shadow.html", "--name", "Shadow", "--no-shadow", "--out", none.toString(),
                "-Dhealing.store.update=false"), 0);
        Assert.assertFalse(Files.readString(none.resolve("shadow.yaml")).contains("shadow="), "--no-shadow");
    }

    private static ElementModel element(PageModel page, String name) {
        return page.element(name).orElseThrow(() -> new AssertionError("no '" + name + "' in " + page.elementNames()));
    }

    private static int invoke(String... args) throws Exception {
        var run = Class.forName("com.accelerator.generator.PageGenerator").getDeclaredMethod("run", String[].class);
        run.setAccessible(true);
        return (int) run.invoke(null, (Object) args);
    }
}
