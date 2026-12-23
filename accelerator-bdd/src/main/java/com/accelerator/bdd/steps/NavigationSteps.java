package com.accelerator.bdd.steps;

import com.accelerator.data.Variables;
import com.accelerator.model.PageModel;
import com.accelerator.model.UrlPattern;
import com.accelerator.config.ConfigManager;
import com.accelerator.core.Verify;
import com.accelerator.core.Waits;
import com.accelerator.repository.ObjectRepository;
import io.cucumber.java.en.Given;
import io.cucumber.java.en.Then;
import io.cucumber.java.en.When;
import org.openqa.selenium.support.ui.ExpectedConditions;

/** Opening pages, URLs, browser history, windows, frames and alerts. */
public class NavigationSteps extends StepSupport {

    @Given("I am on the {string} page")
    @When("I go to the {string} page")
    public void openPage(String pageName) {
        ctx().setPage(v(pageName));
        PageModel page = ctx().page();
        if (page.url() == null) {
            throw new IllegalArgumentException("Page '" + page.name() + "' has no 'url' in its YAML file, so it cannot be opened directly");
        }
        String url = page.url();
        if (UrlPattern.isPattern(url)) {
            // /orders/{id}: the values come from variables stored earlier (I store ... as "id")
            try {
                url = UrlPattern.fill(url, name -> Variables.has(name) ? Variables.get(name) : null);
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException("Page '" + page.name() + "' has the url pattern " + page.url() + ": "
                        + e.getMessage() + ". Store the value first (e.g. I store the text of \"Order number\" as \""
                        + UrlPattern.names(page.url()).get(0) + "\"), or use 'I open the url \"...\"' with a real url");
            }
        }
        driver().get(absolute(url));
        Waits.pageReady();
        ObjectRepository.awaitReady(page);
    }

    @Given("I open the url {string}")
    public void openUrl(String url) {
        driver().get(absolute(v(url)));
        Waits.pageReady();
    }

    /** Switches the element lookup to another page and, if the page has a url, verifies the browser is on it. */
    @Then("I should be on the {string} page")
    public void shouldBeOnPage(String pageName) {
        ctx().setPage(v(pageName));
        String url = ctx().page().url();
        if (UrlPattern.isPattern(url)) {
            Verify.isTrue("Current URL " + driver().getCurrentUrl() + " is a page of " + url,
                    () -> UrlPattern.matches(url, driver().getCurrentUrl()));
        } else if (url != null) {
            String path = url.startsWith("http") ? url : url.split("\\?")[0];
            Verify.contains("Current URL", () -> driver().getCurrentUrl(), path);
        }
        Waits.pageReady();
        ObjectRepository.awaitReady(ctx().page());
    }

    /** Switches the element lookup to another page without any check (e.g. a modal described in its own YAML). */
    @When("I am working on the {string} page")
    public void usePage(String pageName) {
        ctx().setPage(v(pageName));
    }

    @When("I refresh the page")
    public void refresh() {
        driver().navigate().refresh();
        Waits.pageReady();
    }

    @When("I go back")
    public void back() {
        driver().navigate().back();
        Waits.pageReady();
    }

    @Then("the page title should be {string}")
    public void titleIs(String title) {
        Verify.equals("Page title", () -> driver().getTitle(), v(title));
    }

    @Then("the page title should contain {string}")
    public void titleContains(String text) {
        Verify.contains("Page title", () -> driver().getTitle(), v(text));
    }

    @Then("the url should contain {string}")
    public void urlContains(String text) {
        Verify.contains("Current URL", () -> driver().getCurrentUrl(), v(text));
    }

    // ---------------------------------------------------------------- windows, frames, alerts

    @When("I switch to the new window")
    public void switchToNewWindow() {
        String current = driver().getWindowHandle();
        Waits.until(d -> d.getWindowHandles().size() > 1);
        driver().getWindowHandles().stream()
                .filter(h -> !h.equals(current))
                .reduce((a, b) -> b)
                .ifPresent(h -> driver().switchTo().window(h));
        Waits.pageReady();
    }

    @When("I close the window and switch back")
    public void closeWindow() {
        driver().close();
        driver().switchTo().window(driver().getWindowHandles().iterator().next());
    }

    @When("I switch to the frame {string}")
    public void switchToFrame(String frame) {
        driver().switchTo().frame(el(frame).element());
    }

    @When("I switch to the main content")
    public void switchToMain() {
        driver().switchTo().defaultContent();
    }

    @When("I accept the alert")
    public void acceptAlert() {
        Waits.until(ExpectedConditions.alertIsPresent()).accept();
    }

    @When("I dismiss the alert")
    public void dismissAlert() {
        Waits.until(ExpectedConditions.alertIsPresent()).dismiss();
    }

    @When("I type {string} into the prompt and accept it")
    public void answerPrompt(String text) {
        var alert = Waits.until(ExpectedConditions.alertIsPresent());
        alert.sendKeys(v(text));
        alert.accept();
    }

    @Then("the alert should say {string}")
    public void alertText(String text) {
        Verify.equals("Alert text", () -> Waits.until(ExpectedConditions.alertIsPresent()).getText(), v(text));
    }

    private static String absolute(String url) {
        return url.startsWith("http://") || url.startsWith("https://") ? url : ConfigManager.baseUrl() + url;
    }
}
