package com.eventflow.auth.service;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
class TotpSecretStorage {
    private static final int NONCE_BYTES = 12;
    private final SecureRandom random = new SecureRandom();
    private final SecretKeySpec key;

    TotpSecretStorage(@Value("${AUTH_TOTP_ENCRYPTION_KEY:}") String configured,
                      @Value("${auth.jwt.secret}") String signingSecret) {
        String material = configured.isBlank() ? signingSecret : configured;
        if (material.getBytes(StandardCharsets.UTF_8).length < 32) {
            throw new IllegalArgumentException("The TOTP encryption key must contain at least 32 bytes");
        }
        try {
            Mac derivation = Mac.getInstance("HmacSHA256");
            derivation.init(new SecretKeySpec(material.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            key = new SecretKeySpec(derivation.doFinal("EventFlow account TOTP encryption v1".getBytes(StandardCharsets.UTF_8)), "AES");
        } catch (GeneralSecurityException error) {
            throw new IllegalStateException("TOTP encryption unavailable", error);
        }
    }

    String seal(long userId, String secret, boolean pending) {
        try {
            byte[] nonce = new byte[NONCE_BYTES];
            random.nextBytes(nonce);
            byte[] ciphertext = cipher(Cipher.ENCRYPT_MODE, userId, pending, nonce)
                    .doFinal(secret.getBytes(StandardCharsets.US_ASCII));
            return Base64.getEncoder().encodeToString(ByteBuffer.allocate(NONCE_BYTES + ciphertext.length)
                    .put(nonce).put(ciphertext).array());
        } catch (GeneralSecurityException failure) {
            throw new IllegalStateException("Cannot encrypt TOTP secret", failure);
        }
    }

    String open(long userId, String stored, boolean pending) {
        try {
            byte[] encoded = Base64.getDecoder().decode(stored);
            byte[] nonce = Arrays.copyOf(encoded, NONCE_BYTES);
            byte[] secret = cipher(Cipher.DECRYPT_MODE, userId, pending, nonce)
                    .doFinal(encoded, NONCE_BYTES, encoded.length - NONCE_BYTES);
            return new String(secret, StandardCharsets.US_ASCII);
        } catch (GeneralSecurityException | IllegalArgumentException failure) {
            throw new IllegalStateException("Cannot decrypt TOTP secret", failure);
        }
    }

    private Cipher cipher(int mode, long userId, boolean pending, byte[] nonce) throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(mode, key, new GCMParameterSpec(128, nonce));
        cipher.updateAAD(ByteBuffer.allocate(Long.BYTES + 1).putLong(userId).put((byte) (pending ? 1 : 0)).array());
        return cipher;
    }
}
