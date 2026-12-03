package com.eventflow.auth.service;

import com.eventflow.auth.domain.AppUser;
import com.eventflow.auth.repository.AppUserRepository;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class AccountTotpService {
    private static final int SETUP_SECONDS = 300;
    private final AppUserRepository users;
    private final PasswordEncoder passwords;
    private final LoginTotp totp;
    private final TotpSecretStorage secrets;
    private final Clock clock;

    public record Status(boolean enabled, boolean managed) {}
    public record Setup(String secret, String email, long expiresIn) {}

    AccountTotpService(AppUserRepository users, PasswordEncoder passwords, LoginTotp totp, TotpSecretStorage secrets, Clock clock) {
        this.users = users;
        this.passwords = passwords;
        this.totp = totp;
        this.secrets = secrets;
        this.clock = clock;
    }

    public Status status(long id) {
        return statusOf(users.findById(id).orElseThrow(AccountTotpService::unknownAccount));
    }

    boolean required(AppUser user) {
        return user.getTotpSecret() != null || totp.isRequired(user.getEmail());
    }

    @Transactional
    public Setup start(long id, String password) {
        AppUser user = lock(id);
        assertSelfManaged(user);
        if (user.getTotpSecret() != null) throw conflict("La vérification en deux étapes est déjà activée.");
        checkPassword(user, password);
        String secret = totp.generateSecret();
        user.startTotpSetup(secrets.seal(id, secret, true), clock.instant().plusSeconds(SETUP_SECONDS));
        return new Setup(secret, user.getEmail(), SETUP_SECONDS);
    }

    @Transactional
    public Status enable(long id, String code) {
        AppUser user = lock(id);
        assertSelfManaged(user);
        if (user.getTotpSecret() != null) throw conflict("La vérification en deux étapes est déjà activée.");
        Instant now = clock.instant();
        if (user.getTotpPendingSecret() == null || user.getTotpPendingUntil() == null || !user.getTotpPendingUntil().isAfter(now)) {
            throw new ResponseStatusException(HttpStatus.GONE, "La configuration a expiré.");
        }
        totp.checkAttempt(id, now);
        String secret = secrets.open(id, user.getTotpPendingSecret(), true);
        long step = verifyCode(secret, code, now, -1, HttpStatus.FORBIDDEN);
        user.enableTotp(secrets.seal(id, secret, false), step);
        return statusOf(user);
    }

    @Transactional
    public Status disable(long id, String password, String code) {
        AppUser user = lock(id);
        assertSelfManaged(user);
        if (user.getTotpSecret() == null) throw conflict("La vérification en deux étapes est déjà désactivée.");
        checkPassword(user, password);
        Instant now = clock.instant();
        totp.checkAttempt(id, now);
        String secret = secrets.open(id, user.getTotpSecret(), false);
        verifyCode(secret, code, now, user.getTotpLastStep(), HttpStatus.FORBIDDEN);
        user.disableTotp();
        return statusOf(user);
    }

    @Transactional
    public AppUser verifyLogin(String challengeId, String code, Instant now) {
        long id = totp.challengeUser(challengeId, now);
        AppUser user = lock(id);
        if (totp.isRequired(user.getEmail())) {
            totp.verify(challengeId, code, now);
        } else {
            if (user.getTotpSecret() == null) {
                throw new ResponseStatusException(HttpStatus.GONE, "Vérification expirée. Reconnectez-vous.");
            }
            totp.checkAttempt(id, now);
            String secret = secrets.open(id, user.getTotpSecret(), false);
            long step = verifyCode(secret, code, now, user.getTotpLastStep(), HttpStatus.UNAUTHORIZED);
            totp.consume(challengeId);
            user.recordTotpStep(step);
        }
        return user;
    }

    private Status statusOf(AppUser user) {
        return new Status(required(user), totp.isRequired(user.getEmail()));
    }

    private void assertSelfManaged(AppUser user) {
        if (totp.isRequired(user.getEmail())) throw conflict("Ce compte de démonstration est configuré sur le serveur.");
    }

    private void checkPassword(AppUser user, String password) {
        if (password.getBytes(StandardCharsets.UTF_8).length > 72 || !passwords.matches(password, user.getPasswordHash())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Le mot de passe actuel est incorrect.");
        }
    }

    private static long verifyCode(String secret, String code, Instant now, long lastStep, HttpStatus invalidStatus) {
        long step = LoginTotp.matchingStep(LoginTotp.decodeSecret(secret), code, now, lastStep);
        if (step < 0) throw new ResponseStatusException(invalidStatus, "Code invalide ou déjà utilisé.");
        return step;
    }

    private AppUser lock(long id) { return users.findForUpdate(id).orElseThrow(AccountTotpService::unknownAccount); }
    private static ResponseStatusException unknownAccount() { return new ResponseStatusException(HttpStatus.UNAUTHORIZED); }
    private static ResponseStatusException conflict(String message) { return new ResponseStatusException(HttpStatus.CONFLICT, message); }
}
