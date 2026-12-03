package com.eventflow.auth.controller;

import com.eventflow.auth.service.AccountTotpService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/auth/totp")
public class AccountTotpController {
    private final AccountTotpService accounts;

    public AccountTotpController(AccountTotpService accounts) { this.accounts = accounts; }

    public record PasswordRequest(@NotNull @Size(min = 1, max = 72) String password) {}
    public record CodeRequest(@NotNull @Pattern(regexp = "[0-9]{6}") String code) {}
    public record DisableRequest(
            @NotNull @Size(min = 1, max = 72) String password,
            @NotNull @Pattern(regexp = "[0-9]{6}") String code) {}

    @GetMapping
    public ResponseEntity<AccountTotpService.Status> status(@AuthenticationPrincipal Jwt jwt) {
        return privateResponse(accounts.status(accountId(jwt)));
    }

    @PostMapping("/setup")
    public ResponseEntity<AccountTotpService.Setup> setup(@AuthenticationPrincipal Jwt jwt,
                                                         @Valid @RequestBody PasswordRequest request) {
        return privateResponse(accounts.start(accountId(jwt), request.password()));
    }

    @PostMapping("/enable")
    public ResponseEntity<AccountTotpService.Status> enable(@AuthenticationPrincipal Jwt jwt,
                                                           @Valid @RequestBody CodeRequest request) {
        return privateResponse(accounts.enable(accountId(jwt), request.code()));
    }

    @PostMapping("/disable")
    public ResponseEntity<AccountTotpService.Status> disable(@AuthenticationPrincipal Jwt jwt,
                                                            @Valid @RequestBody DisableRequest request) {
        return privateResponse(accounts.disable(accountId(jwt), request.password(), request.code()));
    }

    private static long accountId(Jwt jwt) { return Long.parseLong(jwt.getSubject()); }
    private static <T> ResponseEntity<T> privateResponse(T body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
    }
}
