package com.accelerator.locator;

import org.openqa.selenium.By;
import org.openqa.selenium.NoSuchElementException;
import org.openqa.selenium.SearchContext;
import org.openqa.selenium.WebElement;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Finds elements inside shadow DOM (web components): {@code shadow=app-shell >> user-menu >> button.sign-out}.
 * Each part is a CSS selector; every part but the last is a shadow host, whose shadow root the next part searches.
 */
public final class ShadowBy extends By {

    private final List<String> path;

    ShadowBy(String spec) {
        this(Arrays.stream(spec.split(">>")).map(String::trim).filter(s -> !s.isEmpty()).toList());
    }

    /** CSS selectors, shadow host first, the element last (from {@link com.accelerator.model.Locator#compile()}). */
    ShadowBy(List<String> path) {
        this.path = List.copyOf(path);
        if (this.path.size() < 2) {
            throw new IllegalArgumentException("shadow= needs a host and a selector inside it, "
                    + "e.g. shadow=user-menu >> button.sign-out (got '" + String.join(" >> ", path) + "')");
        }
    }

    @Override
    public List<WebElement> findElements(SearchContext context) {
        List<SearchContext> scopes = List.of(context);
        for (int i = 0; i < path.size() - 1; i++) {
            List<SearchContext> next = new ArrayList<>();
            for (SearchContext scope : scopes) {
                for (WebElement host : scope.findElements(By.cssSelector(path.get(i)))) {
                    try {
                        next.add(host.getShadowRoot());
                    } catch (NoSuchElementException e) {
                        // not a shadow host (yet): skip it
                    }
                }
            }
            scopes = next;
        }
        List<WebElement> found = new ArrayList<>();
        String last = path.get(path.size() - 1);
        for (SearchContext scope : scopes) {
            found.addAll(scope.findElements(By.cssSelector(last)));
        }
        return found;
    }

    @Override
    public String toString() {
        return "By.shadow: " + String.join(" >> ", path);
    }
}
