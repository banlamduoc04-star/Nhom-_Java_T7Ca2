package com.oism.application.common;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** NFR-SEC-01: bi mat ky HMAC luu ma hoa AES-GCM, khong luu ro. */
class SecretCipherTest {

    private static final String KEY = "0123456789-0123456789-0123456789-xx";

    private final SecretCipher cipher = new SecretCipher(KEY);

    @Test
    void roundTripUsesRandomIvAndHidesPlaintext() {
        String enc = cipher.encrypt("whsec_abc");
        assertEquals("whsec_abc", cipher.decrypt(enc));
        assertNotEquals(enc, cipher.encrypt("whsec_abc"));
        assertFalse(enc.contains("whsec"));
    }

    @Test
    void wrongKeyOrTamperedDataIsRejected() {
        String enc = cipher.encrypt("whsec_abc");
        assertThrows(IllegalStateException.class, () -> new SecretCipher("0123456789-0123456789-0123456789-yy").decrypt(enc));
        String tampered = enc.substring(0, enc.length() - 2) + (enc.endsWith("AA") ? "BB" : "AA");
        assertThrows(IllegalStateException.class, () -> cipher.decrypt(tampered));
    }

    @Test
    void blankKeyMeansNotConfiguredAndShortKeyFailsFast() {
        SecretCipher none = new SecretCipher("");
        assertFalse(none.isConfigured());
        assertThrows(IllegalStateException.class, () -> none.encrypt("x"));
        assertTrue(cipher.isConfigured());
        assertThrows(IllegalStateException.class, () -> new SecretCipher("short"));
    }
}
