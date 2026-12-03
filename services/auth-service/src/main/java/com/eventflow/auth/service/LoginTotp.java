package com.eventflow.auth.service;

import com.eventflow.auth.dto.TotpChallengeResponse;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Base64;
import java.util.HashMap;
import java.util.Locale;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/** Short-lived login challenges and per-account verification limits on the Auth instance. */
@Service
public class LoginTotp {
    private static final int CHALLENGE_SECONDS = 120;
    private static final int MAX_CHALLENGES = 512;
    private static final int MAX_ATTEMPTS = 5;
    private static final int ATTEMPT_WINDOW_SECONDS = 60;
    private static final String BASE32 = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";

    private final String email;
    private final byte[] secret;
    private final SecureRandom random = new SecureRandom();
    private final HashMap<String, Challenge> challenges = new HashMap<>();
    private final HashMap<Long, ArrayDeque<Instant>> attempts = new HashMap<>();
    private long lastAcceptedStep = -1;

    private record Challenge(long userId, Instant expiresAt) {}

    public LoginTotp(@Value("${auth.totp.email}") String email, @Value("${auth.totp.secret}") String secret) {
        this.email = email.strip().toLowerCase(Locale.ROOT);
        String key = secret.strip().toUpperCase(Locale.ROOT);
        if (this.email.isEmpty() != key.isEmpty()) {
            throw new IllegalArgumentException("Configure AUTH_TOTP_EMAIL and AUTH_TOTP_SECRET together");
        }
        this.secret = key.isEmpty() ? null : decodeSecret(key);
    }

    boolean isRequired(String userEmail) {
        return secret != null && email.equalsIgnoreCase(userEmail);
    }

    synchronized TotpChallengeResponse start(long userId, Instant now) {
        challenges.values().removeIf(challenge -> !challenge.expiresAt().isAfter(now));
        if (challenges.size() >= MAX_CHALLENGES) throw tooManyAttempts();
        if (challenges.values().stream().filter(challenge -> challenge.userId() == userId).count() >= 8) {
            throw tooManyAttempts();
        }
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String id = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        challenges.put(id, new Challenge(userId, now.plusSeconds(CHALLENGE_SECONDS)));
        return new TotpChallengeResponse(id, CHALLENGE_SECONDS);
    }

    synchronized long verify(String challengeId, String code, Instant now) {
        long userId = challengeUser(challengeId, now);
        checkAttempt(userId, now);
        long step = matchingStep(secret, code, now, lastAcceptedStep);
        if (step < 0) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Code invalide ou déjà utilisé.");
        }
        lastAcceptedStep = step;
        consume(challengeId);
        return userId;
    }

    synchronized long challengeUser(String challengeId, Instant now) {
        var challenge = challenges.get(challengeId);
        if (challenge == null || !challenge.expiresAt().isAfter(now)) {
            challenges.remove(challengeId);
            throw new ResponseStatusException(HttpStatus.GONE, "Vérification expirée. Reconnectez-vous.");
        }
        return challenge.userId();
    }

    synchronized void consume(String challengeId) {
        if (challenges.remove(challengeId) == null) {
            throw new ResponseStatusException(HttpStatus.GONE, "Vérification expirée. Reconnectez-vous.");
        }
    }

    synchronized void checkAttempt(long userId, Instant now) {
        Instant cutoff = now.minusSeconds(ATTEMPT_WINDOW_SECONDS);
        attempts.values().removeIf(bucket -> !bucket.peekLast().isAfter(cutoff));
        var bucket = attempts.computeIfAbsent(userId, ignored -> new ArrayDeque<>());
        while (!bucket.isEmpty() && !bucket.peekFirst().isAfter(cutoff)) bucket.removeFirst();
        if (bucket.size() >= MAX_ATTEMPTS) throw tooManyAttempts();
        bucket.addLast(now);
    }

    static long matchingStep(byte[] key, String code, Instant now, long lastStep) {
        long step = now.getEpochSecond() / 30;
        for (long candidate = step - 1; candidate <= step + 1; candidate++) {
            if (candidate < 0 || candidate <= lastStep) continue;
            String expected = codeForStep(key, candidate);
            if (MessageDigest.isEqual(expected.getBytes(StandardCharsets.US_ASCII), code.getBytes(StandardCharsets.US_ASCII))) {
                return candidate;
            }
        }
        return -1;
    }

    String generateSecret() {
        byte[] bytes = new byte[20];
        random.nextBytes(bytes);
        StringBuilder result = new StringBuilder(32);
        int bits = 0, buffer = 0;
        for (byte value : bytes) {
            buffer = (buffer << 8) | (value & 0xff);
            bits += 8;
            while (bits >= 5) {
                bits -= 5;
                result.append(BASE32.charAt((buffer >> bits) & 31));
            }
        }
        return result.toString();
    }

    private static ResponseStatusException tooManyAttempts() {
        return new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Trop de tentatives. Réessayez dans un instant.");
    }

    static String codeForStep(byte[] secret, long step) {
        try {
            Mac hmac = Mac.getInstance("HmacSHA1");
            hmac.init(new SecretKeySpec(secret, "HmacSHA1"));
            byte[] digest = hmac.doFinal(ByteBuffer.allocate(Long.BYTES).putLong(step).array());
            int offset = digest[digest.length - 1] & 0x0f;
            int value = ByteBuffer.wrap(digest, offset, Integer.BYTES).getInt() & Integer.MAX_VALUE;
            return String.format(Locale.ROOT, "%06d", value % 1_000_000);
        } catch (GeneralSecurityException failure) {
            throw new IllegalStateException("TOTP provider unavailable", failure);
        }
    }

    static byte[] decodeSecret(String key) {
        if (!key.matches("[A-Z2-7]{32}")) {
            throw new IllegalArgumentException("AUTH_TOTP_SECRET must be a 32-character Base32 key");
        }
        byte[] result = new byte[20];
        int bits = 0, buffer = 0, index = 0;
        for (char c : key.toCharArray()) {
            buffer = (buffer << 5) | BASE32.indexOf(c);
            bits += 5;
            if (bits >= 8) {
                bits -= 8;
                result[index++] = (byte) (buffer >> bits);
            }
        }
        return result;
    }
}
