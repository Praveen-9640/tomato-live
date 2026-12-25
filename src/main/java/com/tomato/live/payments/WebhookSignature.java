package com.tomato.live.payments;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** Verifies {@code t=<unix seconds>,v1=<hex>} over {@code <t>.<raw body>}. */
public final class WebhookSignature {
    public enum Result { VALID, MALFORMED, STALE, MISMATCH }

    private WebhookSignature() {
    }

    public static Result verify(String header, byte[] body, String secret, long nowSeconds, long tolerance) {
        if (header == null) {
            return Result.MALFORMED;
        }
        String timestamp = null;
        String signature = null;
        for (String part : header.split(",")) {
            String p = part.trim();
            if (p.startsWith("t=")) {
                timestamp = p.substring(2);
            } else if (p.startsWith("v1=")) {
                signature = p.substring(3);
            }
        }
        if (timestamp == null || signature == null || !timestamp.matches("\\d{1,12}")) {
            return Result.MALFORMED;
        }
        byte[] supplied;
        try {
            supplied = HexFormat.of().parseHex(signature);
        } catch (IllegalArgumentException e) {
            return Result.MALFORMED;
        }
        if (!MessageDigest.isEqual(sign(secret, timestamp, body), supplied)) {
            return Result.MISMATCH;
        }
        return Math.abs(nowSeconds - Long.parseLong(timestamp)) > tolerance ? Result.STALE : Result.VALID;
    }

    public static byte[] sign(String secret, String timestamp, byte[] body) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            mac.update((timestamp + ".").getBytes(StandardCharsets.UTF_8));
            return mac.doFinal(body);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
