package com.example.local;

import org.testng.annotations.AfterSuite;
import org.testng.annotations.BeforeSuite;

import java.io.IOException;

/**
 * Starts {@link LocalSite} before the framework suite and points the configuration at it, so no test in
 * testng-framework.xml depends on an outside site. List it first in the suite.
 */
public class LocalSiteSetup {

    @BeforeSuite(alwaysRun = true)
    public void startSite() throws IOException {
        String url = LocalSite.start();
        System.setProperty("base.url", url);
        // Test user "local" and the sign-in form, as a project would configure them
        System.setProperty("users.local.username", LocalSite.USER);
        System.setProperty("users.local.password", LocalSite.PASSWORD);   // in CI: UI_USERS_LOCAL_PASSWORD
        System.setProperty("auth.page", "Local Login");
        System.setProperty("auth.submit", "Sign in button");
        System.setProperty("auth.signed.in", "Local Home > Sign out button");
        // Fingerprints of the test pages go to target/, not into the source tree
        System.setProperty("healing.store", "target/test-fingerprints");
        // The local site answers fast: shorter waits keep the healing tests (which wait for broken locators) quick
        System.setProperty("timeout.explicit", "6");
    }

    @AfterSuite(alwaysRun = true)
    public void stopSite() {
        LocalSite.stop();
    }
}
