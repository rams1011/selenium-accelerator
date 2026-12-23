package com.accelerator.repository;

import com.accelerator.model.PageFileValidator;
import com.accelerator.model.PageModel;
import org.testng.Assert;
import org.testng.annotations.Test;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/** Uses the sample page files in src/test/resources/pages. */
public class ObjectRepositoryTest {

    @Test
    public void theSamplePageFilesAreValid() throws Exception {
        PageFileValidator.assertValid(Path.of("src/test/resources/pages"));
    }

    @Test
    public void pageNamesBecomeFileNames() {
        Assert.assertEquals(ObjectRepository.fileName("Secure Area"), "secure-area");
        Assert.assertEquals(ObjectRepository.fileName("  New   Request "), "new-request");
    }

    @Test
    public void elementsAreFoundOnThePageThenInCommon() {
        PageModel login = ObjectRepository.page("Login");
        Assert.assertEquals(login.url(), "/login");
        var button = ObjectRepository.find(login, "Login button").orElseThrow();
        Assert.assertTrue(button.locators().size() >= 2, "primary plus fallback");
        Assert.assertEquals(button.file(), "login");
        Assert.assertTrue(ObjectRepository.find(login, "Not there").isEmpty());
    }

    @Test
    public void extendedPagesAreSearchedInOrderBeforeCommon() {
        PageModel account = ObjectRepository.page("Local Account");
        Assert.assertEquals(account.extendsPages(), List.of("Local Layout"));
        var menu = ObjectRepository.find(account, "Main menu").orElseThrow();
        Assert.assertEquals(menu.file(), "local-layout");
        Assert.assertEquals(ObjectRepository.find(account, "Account heading").orElseThrow().file(), "local-account");
        Assert.assertEquals(ObjectRepository.find(account, "Layout heading").orElseThrow().file(), "local-layout");
        Assert.assertTrue(ObjectRepository.knownNames(account).containsAll(List.of("Main menu", "Layout heading", "Account heading", "Save button")));
        Assert.assertEquals(ObjectRepository.find(account, "Save button").orElseThrow().element().kind().label(), "button");
        Assert.assertEquals(ObjectRepository.find(null, "Local Account > Main menu").orElseThrow().name(), "Local Account > Main menu");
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
        PageModel login = ObjectRepository.page("Login");
        List<String> withPlaceholder = login.elementNames().stream()
                .filter(n -> login.locators(n).stream().anyMatch(l -> l.contains("${"))).toList();
        if (!withPlaceholder.isEmpty()) {
            String name = withPlaceholder.get(0);
            Assert.assertNotNull(ObjectRepository.element("Login", name, Map.of("orderId", "A-1")));
        }
    }
}
