package com.eventflow.auth.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

public record TotpVerificationRequest(
        @NotNull @Pattern(regexp = "[A-Za-z0-9_-]{43}") String challengeId,
        @NotNull @Pattern(regexp = "[0-9]{6}") String code) {}
