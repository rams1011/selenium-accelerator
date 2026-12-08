package com.accelerator.auth;

import org.testng.Assert;
import org.testng.annotations.Test;

/** A sign-in element that isn't defined: the error suggests a known element that fits the auth.* setting. */
public class SignInSettingExampleTest {

    private static final String MISSING = "Element 'Sign in button' is not defined in pages/login.yaml, pages/common.yaml."
            + " Known elements: [Forgot your password? link, LOGIN button, Loader div message, Password, Sahayog link,"
            + " System message container, UKnowva link, Username]";

    @Test
    public void aKnownElementThatFitsTheSettingIsSuggested() {
        Assert.assertEquals(FormSignIn.example("auth.submit", MISSING), "LOGIN button");
        Assert.assertEquals(FormSignIn.example("auth.username", MISSING), "Username");
        Assert.assertEquals(FormSignIn.example("auth.password", MISSING), "Password");
        Assert.assertEquals(FormSignIn.example("auth.otp", MISSING), "<one of the known elements>");
        Assert.assertEquals(FormSignIn.example("auth.submit", "Page 'X' has no file"), "<element name>");
    }
}
