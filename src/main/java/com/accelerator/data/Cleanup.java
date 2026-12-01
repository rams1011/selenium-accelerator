package com.accelerator.data;

import com.accelerator.config.ConfigManager;
import io.qameta.allure.Allure;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/**
 * Undo actions for the data a test creates. Register the undo right after creating something; the actions run
 * after the test or scenario, newest first, whether it passed or failed:
 * <pre>
 *   String id = api.post("/api/customers", customer).expectStatus(201).field("id");
 *   Cleanup.register("Delete customer " + id, () -> api.delete("/api/customers/" + id));
 * </pre>
 * A failing undo is reported as a broken step and logged, but does not fail the test, unless
 * {@code cleanup.fail.test=true}. {@code BaseTest} and the Cucumber hooks run it; elsewhere call {@link #runAll()}.
 */
public final class Cleanup {

    private static final Logger LOG = LoggerFactory.getLogger(Cleanup.class);
    private static final ThreadLocal<Deque<Action>> ACTIONS = ThreadLocal.withInitial(ArrayDeque::new);

    private Cleanup() {
    }

    @FunctionalInterface
    public interface Undo {
        void run() throws Exception;
    }

    private record Action(String description, Undo undo) {
    }

    public static void register(String description, Undo undo) {
        ACTIONS.get().push(new Action(description, undo));
    }

    /** Number of undo actions waiting on this thread. */
    public static int pending() {
        return ACTIONS.get().size();
    }

    /** Runs and forgets every registered undo, newest first. Returns the descriptions of those that failed. */
    public static List<String> runAll() {
        Deque<Action> actions = ACTIONS.get();
        List<String> failed = new ArrayList<>();
        while (!actions.isEmpty()) {
            Action a = actions.pop();
            try {
                Allure.step("Cleanup: " + a.description(), () -> a.undo().run());
            } catch (Throwable e) {
                // The Allure step above is already marked failed with the error.
                failed.add(a.description());
                LOG.warn("Cleanup '{}' failed: {}", a.description(), e.toString());
            }
        }
        ACTIONS.remove();
        if (!failed.isEmpty() && ConfigManager.getBoolean("cleanup.fail.test", false)) {
            throw new AssertionError("Cleanup failed: " + failed);
        }
        return failed;
    }
}
