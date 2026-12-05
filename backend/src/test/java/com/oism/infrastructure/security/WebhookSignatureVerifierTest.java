package com.oism.infrastructure.security;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** FR-SIM-01: chu ky HMAC-SHA256 "timestamp.body" va cua so chong phat lai. */
class WebhookSignatureVerifierTest {

    private static final Instant NOW = Instant.parse("2026-12-04T03:00:00Z");
    private static final long TS = NOW.getEpochSecond();
    private static final byte[] BODY = "{\"a\":1}".getBytes(StandardCharsets.UTF_8);

    private final WebhookSignatureVerifier verifier =
            new WebhookSignatureVerifier(Duration.ofSeconds(300), Clock.fixed(NOW, ZoneOffset.UTC));

    private String sign(long ts) {
        return WebhookSignatureVerifier.sign("sec", ts, BODY);
    }

    @Test
    void signMatchesKnownVector() {
        // openssl: printf '1796353200.{"a":1}' | openssl dgst -sha256 -hmac sec
        assertEquals("78bf2594268d2ad74b5f9a54719eab95cc1344618b465fb9fd9e0721dd97b01d", sign(TS));
    }

    @Test
    void acceptsBareHexAndSha256PrefixAnyCase() {
        assertTrue(verifier.verify("sec", String.valueOf(TS), sign(TS), BODY));
        assertTrue(verifier.verify("sec", " " + TS + " ", "sha256=" + sign(TS).toUpperCase(), BODY));
    }

    @Test
    void rejectsWrongSecretTamperedBodyOrTimestamp() {
        assertFalse(verifier.verify("other", String.valueOf(TS), sign(TS), BODY));
        assertFalse(verifier.verify("sec", String.valueOf(TS), sign(TS), "{\"a\":2}".getBytes(StandardCharsets.UTF_8)));
        assertFalse(verifier.verify("sec", String.valueOf(TS + 1), sign(TS), BODY));
    }

    @Test
    void rejectsReplayOutsideToleranceBothDirections() {
        assertTrue(verifier.verify("sec", String.valueOf(TS - 300), sign(TS - 300), BODY));
        assertFalse(verifier.verify("sec", String.valueOf(TS - 301), sign(TS - 301), BODY));
        assertFalse(verifier.verify("sec", String.valueOf(TS + 301), sign(TS + 301), BODY));
    }

    @Test
    void rejectsMissingOrMalformedInputs() {
        assertFalse(verifier.verify("sec", String.valueOf(TS), null, BODY));
        assertFalse(verifier.verify("sec", null, sign(TS), BODY));
        assertFalse(verifier.verify("sec", String.valueOf(TS), "", BODY));
        assertFalse(verifier.verify("sec", String.valueOf(TS), "zzzz", BODY));
        assertFalse(verifier.verify("sec", String.valueOf(TS), "abc", BODY));
        assertFalse(verifier.verify("sec", "12ab", sign(TS), BODY));
        assertFalse(verifier.verify("sec", "-5", sign(TS), BODY));
        assertFalse(verifier.verify("sec", "99999999999999999999", sign(TS), BODY));
    }
}
