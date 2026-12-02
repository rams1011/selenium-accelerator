package ${package}.tests;

import com.accelerator.bdd.repository.PageFileValidator;
import org.testng.annotations.Test;

import java.nio.file.Path;

/** Fails on mistakes in the page files (duplicate names, broken locators) before a UI test runs into them. */
public class PageFilesTest {

    @Test(groups = {"smoke"})
    public void pageFilesAreValid() throws Exception {
        PageFileValidator.assertValid(Path.of("src/test/resources/pages"));
    }
}
