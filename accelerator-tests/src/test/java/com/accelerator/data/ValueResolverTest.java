package com.accelerator.data;

import com.accelerator.bdd.context.ScenarioContext;
import com.accelerator.secrets.SecretMasker;
import org.testng.Assert;
import org.testng.annotations.AfterMethod;
import org.testng.annotations.Test;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;

public class ValueResolverTest {

    @AfterMethod
    public void reset() {
        ScenarioContext.reset();
        System.clearProperty("unit.resolver.password");
    }

    @Test
    public void textWithoutPlaceholdersIsUnchanged() {
        Assert.assertEquals(ValueResolver.resolve("plain $ text {x}"), "plain $ text {x}");
        Assert.assertNull(ValueResolver.resolve(null));
    }

    @Test
    public void variablesAndConfigAreExpanded() {
        ScenarioContext.get().put("orderId", "A-17");
        Assert.assertEquals(ValueResolver.resolve("order ${orderId} for ${config:app.user}"),
                "order A-17 for tomsmith");
    }

    @Test
    public void randomValuesHaveTheRequestedShape() {
        Assert.assertTrue(ValueResolver.resolve("${random.alpha:6}").matches("[a-z]{6}"));
        Assert.assertTrue(ValueResolver.resolve("${random.number:5}").matches("[1-9]\\d{4}"));
        Assert.assertTrue(ValueResolver.resolve("${random.email}").matches("user\\.\\d+\\.[a-z]{4}@example\\.com"));
        Assert.assertNotEquals(ValueResolver.resolve("${random.uuid}"), ValueResolver.resolve("${random.uuid}"));
    }

    @Test
    public void datesAreOffsetAndFormatted() {
        Assert.assertEquals(ValueResolver.resolve("${today}"), LocalDate.now().toString());
        Assert.assertEquals(ValueResolver.resolve("${today+7:dd/MM/yyyy}"),
                LocalDate.now().plusDays(7).format(DateTimeFormatter.ofPattern("dd/MM/yyyy")));
        Assert.assertEquals(ValueResolver.resolve("${today-3}"), LocalDate.now().minusDays(3).toString());
    }

    @Test
    public void runIdIsTheSameForTheWholeRun() {
        Assert.assertEquals(ValueResolver.resolve("${run.id}"), RunContext.id());
        Assert.assertTrue(RunContext.uniqueName("order").startsWith("order-" + RunContext.id() + "-"));
        Assert.assertNotEquals(RunContext.uniqueName("x"), RunContext.uniqueName("x"));
    }

    @Test
    public void secretsAreResolvedAndMasked() {
        System.setProperty("unit.resolver.password", "Resolver-Secret-1");
        Assert.assertEquals(ValueResolver.resolve("${secret:unit.resolver.password}"), "Resolver-Secret-1");
        Assert.assertEquals(SecretMasker.mask("pw Resolver-Secret-1"), "pw ******");
    }

    @Test
    public void unknownPlaceholdersSayHowToStoreThem() {
        IllegalArgumentException e = Assert.expectThrows(IllegalArgumentException.class,
                () -> ValueResolver.resolve("${requestNo}"));
        Assert.assertTrue(e.getMessage().contains("I store the text of"), e.getMessage());
    }
}
