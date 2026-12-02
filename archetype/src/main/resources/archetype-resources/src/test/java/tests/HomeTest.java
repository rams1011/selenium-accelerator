package ${package}.tests;

import ${package}.pages.HomePage;
import com.accelerator.base.BaseTest;
import io.qameta.allure.Feature;
import org.testng.Assert;
import org.testng.annotations.Test;

/** A first page-object test: replace it with your own. Run: mvn test -Ptestng */
@Feature("Home")
public class HomeTest extends BaseTest {

    @Test(groups = {"smoke"})
    public void homePageOpens() {
        HomePage home = new HomePage().open();
        Assert.assertTrue(home.isShown(), "the home page is shown");
    }
}
