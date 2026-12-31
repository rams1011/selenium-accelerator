package ${package}.tests;

import com.accelerator.base.BaseTest;
import com.accelerator.element.Verify;
import io.qameta.allure.Feature;
import ${package}.pages.HomePage;
import org.testng.annotations.Test;

/**
 * The Home page (pages/home.yaml). Written by the page generator (--code --test):
 * a start, kept from now on. Sign in first if the page needs it. Run: mvn test -Ptestng
 */
@Feature("Home")
public class HomeTest extends BaseTest {

    @Test(groups = {"smoke"}, description = "The Home page opens")
    public void opens() {
        HomePage page = new HomePage().open();

        Verify.isTrue("Home page loaded", page::isLoaded);
    }
}
