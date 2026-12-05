package com.oism.application.common;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * Ma hoa AES-256-GCM cho bi mat can doc lai duoc (bi mat ky HMAC webhook; NFR-SEC-01).
 * Khoa lay tu oism.webhook.signing-key (bien OISM_WEBHOOK_SIGNING_KEY, toi thieu 32 ky tu), bam SHA-256 thanh 32 byte.
 * De trong = tinh nang chu ky chua bat: isConfigured() = false, encrypt/decrypt bao loi.
 * Dinh dang luu: Base64URL(iv 12 byte || ciphertext || tag).
 */
@Component
public class SecretCipher {

    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;
    private static final int MIN_KEY_CHARS = 32;

    private final SecretKeySpec key;
    private final SecureRandom secureRandom = new SecureRandom();

    public SecretCipher(@Value("${oism.webhook.signing-key:}") String configuredKey) {
        if (configuredKey == null || configuredKey.isBlank()) {
            this.key = null;
            return;
        }
        if (configuredKey.length() < MIN_KEY_CHARS) {
            throw new IllegalStateException(
                    "oism.webhook.signing-key phải có ít nhất 32 ký tự (đặt biến môi trường OISM_WEBHOOK_SIGNING_KEY)");
        }
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(configuredKey.getBytes(StandardCharsets.UTF_8));
            this.key = new SecretKeySpec(digest, "AES");
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("SHA-256 không khả dụng", e);
        }
    }

    public boolean isConfigured() {
        return key != null;
    }

    public String encrypt(String plain) {
        requireKey();
        try {
            byte[] iv = new byte[IV_BYTES];
            secureRandom.nextBytes(iv);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
            byte[] encrypted = cipher.doFinal(plain.getBytes(StandardCharsets.UTF_8));
            byte[] out = new byte[IV_BYTES + encrypted.length];
            System.arraycopy(iv, 0, out, 0, IV_BYTES);
            System.arraycopy(encrypted, 0, out, IV_BYTES, encrypted.length);
            return Base64.getUrlEncoder().withoutPadding().encodeToString(out);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Không mã hóa được bí mật", e);
        }
    }

    /** Giai ma; khoa sai hoac du lieu bi sua -> IllegalStateException (GCM xac thuc tag). */
    public String decrypt(String stored) {
        requireKey();
        try {
            byte[] in = Base64.getUrlDecoder().decode(stored);
            if (in.length <= IV_BYTES) {
                throw new IllegalStateException("Bí mật mã hóa không hợp lệ");
            }
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, in, 0, IV_BYTES));
            byte[] plain = cipher.doFinal(in, IV_BYTES, in.length - IV_BYTES);
            return new String(plain, StandardCharsets.UTF_8);
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            throw new IllegalStateException("Không giải mã được bí mật", e);
        }
    }

    private void requireKey() {
        if (key == null) {
            throw new IllegalStateException("Chưa cấu hình oism.webhook.signing-key");
        }
    }
}
