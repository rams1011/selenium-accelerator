package com.accelerator.bdd.repository;

import org.testng.Assert;
import org.testng.annotations.Test;

import java.util.List;
import java.util.Map;

/** Uses the sample page files in src/test/resources/pages. */
public class ObjectRepositoryTest {

    @Test
    public void pageNamesBecomeFileNames() {
        Assert.assertEquals(ObjectRepository.fileName("Secure Area"), "secure-area");
        Assert.assertEquals(ObjectRepository.fileName("  New   Request "), "new-request");
    }

    @Test
    public void elementsAreFoundOnThePageThenInCommon() {
        PageDefinition login = ObjectRepository.page("Login");
        Assert.assertEquals(login.url(), "/login");
        var button = ObjectRepository.find(login, "Login button").orElseThrow();
        Assert.assertTrue(button.locators().size() >= 2, "primary plus fallback");
        Assert.assertTrue(ObjectRepository.find(login, "Not there").isEmpty());
    }

    @Test
    public void anotherPageCanBeAddressedExplicitly() {
        var entry = ObjectRepository.find(null, "Login > Username").orElseThrow();
        Assert.assertEquals(entry.name(), "Login > Username");
    }

    @Test
    public void unknownElementsListTheKnownNames() {
        IllegalArgumentException e = Assert.expectThrows(IllegalArgumentException.class,
                () -> ObjectRepository.element("Login", "Login btn", Map.of()));
        Assert.assertTrue(e.getMessage().contains("Known elements") && e.getMessage().contains("Login button"),
                e.getMessage());
    }

    @Test
    public void missingPageFilesAreNamed() {
        IllegalArgumentException e = Assert.expectThrows(IllegalArgumentException.class,
                () -> ObjectRepository.page("No Such Page"));
        Assert.assertTrue(e.getMessage().contains("pages/no-such-page.yaml"), e.getMessage());
    }

    @Test
    public void placeholdersInLocatorsAreFilled() {
        PageDefinition login = ObjectRepository.page("Login");
        List<String> withPlaceholder = login.elementNames().stream()
                .filter(n -> login.locators(n).stream().anyMatch(l -> l.contains("${"))).toList();
        if (!withPlaceholder.isEmpty()) {
            String name = withPlaceholder.get(0);
            Assert.assertNotNull(ObjectRepository.element("Login", name, Map.of("orderId", "A-1")));
        }
    }
}
