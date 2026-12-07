package com.accelerator.base;

import com.accelerator.repository.ObjectRepository;
import com.accelerator.config.ConfigManager;
import com.accelerator.core.FormFiller;
import com.accelerator.core.SmartElement;
import com.accelerator.core.Waits;
import com.accelerator.driver.DriverManager;
import io.qameta.allure.Allure;
import org.openqa.selenium.JavascriptExecutor;
import org.openqa.selenium.WebDriver;

import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * Parent of every page object. Gives navigation, page-ready waits and window/frame helpers
 * so page classes only declare elements and business actions.
 */
public abstract class BasePage {

    protected WebDriver driver() {
        return DriverManager.getDriver();
    }

    /**
     * The page's file in the YAML object repository, e.g. "New Request" for pages/new-request.yaml.
     * Override it to take locators (and the url) from the same files the Cucumber steps use:
     * <pre>
     *   protected String pageFile() { return "Login"; }
     *   private final SmartElement login = element("Login button");
     * </pre>
     */
    protected String pageFile() {
        return null;
    }

    /**
     * Relative path appended to base.url, e.g. "/login". Defaults to the {@code url} in the page file.
     * Override in pages that can be opened directly and have no page file.
     */
    protected String path() {
        String file = pageFile();
        if (file == null) {
            return "";
        }
        String url = ObjectRepository.page(file).url();
        return url == null ? "" : url;
    }

    /**
     * An element from this page's YAML file, or from pages/common.yaml ("Other Page > Element" for another
     * page). Unknown names fail when the page object is created, with the list of known names.
     *
     * @param placeholders name/value pairs for {@code ${...}} in the locators, e.g.
     *                     {@code element("Request in inbox", "requestNo", "TR-2026-00123")}
     */
    protected SmartElement element(String name, String... placeholders) {
        String file = pageFile();
        if (file == null) {
            throw new IllegalStateException(getClass().getSimpleName()
                    + " has no page file: override pageFile() to read elements from pages/<name>.yaml");
        }
        return ObjectRepository.element(file, name, pairs(placeholders));
    }

    /**
     * Fills this page's form from one row of test data: a record, a POJO or a Map (e.g. a {@code DataSource} row).
     * Columns are matched to element names in the page file, ignoring case, spaces and kind words, so
     * {@code departOn} fills "Depart on" and {@code hotelNeeded} fills "Hotel needed checkbox". Empty values are
     * skipped and columns that match no element are ignored. See {@link FormFiller} for how each kind is set.
     * <pre>
     *   record Booking(String project, String purpose, String fromCity, LocalDate departOn) {}
     *   new NewRequestPage().open().fillFrom(booking);
     * </pre>
     */
    @SuppressWarnings("unchecked")
    public <T extends BasePage> T fillFrom(Object data) {
        String file = pageFile();
        if (file == null) {
            throw new IllegalStateException(getClass().getSimpleName()
                    + " has no page file: override pageFile() to fill elements from pages/<name>.yaml");
        }
        com.accelerator.model.PageModel page = ObjectRepository.page(file);
        FormFiller.fill(data, ObjectRepository.knownNames(page), ObjectRepository.dataColumns(page), name -> element(name));
        return (T) this;
    }

    /**
     * Fills every field with a valid value made from the page file's {@code rules:} ({@link com.accelerator.data.FormData}),
     * e.g. to get past a form that isn't what the test is about.
     */
    @SuppressWarnings("unchecked")
    public <T extends BasePage> T fillWithValidData() {
        com.accelerator.model.PageModel page = ObjectRepository.page(requirePageFile("fill it with valid data"));
        var data = com.accelerator.data.FormData.rows(page);
        FormFiller.fill(data.valid().byElement(data.fields()), ObjectRepository.knownNames(page), name -> element(name));
        return (T) this;
    }

    /**
     * Checks that the form enforces its page file's {@code rules:}: each value that breaks a rule must leave its field
     * invalid, and the valid values must be accepted ({@link com.accelerator.core.FormRules}). Fails listing every
     * rule not enforced. The form is not submitted; the fields end with valid values.
     */
    @SuppressWarnings("unchecked")
    public <T extends BasePage> T assertRulesEnforced() {
        com.accelerator.core.FormRules.assertEnforced(ObjectRepository.page(requirePageFile("check its rules")), null,
                name -> element(name));
        return (T) this;
    }

    private String requirePageFile(String what) {
        String file = pageFile();
        if (file == null) {
            throw new IllegalStateException(getClass().getSimpleName()
                    + " has no page file: override pageFile() to " + what + " from pages/<name>.yaml");
        }
        return file;
    }

    private static Map<String, String> pairs(String... keyValues) {
        if (keyValues.length % 2 != 0) {
            throw new IllegalArgumentException("Placeholders come in name/value pairs: " + Arrays.toString(keyValues));
        }
        Map<String, String> values = new HashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) {
            values.put(keyValues[i], keyValues[i + 1]);
        }
        return values;
    }

    /**
     * Opens the page's url. A url pattern ({@code /orders/{id}}) takes its values from variables stored earlier
     * ({@link com.accelerator.data.Variables}); generated page objects also have {@code open(String id)}.
     */
    public <T extends BasePage> T open() {
        String path = path();
        if (com.accelerator.model.UrlPattern.isPattern(path)) {
            try {
                path = com.accelerator.model.UrlPattern.fill(path, name -> com.accelerator.data.Variables.has(name)
                        ? com.accelerator.data.Variables.get(name) : null);
            } catch (IllegalArgumentException e) {
                throw new IllegalStateException(getClass().getSimpleName() + ": " + e.getMessage()
                        + "; open it with the values, e.g. open(\"17\"), or store them as variables first", e);
            }
        }
        return openPath(path);
    }

    /**
     * Opens base.url + {@code path}, e.g. the page for another record: {@code openPath("/orders/" + id)}.
     * Waits for the page to be ready, then calls {@link #onOpened()}.
     */
    @SuppressWarnings("unchecked")
    protected <T extends BasePage> T openPath(String path) {
        String url = ConfigManager.baseUrl() + path;
        long start = System.currentTimeMillis();
        Allure.step("Open " + url, () -> driver().get(url));
        Waits.pageReady();
        awaitReady();
        com.accelerator.driver.Replay.action("Open " + url, start, System.currentTimeMillis(), null);
        onOpened();
        return (T) this;
    }

    /**
     * Called after {@link #open()} once the page is ready. Generated page objects wait here for an element that
     * shows the page has loaded; override it for your own check. Does nothing by default.
     */
    protected void onOpened() {
        // nothing by default
    }

    /** Waits for what the page file's {@code ready:} says shows the page has loaded (if it has a page file). */
    private void awaitReady() {
        if (pageFile() != null) {
            ObjectRepository.awaitReady(ObjectRepository.page(pageFile()));
        }
    }

    /**
     * For a page reached by a click rather than {@link #open()}: runs the same check ({@link #onOpened()}), e.g.
     * {@code return new OrdersPage().whenLoaded();} in a method that clicks a link to the orders.
     */
    @SuppressWarnings("unchecked")
    public <T extends BasePage> T whenLoaded() {
        Waits.pageReady();
        awaitReady();
        onOpened();
        return (T) this;
    }

    public String title() {
        return driver().getTitle();
    }

    public String currentUrl() {
        return driver().getCurrentUrl();
    }

    public void refresh() {
        driver().navigate().refresh();
        Waits.pageReady();
    }

    /**
     * Reloads the page until the element shows up, for work the server finishes in the background on
     * pages that don't update themselves. Gives up after 3 x timeout.explicit.
     */
    public void refreshUntilVisible(SmartElement element) {
        int limit = 3 * ConfigManager.explicitTimeout();
        long deadline = System.currentTimeMillis() + limit * 1000L;
        Allure.step("Refresh until '" + element.name() + "' is visible", () -> {
            while (!element.isDisplayed(4)) {
                if (System.currentTimeMillis() > deadline) {
                    throw new AssertionError("'" + element.name() + "' did not appear after refreshing for " + limit + "s");
                }
                refresh();
            }
        });
    }

    public void switchToFrame(String nameOrId) {
        driver().switchTo().frame(nameOrId);
    }

    public void switchToDefaultContent() {
        driver().switchTo().defaultContent();
    }

    /** Switches to the most recently opened window/tab. */
    public void switchToNewWindow() {
        String current = driver().getWindowHandle();
        Waits.until(d -> d.getWindowHandles().size() > 1);
        driver().getWindowHandles().stream()
                .filter(h -> !h.equals(current))
                .reduce((first, second) -> second)
                .ifPresent(h -> driver().switchTo().window(h));
    }

    public String acceptAlert() {
        var alert = Waits.until(org.openqa.selenium.support.ui.ExpectedConditions.alertIsPresent());
        String text = alert.getText();
        alert.accept();
        return text;
    }

    protected Object js(String script, Object... args) {
        return ((JavascriptExecutor) driver()).executeScript(script, args);
    }
}
