package com.eventflow.auth.dto;
public record LoginResponse(String accessToken,String tokenType,long expiresIn,AuthUserResponse user) implements LoginOutcome {}
