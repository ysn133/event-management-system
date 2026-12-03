package com.eventflow.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

class LoginTotpTests {
    // Published RFC 6238 test key. Not a deployment credential.
    static final String TEST_BASE32 = "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ";
    static final byte[] TEST_KEY = "12345678901234567890".getBytes(StandardCharsets.US_ASCII);

    @Test
    void matchesPublishedSha1TestVectorTruncatedToSixDigits() {
        assertThat(LoginTotp.codeForStep(TEST_KEY, 59 / 30)).isEqualTo("287082");
    }

    @Test
    void consumesTheChallengeAndRejectsTheSameCodeAcrossChallenges() {
        var totp = new LoginTotp("tester@example.com", TEST_BASE32);
        var now = Instant.ofEpochSecond(1111111109);
        var first = totp.start(42, now);
        var second = totp.start(42, now);
        var code = LoginTotp.codeForStep(TEST_KEY, now.getEpochSecond() / 30);

        assertThat(totp.verify(first.challengeId(), code, now)).isEqualTo(42);
        assertStatus(410, () -> totp.verify(first.challengeId(), code, now));
        assertStatus(401, () -> totp.verify(second.challengeId(), code, now));
        assertStatus(410, () -> totp.verify(second.challengeId(), code, now.plusSeconds(120)));
    }

    @Test
    void limitsGuessesEvenWhenTheCallerCreatesNewChallenges() {
        var totp = new LoginTotp("tester@example.com", TEST_BASE32);
        var now = Instant.ofEpochSecond(59);
        for (int i = 0; i < 5; i++) {
            var request = totp.start(42, now);
            assertStatus(401, () -> totp.verify(request.challengeId(), "999999", now));
        }
        var request = totp.start(42, now);
        assertStatus(429, () -> totp.verify(request.challengeId(), "287082", now));
    }

    private static void assertStatus(int status, Runnable run) {
        assertThatThrownBy(run::run).isInstanceOfSatisfying(ResponseStatusException.class,
                error -> assertThat(error.getStatusCode().value()).isEqualTo(status));
    }
}
