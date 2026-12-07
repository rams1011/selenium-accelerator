package com.example.local;

import com.accelerator.base.BasePage;
import com.accelerator.base.BaseTest;
import com.accelerator.core.FormFiller;
import com.accelerator.core.SmartElement;
import com.accelerator.repository.ObjectRepository;
import io.qameta.allure.Feature;
import org.openqa.selenium.By;
import org.openqa.selenium.JavascriptExecutor;
import org.testng.Assert;
import org.testng.annotations.Test;

import java.util.Map;

/**
 * What a page file says, applied at run time (runtime.html, pages/local-runtime.yaml): elements in an iframe are
 * used without switching, {@code ready:} is waited for when the page opens, {@code waitFor:} after each action,
 * and values are set by the element's {@code kind}.
 */
@Feature("Framework: page files at run time")
public class RuntimeTest extends BaseTest {

    static class RuntimePage extends BasePage {
        @Override
        protected String pageFile() {
            return "Local Runtime";
        }
    }

    private static SmartElement el(String name) {
        return ObjectRepository.element("Local Runtime", name, Map.of());
    }

    private RuntimePage open() {
        return new RuntimePage().open();
    }

    /** Read straight from the page, with no waiting, to show the wait already happened. */
    private Object now(String script) {
        return ((JavascriptExecutor) driver()).executeScript("return " + script);
    }

    @Test
    public void openingThePageWaitsForReady() {
        open();
        Assert.assertEquals(now("document.getElementById('late').className"), "", "Late content shows a second after load");
        Assert.assertEquals(now("document.getElementById('spinner').className"), "hidden");
    }

    @Test
    public void elementsInAFrameAreUsedWithoutSwitching() {
        open();
        el("Card number").type("4111111111111111");
        el("Pay now button").click();
        Assert.assertEquals(el("Paid status").getText(), "paid");
        Assert.assertEquals(el("Card number").getValue(), "4111111111111111");

        // and the page itself is used again afterwards
        el("Name").type("Ada");
        Assert.assertEquals(driver().findElement(By.id("name")).getDomProperty("value"), "Ada");
        Assert.assertTrue(el("Paid status").isDisplayed());
        Assert.assertTrue(driver().findElement(By.id("save")).isDisplayed(), "back on the page after a frame element");
    }

    @Test
    public void aClickWaitsForTheRequestItStarted() {
        open();
        long start = System.currentTimeMillis();
        el("Save button").click();
        Assert.assertEquals(now("document.getElementById('saved').textContent"), "Saved");
        Assert.assertTrue(System.currentTimeMillis() - start >= 1200, "/api/slow takes 1.5 s");
    }

    @Test
    public void aClickWaitsForAnElementToShowOrGo() {
        open();
        el("Open panel button").click();
        Assert.assertEquals(now("document.getElementById('panel').className"), "", "the panel shows 0.8 s after the click");

        el("Busy button").click();
        Assert.assertEquals(now("document.getElementById('busy-spinner').className"), "hidden");
    }

    @Test
    public void valuesAreSetByKind() {
        open();
        FormFiller.set(el("Agree"), "yes");
        FormFiller.set(el("Size"), "Large");
        FormFiller.set(el("Name"), "Grace");
        FormFiller.set(el("Colour"), "Dark blue");
        FormFiller.set(el("Card number"), "4000000000000002");

        Assert.assertEquals(now("document.getElementById('agree').checked"), true);
        Assert.assertEquals(now("document.getElementById('size').value"), "Large");
        Assert.assertEquals(now("document.getElementById('name').value"), "Grace");
        Assert.assertEquals(now("document.getElementById('colour').textContent"), "Dark blue", "a dropdown that isn't a select");
        Assert.assertEquals(el("Card number").getValue(), "4000000000000002");

        FormFiller.set(el("Agree"), "false");
        Assert.assertEquals(now("document.getElementById('agree').checked"), false);

        IllegalArgumentException e = Assert.expectThrows(IllegalArgumentException.class,
                () -> FormFiller.set(el("Save button"), "x"));
        Assert.assertEquals(e.getMessage(), "'Save button' is a button and takes no value: use 'I click \"Save button\"'");
    }
}
