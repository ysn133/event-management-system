package com.eventflow.auth.dto;

public record TotpChallengeResponse(String challengeId, long expiresIn) implements LoginOutcome {}
