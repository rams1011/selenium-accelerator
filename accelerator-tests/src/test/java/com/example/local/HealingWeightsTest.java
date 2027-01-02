package com.example.local;

import com.accelerator.base.BaseTest;
import com.accelerator.config.Resources;
import io.qameta.allure.Description;
import io.qameta.allure.Feature;
import org.openqa.selenium.JavascriptExecutor;
import org.testng.Assert;
import org.testng.annotations.Test;

import java.util.Map;

/** Phase 7: what the project's heals taught changes which element a heal picks. */
@Feature("Framework: learned healing weights")
public class HealingWeightsTest extends BaseTest {

    /** As Healer runs it. */
    private static String healJs() {
        return Resources.builtIn("accelerator/describe.js") + Resources.builtIn("accelerator/heal.js");
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> heal(Map<String, Object> fp, Map<String, Double> learned) {
        return (Map<String, Object>) ((JavascriptExecutor) driver()).executeScript(healJs(), fp, learned);
    }

    @Test
    @Description("An app whose ids change but texts stay: with that learned, the text wins over the id")
    public void learnedWeightsDecideBetweenTheIdAndTheText() {
        driver().get("data:text/html,<button id=save>Delete everything</button> <button id=other>Save</button>");
        // the Save button as it was: id "save", text "Save". Now the id is on another button.
        Map<String, Object> fp = Map.of("tag", "button", "attrs", Map.of("id", "save"), "text", "save",
                "classes", java.util.List.of(), "x", 8, "y", 8);

        Map<String, Object> builtIn = heal(fp, Map.of());
        Assert.assertEquals(builtIn.get("locator"), "id=save", "built-in weights: the id counts most: " + builtIn);
        Assert.assertTrue(((java.util.List<?>) builtIn.get("compared")).containsAll(java.util.List.of("id", "text", "position")));

        Map<String, Object> learned = heal(fp, Map.of("id", 0.25, "text", 2.0));
        Assert.assertEquals(learned.get("locator"), "id=other", "ids proved unreliable here: " + learned);
        Assert.assertEquals(learned.get("why"), "text, tag");
    }
}
