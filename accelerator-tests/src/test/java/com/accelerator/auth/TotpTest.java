package com.accelerator.auth;

import org.testng.Assert;
import org.testng.annotations.DataProvider;
import org.testng.annotations.Test;

import java.nio.charset.StandardCharsets;
import java.time.Instant;

/** RFC 6238 appendix B test vectors (SHA-1, 8 digits). */
public class TotpTest {

    /** Base32 of the RFC's ASCII key "12345678901234567890". */
    private static final String KEY = "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ";

    @DataProvider
    public Object[][] vectors() {
        return new Object[][]{
                {59L, "94287082"}, {1111111109L, "07081804"}, {1111111111L, "14050471"},
                {1234567890L, "89005924"}, {2000000000L, "69279037"}, {20000000000L, "65353130"}};
    }

    @Test(dataProvider = "vectors")
    public void matchesTheRfcVectors(long epochSeconds, String expected) {
        Assert.assertEquals(Totp.code(KEY, Instant.ofEpochSecond(epochSeconds), 30, 8), expected);
    }

    @Test
    public void sixDigitCodesAreTheLastSixDigits() {
        Assert.assertEquals(Totp.code(KEY, Instant.ofEpochSecond(59), 30, 6), "287082");
        Assert.assertTrue(Totp.code(KEY).matches("\\d{6}"));
    }

    @Test
    public void base32IgnoresSpacesCaseAndPadding() {
        Assert.assertEquals(new String(Totp.decodeBase32("gezd gnbv gy3t qojq gezd gnbv gy3t qojq===="),
                StandardCharsets.US_ASCII), "12345678901234567890");
        Assert.expectThrows(IllegalArgumentException.class, () -> Totp.decodeBase32("not base32!"));
    }
}
