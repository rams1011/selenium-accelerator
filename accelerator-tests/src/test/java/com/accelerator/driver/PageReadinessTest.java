package com.accelerator.driver;

import org.testng.Assert;
import org.testng.annotations.AfterMethod;
import org.testng.annotations.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** The rules behind the wait before each action, and the message when a page doesn't settle. */
public class PageReadinessTest {

    @AfterMethod(alwaysRun = true)
    public void restore() {
        System.clearProperty("wait.ignore.urls");
    }

    private static Map<String, Object> idle() {
        Map<String, Object> s = new HashMap<>();
        s.put("ready", "complete");
        s.put("pending", 0);
        s.put("jq", 0);
        s.put("ng", true);
        s.put("ngHttp", 0);
        s.put("quietMs", 1000L);
        return s;
    }

    @Test
    public void eachKindOfBusyKeepsThePageBusy() {
        Assert.assertTrue(PageReadiness.isIdle(idle(), 300));
        for (Object[] busy : new Object[][]{{"ready", "loading"}, {"pending", 1}, {"jq", 1}, {"ng", false}, {"ngHttp", 2},
                {"quietMs", 100L}}) {
            Map<String, Object> s = idle();
            s.put((String) busy[0], busy[1]);
            Assert.assertFalse(PageReadiness.isIdle(s, 300), busy[0] + " = " + busy[1]);
        }
        Map<String, Object> older = new HashMap<>(Map.of("ready", "complete", "pending", 0, "jq", 0, "ng", true));
        Assert.assertTrue(PageReadiness.isIdle(older, 0), "a state without the newer keys");
    }

    @Test
    public void theWarningNamesTheCauseAndTheSetting() {
        Map<String, Object> s = idle();
        s.put("pending", 1);
        s.put("open", List.of("GET /api/poll"));
        s.put("ng", false);
        String why = PageReadiness.busy(s, 0);
        Assert.assertTrue(why.contains("1 request(s) still open [GET /api/poll]") && why.contains("wait.ignore.urls"), why);
        Assert.assertTrue(why.contains("Angular is not stable") && why.contains("wait.angular=false"), why);

        Map<String, Object> changing = idle();
        changing.put("quietMs", 50L);
        Assert.assertTrue(PageReadiness.busy(changing, 300).contains("wait.dom.quiet.ms"));
        Map<String, Object> jq = idle();
        jq.put("jq", 2);
        Assert.assertTrue(PageReadiness.busy(jq, 0).contains("jQuery has 2 request(s) open"));
    }

    @Test
    public void theTrackerScriptFollowsTheSettings() {
        String early = PageTracker.script(false, true);
        Assert.assertTrue(early.contains("var EARLY = true;"), "before the page's scripts");
        Assert.assertTrue(PageTracker.script(false, false).contains("var EARLY = false;"), "added later");
        Assert.assertTrue(early.contains("var IGNORE = [];"));

        System.setProperty("wait.ignore.urls", " /api/poll , analytics,");
        String ignoring = PageTracker.script(false, true);
        Assert.assertTrue(ignoring.contains("var IGNORE = [\"/api/poll\",\"analytics\"];"), "read again when it changes");
        Assert.assertEquals(PageTracker.ignoreList(" a,,b "), List.of("a", "b"));
    }
}
