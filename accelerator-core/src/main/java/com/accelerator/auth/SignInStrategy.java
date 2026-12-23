package com.accelerator.auth;

import org.openqa.selenium.WebDriver;

/**
 * How a user signs in to the application under test. {@link FormSignIn} covers sign-in forms, including
 * identity-provider pages (Entra ID, Okta, Keycloak) that ask for the user name and password on separate screens
 * and then for a one-time code. For anything else (a token set in local storage, a test-only endpoint), implement
 * this interface and set {@code auth.strategy} to the class name; it needs a public no-argument constructor.
 */
public interface SignInStrategy {

    /** Signs in on the current browser. Called on a page of the application (base.url). */
    void signIn(WebDriver driver, Credentials user);

    /** True if the browser is signed in. Used to check a restored session; return false if unsure. */
    boolean isSignedIn(WebDriver driver);

    /**
     * Whether {@link #isSignedIn} can tell at all. When it can't, a stored session is never copied into another
     * browser: every browser signs in through {@link #signIn}.
     */
    default boolean canCheckSignedIn() {
        return true;
    }
}
