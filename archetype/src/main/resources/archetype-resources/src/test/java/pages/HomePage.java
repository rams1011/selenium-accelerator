package ${package}.pages;

import com.accelerator.base.BasePage;
import com.accelerator.core.SmartElement;

/**
 * The home page. Elements and url: src/test/resources/pages/home.yaml.
 * Generate page files with .\generate-page.ps1 and page objects with .\generate-page.ps1 --code.
 */
public class HomePage extends BasePage {

    private final SmartElement body = element("Page body");

    @Override
    protected String pageFile() {
        return "Home";
    }

    public boolean isShown() {
        return body.isDisplayed();
    }
}
