package com.accelerator.listeners;

import org.openqa.selenium.SessionNotCreatedException;
import org.testng.Assert;
import org.testng.SkipException;
import org.testng.annotations.Test;

/** Why a test was skipped, as TestListener logs it at DEBUG: the exception's class and first message line. */
public class SkipReasonTest {

    @Test
    public void theReasonIsTheExceptionsFirstLine() {
        Assert.assertEquals(TestListener.reason(new SkipException("No test user 'admin'\nmore")), "SkipException: No test user 'admin'");
        Assert.assertTrue(TestListener.reason(new SessionNotCreatedException("Could not start a new session. Response code 500"))
                .startsWith("SessionNotCreatedException: Could not start a new session"));
        Assert.assertEquals(TestListener.reason(new IllegalStateException()), "IllegalStateException");
        Assert.assertTrue(TestListener.reason(null).startsWith("no reason given"));
    }
}
