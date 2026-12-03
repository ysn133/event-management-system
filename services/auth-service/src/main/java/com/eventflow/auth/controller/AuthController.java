package com.eventflow.auth.controller;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import com.eventflow.auth.dto.*;
import com.eventflow.auth.service.AuthService;
@RestController @RequestMapping("/api/auth")
public class AuthController {
    private final AuthService auth;
    public AuthController(AuthService auth) { this.auth=auth; }
    @PostMapping("/login")
    public ResponseEntity<LoginOutcome> login(@Valid @RequestBody LoginRequest request) {
        var result = auth.login(request);
        var status = result instanceof TotpChallengeResponse ? HttpStatus.ACCEPTED : HttpStatus.OK;
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore()).body(result);
    }

    @PostMapping("/login/totp")
    public ResponseEntity<LoginResponse> verifyTotp(@Valid @RequestBody TotpVerificationRequest request) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(auth.verifyTotp(request));
    }
    @GetMapping("/me") public AuthUserResponse me(@AuthenticationPrincipal Jwt jwt) { return auth.current(jwt.getSubject()); }
}
