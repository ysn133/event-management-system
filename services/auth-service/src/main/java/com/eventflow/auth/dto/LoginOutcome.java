package com.eventflow.auth.dto;

public sealed interface LoginOutcome permits LoginResponse, TotpChallengeResponse {}
