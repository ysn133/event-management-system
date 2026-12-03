package com.eventflow.auth.service;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.eventflow.auth.domain.AppUser;
import com.eventflow.auth.repository.AppUserRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(properties = {
        "auth.totp.email=totp-test@example.com",
        "auth.totp.secret=" + LoginTotpTests.TEST_BASE32,
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
class LoginTotpIntegrationTests {
    @Autowired MockMvc mvc;
    @Autowired AppUserRepository users;
    @Autowired PasswordEncoder passwords;
    @Autowired ObjectMapper json;

    @Test
    void protectedAccountGetsJwtOnlyAfterAValidAuthenticatorCode() throws Exception {
        users.save(new AppUser("totp-test@example.com", "Test authentificateur", passwords.encode("test-password-123")));
        mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"totp-test@example.com\",\"password\":\"wrong\"}"))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.challengeId").doesNotExist());

        var login = mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"totp-test@example.com\",\"password\":\"test-password-123\"}"))
                .andExpect(status().isAccepted()).andExpect(jsonPath("$.accessToken").doesNotExist()).andReturn();
        var challenge = json.readTree(login.getResponse().getContentAsString()).get("challengeId").asText();
        mvc.perform(get("/api/auth/me").header("Authorization", "Bearer " + challenge))
                .andExpect(status().isUnauthorized());

        var code = LoginTotp.codeForStep(LoginTotpTests.TEST_KEY, Instant.now().getEpochSecond() / 30);
        var verification = post("/api/auth/login/totp").contentType(MediaType.APPLICATION_JSON)
                .content("{\"challengeId\":\"" + challenge + "\",\"code\":\"" + code + "\"}");
        var verified = mvc.perform(verification).andExpect(status().isOk()).andReturn();
        var token = json.readTree(verified.getResponse().getContentAsString()).get("accessToken").asText();
        mvc.perform(get("/api/auth/me").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.email").value("totp-test@example.com"));
        mvc.perform(verification).andExpect(status().isGone());
    }
}
