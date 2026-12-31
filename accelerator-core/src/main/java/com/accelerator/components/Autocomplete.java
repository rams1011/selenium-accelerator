package com.accelerator.components;

import com.accelerator.driver.DriverManager;
import com.accelerator.element.PageElement;
import com.accelerator.element.Verify;
import io.qameta.allure.Allure;
import org.openqa.selenium.By;
import org.openqa.selenium.WebElement;

import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Type-ahead fields: type some text, wait for the suggestions (often loaded from an API), click one.
 * <pre>
 *   new Autocomplete(page.city).choose("Pun", "Pune");        // returns the full text of the chosen option
 * </pre>
 * Suggestions are found with {@code [role=option]} and the usual library classes; pass another locator if needed.
 * The option whose text equals the wanted text wins over one that only contains it.
 */
public class Autocomplete {

    public static final By DEFAULT_OPTIONS = By.cssSelector("[role=option], .autocomplete-suggestion, "
            + ".ui-menu-item, .mat-option, .mat-mdc-option, .select2-results__option, .tt-suggestion, .MuiAutocomplete-option");

    private final PageElement input;
    private final By options;

    public Autocomplete(PageElement input) {
        this(input, DEFAULT_OPTIONS);
    }

    public Autocomplete(PageElement input, By options) {
        this.input = input;
        this.options = options;
    }

    /** Types {@code typed}, then clicks the suggestion matching {@code option}. Returns the option's full text. */
    public String choose(String typed, String option) {
        String[] chosen = new String[1];
        Allure.step("Type '" + typed + "' into '" + input.name() + "' and choose '" + option + "'", () -> {
            input.fill(typed);
            // Lists are rebuilt after each keystroke: find and click in one go, again if the option was replaced.
            Verify.eventually("a suggestion '" + option + "' for '" + input.name() + "'", () -> {
                try {
                    Optional<WebElement> m = match(option);
                    if (m.isEmpty()) {
                        return null;
                    }
                    String text = m.get().getText().trim();
                    com.accelerator.element.Actionability.click(m.get(), "suggestion '" + text + "'");
                    return text;
                } catch (org.openqa.selenium.StaleElementReferenceException
                         | org.openqa.selenium.ElementNotInteractableException e) {
                    return null;
                }
            }, t -> (chosen[0] = t) != null);
        });
        return chosen[0];
    }

    /** The visible suggestions now. */
    public List<String> suggestions() {
        return visibleOptions().stream().map(e -> e.getText().trim()).toList();
    }

    private Optional<WebElement> match(String wanted) {
        String w = wanted.trim().toLowerCase(Locale.ROOT);
        List<WebElement> visible = visibleOptions();
        return visible.stream().filter(e -> e.getText().trim().equalsIgnoreCase(w)).findFirst()
                .or(() -> visible.stream().filter(e -> e.getText().toLowerCase(Locale.ROOT).contains(w)).findFirst());
    }

    private List<WebElement> visibleOptions() {
        try {
            return DriverManager.getDriver().findElements(options).stream().filter(WebElement::isDisplayed).toList();
        } catch (org.openqa.selenium.StaleElementReferenceException e) {
            return List.of();
        }
    }
}
