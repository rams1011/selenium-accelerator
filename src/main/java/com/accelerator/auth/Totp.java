package com.accelerator.auth;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import java.time.Instant;
import java.util.Locale;

/**
 * One-time codes for test accounts with multi-factor sign-in (RFC 6238, as Google Authenticator, Microsoft
 * Authenticator and Okta Verify generate them). Give the test account's TOTP key (the Base32 text behind the QR
 * code) to the tests as a secret, e.g. {@code users.admin.totp}.
 */
public final class Totp {

    private static final String BASE32 = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";

    private Totp() {
    }

    /** The 6-digit code for now. */
    public static String code(String base32Secret) {
        return code(base32Secret, Instant.now(), 30, 6);
    }

    /**
     * A code that stays valid for at least {@code minSecondsLeft}: if the current code is about to expire, waits for
     * the next one, so a code isn't rejected because it expired while being typed.
     */
    public static String freshCode(String base32Secret, int minSecondsLeft) {
        long left = 30 - (Instant.now().getEpochSecond() % 30);
        if (left < minSecondsLeft) {
            try {
                Thread.sleep(left * 1000 + 200);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        return code(base32Secret);
    }

    public static String code(String base32Secret, Instant at, int periodSeconds, int digits) {
        byte[] key = decodeBase32(base32Secret);
        long counter = at.getEpochSecond() / periodSeconds;
        try {
            Mac mac = Mac.getInstance("HmacSHA1");
            mac.init(new SecretKeySpec(key, "HmacSHA1"));
            byte[] hash = mac.doFinal(ByteBuffer.allocate(8).putLong(counter).array());
            int offset = hash[hash.length - 1] & 0x0f;
            int binary = ((hash[offset] & 0x7f) << 24) | ((hash[offset + 1] & 0xff) << 16)
                    | ((hash[offset + 2] & 0xff) << 8) | (hash[offset + 3] & 0xff);
            int otp = binary % (int) Math.pow(10, digits);
            return String.format("%0" + digits + "d", otp);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HmacSHA1 is not available", e);
        }
    }

    static byte[] decodeBase32(String text) {
        String s = text.replace(" ", "").replace("-", "").replace("=", "").toUpperCase(Locale.ROOT);
        ByteBuffer out = ByteBuffer.allocate(s.length() * 5 / 8);
        int buffer = 0;
        int bits = 0;
        for (char c : s.toCharArray()) {
            int value = BASE32.indexOf(c);
            if (value < 0) {
                throw new IllegalArgumentException("Not a Base32 TOTP key: invalid character '" + c + "'");
            }
            buffer = (buffer << 5) | value;
            bits += 5;
            if (bits >= 8) {
                out.put((byte) (buffer >> (bits - 8)));
                bits -= 8;
            }
        }
        byte[] result = new byte[out.position()];
        out.flip();
        out.get(result);
        return result;
    }
}
