package com.eventflow.evenement.planner;

import com.eventflow.evenement.exception.ApiError;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/evenements/plans")
class PlannerController {
    private final PlanService service;
    PlannerController(PlanService service) { this.service = service; }

    record Config(List<String> providers) {}
    record Brief(@NotNull @Pattern(regexp = "deepseek|openai") String provider, @NotBlank @Size(max = 2400) String brief,
                 @DecimalMin("0.01") @Digits(integer = 16, fraction = 2) BigDecimal budgetMaxMad) {}
    record Edit(@Positive long revision, @NotNull PlanDraft draft) {}
    record Revision(@Positive long revision) {}

    @GetMapping("/configuration") Config configuration() { return new Config(service.providers()); }
    @GetMapping List<PlanStore.Summary> recent(@AuthenticationPrincipal Jwt jwt) { return service.recent(owner(jwt)); }
    @GetMapping("/{id}") PlanService.View get(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) { return service.get(owner(jwt), id); }

    @PostMapping
    ResponseEntity<PlanService.View> generate(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody Brief request) {
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore())
                .body(service.generate(owner(jwt), jwt.getTokenValue(), request.provider(), request.brief(), request.budgetMaxMad()));
    }
    @PutMapping("/{id}")
    PlanService.View edit(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id, @Valid @RequestBody Edit request) {
        return service.edit(owner(jwt), id, request.revision(), request.draft());
    }
    @PostMapping("/{id}/approve")
    PlanService.View approve(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id, @Valid @RequestBody Revision request) {
        return service.approve(owner(jwt), id, request.revision());
    }
    @PostMapping("/{id}/reject")
    PlanService.View reject(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id, @Valid @RequestBody Revision request) {
        return service.reject(owner(jwt), id, request.revision());
    }
    @PostMapping("/{id}/run")
    PlanService.View run(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id, @Valid @RequestBody Revision request) {
        return service.runNext(owner(jwt), id, request.revision(), jwt.getTokenValue());
    }
    @PostMapping("/{id}/retry-expense")
    PlanService.View retryExpense(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id, @Valid @RequestBody Revision request) {
        return service.retryExpense(owner(jwt), id, request.revision(), jwt.getTokenValue());
    }

    @ExceptionHandler(ResponseStatusException.class)
    ResponseEntity<ApiError> problem(ResponseStatusException error) {
        return ResponseEntity.status(error.getStatusCode()).body(ApiError.of("PLANNER_ERROR", error.getReason()));
    }

    private long owner(Jwt jwt) {
        try { return Long.parseLong(jwt.getSubject()); }
        catch (NumberFormatException error) { throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Compte invalide."); }
    }
}
