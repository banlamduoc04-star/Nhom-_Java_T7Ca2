package com.oism.infrastructure.security;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Locale;

/**
 * Kiem tra chu ky HMAC cua webhook (FR-SIM-01).
 * Chuoi duoc ky: {@code <timestamp>.<body tho>}, thuat toan HMAC-SHA256, khoa la bi mat ky cua key, ket qua hex.
 * Header X-Webhook-Signature: {@code sha256=<hex>} (hoac chi <hex>); X-Webhook-Timestamp: epoch giay.
 * Chong phat lai: timestamp lech gio may chu qua {@code tolerance} (ca hai phia) bi tu choi.
 * So sanh hang so thoi gian (MessageDigest.isEqual).
 */
public final class WebhookSignatureVerifier {

    public static final String SIGNATURE_HEADER = "X-Webhook-Signature";
    public static final String TIMESTAMP_HEADER = "X-Webhook-Timestamp";

    private static final String PREFIX = "sha256=";
    private static final int MAX_TIMESTAMP_CHARS = 12;

    private final Duration tolerance;
    private final Clock clock;

    public WebhookSignatureVerifier(Duration tolerance, Clock clock) {
        this.tolerance = tolerance;
        this.clock = clock;
    }

    public boolean verify(String secret, String timestampHeader, String signatureHeader, byte[] body) {
        if (secret == null || timestampHeader == null || signatureHeader == null || body == null) {
            return false;
        }
        long timestamp = parseTimestamp(timestampHeader.trim());
        if (timestamp < 0) {
            return false;
        }
        long skew = Math.abs(clock.instant().getEpochSecond() - timestamp);
        if (skew > tolerance.toSeconds()) {
            return false;
        }
        byte[] provided = parseSignature(signatureHeader);
        if (provided == null) {
            return false;
        }
        return MessageDigest.isEqual(provided, hmac(secret, timestamp, body));
    }

    /** Dung cho test va client mau: tinh chu ky hex. */
    public static String sign(String secret, long timestamp, byte[] body) {
        return HexFormat.of().formatHex(hmac(secret, timestamp, body));
    }

    private static byte[] hmac(String secret, long timestamp, byte[] body) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            mac.update((timestamp + ".").getBytes(StandardCharsets.UTF_8));
            return mac.doFinal(body);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HmacSHA256 không khả dụng", e);
        }
    }

    private static long parseTimestamp(String value) {
        if (value.isEmpty() || value.length() > MAX_TIMESTAMP_CHARS) {
            return -1;
        }
        for (int i = 0; i < value.length(); i++) {
            if (value.charAt(i) < '0' || value.charAt(i) > '9') {
                return -1;
            }
        }
        return Long.parseLong(value);
    }

    private static byte[] parseSignature(String header) {
        String value = header.trim().toLowerCase(Locale.ROOT);
        if (value.startsWith(PREFIX)) {
            value = value.substring(PREFIX.length());
        }
        try {
            return HexFormat.of().parseHex(value);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
