package com.accelerator.base;

import com.accelerator.auth.Auth;
import com.accelerator.config.ConfigManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.testng.SkipException;
import org.testng.annotations.BeforeMethod;

/**
 * Extend this for tests of pages behind the sign-in: each test starts signed in as the test user.
 * <pre>
 *   public class OrdersTest extends SignedInTest { ... }                 // signs in as auth.default.user
 *   protected String user() { return "approver"; }                       // another user for one class
 * </pre>
 * The user is {@code users.<alias>.username} in the config and the secret {@code users.<alias>.password}, e.g. the
 * environment variables UI_USERS_USER_USERNAME and UI_USERS_USER_PASSWORD. {@link Auth} signs in through the form
 * once per user per run and copies that session into later tests' browsers.
 * <p>
 * Without a configured user the tests are skipped ({@code auth.missing.user=skip}, for local runs) or fail
 * ({@code auth.missing.user=fail}, for CI, so a missing secret doesn't pass as a run with everything skipped).
 */
public abstract class SignedInTest extends BaseTest {

    private static final Logger LOG = LoggerFactory.getLogger(SignedInTest.class);

    /** The test user's alias: {@code auth.default.user} unless a class overrides it. */
    protected String user() {
        return ConfigManager.get("auth.default.user", "user");
    }

    /** Runs after {@link BaseTest#setUpBrowser} (TestNG runs a superclass's @BeforeMethod first). */
    @BeforeMethod(alwaysRun = true)
    public void signIn() {
        String alias = user();
        String key = "users." + alias + ".username";
        String username = ConfigManager.get(key);
        if (username == null || username.isBlank()) {
            String message = "No test user '" + alias + "': set " + ConfigManager.envName(key) + " and "
                    + ConfigManager.envName("users." + alias + ".password")
                    + " where the tests are started (IDE run configuration, terminal or CI)";
            if ("fail".equalsIgnoreCase(ConfigManager.get("auth.missing.user", "skip"))) {
                LOG.error("{}", message);
                throw new IllegalStateException(message);
            }
            LOG.warn("Skipped: {}", message);
            throw new SkipException(message);
        }
        try {
            Auth.signInAs(alias);
        } catch (RuntimeException | AssertionError e) {
            LOG.error("Sign-in as '{}' failed: {}", alias, e.getMessage());
            throw e;
        }
    }
}
