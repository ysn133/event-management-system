package com.eventflow.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.eventflow.auth.domain.AppUser;
import com.eventflow.auth.repository.AppUserRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:account_totp_test;MODE=PostgreSQL;DB_CLOSE_DELAY=-1")
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AccountTotpIntegrationTests {
    private static final String EMAIL = "settings-test@example.com";
    private static final String PASSWORD = "test-password-123";

    @TestConfiguration
    static class FixedTime {
        @Bean @Primary Clock exerciseClock() { return Clock.fixed(Instant.now(), ZoneOffset.UTC); }
    }

    @Autowired MockMvc mvc;
    @Autowired AppUserRepository users;
    @Autowired PasswordEncoder passwords;
    @Autowired ObjectMapper json;
    @Autowired Clock clock;

    @Test
    void accountCanPairSignInAndUnpairWithoutChangingOtherAccounts() throws Exception {
        AppUser account = users.save(new AppUser(EMAIL, "Compte test", passwords.encode(PASSWORD)));
        users.save(new AppUser("other@example.com", "Autre compte", passwords.encode(PASSWORD)));
        String token = field(login().andExpect(status().isOk()), "accessToken");
        mvc.perform(get("/api/auth/totp")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/auth/totp").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.enabled").value(false));

        securityPost("setup", token, "{\"password\":\"wrong\"}").andExpect(status().isForbidden());
        String setupKey = field(securityPost("setup", token, "{\"password\":\"" + PASSWORD + "\"}")
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store")), "secret");
        assertThat(users.findById(account.getId()).orElseThrow().getTotpPendingSecret()).doesNotContain(setupKey);
        login().andExpect(status().isOk()); // Showing the QR does not enable MFA.

        byte[] otpKey = LoginTotp.decodeSecret(setupKey);
        long step = clock.instant().getEpochSecond() / 30;
        String pairingCode = LoginTotp.codeForStep(otpKey, step - 1);
        String loginCode = LoginTotp.codeForStep(otpKey, step);
        String disableCode = LoginTotp.codeForStep(otpKey, step + 1);
        var validCodes = Set.copyOf(java.util.List.of(pairingCode, loginCode, disableCode));
        String wrongCode = java.util.stream.Stream.of("999999", "999998", "999997", "999996")
                .filter(candidate -> !validCodes.contains(candidate)).findFirst().orElseThrow();

        securityPost("enable", token, "{\"code\":\"" + wrongCode + "\"}").andExpect(status().isForbidden());
        securityPost("enable", token, "{\"code\":\"" + pairingCode + "\"}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.enabled").value(true));
        var saved = users.findById(account.getId()).orElseThrow();
        assertThat(saved.getTotpPendingSecret()).isNull();
        assertThat(saved.getTotpSecret()).isNotBlank().doesNotContain(setupKey);
        mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"other@example.com\",\"password\":\"" + PASSWORD + "\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.accessToken").exists());
        String challenge = field(login().andExpect(status().isAccepted())
                .andExpect(jsonPath("$.accessToken").doesNotExist()), "challengeId");
        verify(challenge, pairingCode).andExpect(status().isUnauthorized());
        String verifiedToken = field(verify(challenge, loginCode).andExpect(status().isOk()), "accessToken");

        securityPost("disable", verifiedToken, "{\"password\":\"wrong\",\"code\":\"" + disableCode + "\"}")
                .andExpect(status().isForbidden());
        securityPost("disable", verifiedToken, "{\"password\":\"" + PASSWORD + "\",\"code\":\"" + disableCode + "\"}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.enabled").value(false));
        assertThat(users.findById(account.getId()).orElseThrow().getTotpSecret()).isNull();
        login().andExpect(status().isOk());
    }

    private ResultActions login() throws Exception {
        return mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"" + EMAIL + "\",\"password\":\"" + PASSWORD + "\"}"));
    }

    private ResultActions verify(String challengeId, String code) throws Exception {
        return mvc.perform(post("/api/auth/login/totp").contentType(MediaType.APPLICATION_JSON)
                .content("{\"challengeId\":\"" + challengeId + "\",\"code\":\"" + code + "\"}"));
    }

    private ResultActions securityPost(String path, String token, String body) throws Exception {
        return mvc.perform(post("/api/auth/totp/" + path).header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private String field(ResultActions response, String name) throws Exception {
        return json.readTree(response.andReturn().getResponse().getContentAsString()).get(name).asText();
    }
}
