package com.eventflow.auth.domain;
import jakarta.persistence.*;
import java.time.Instant;
@Entity
@Table(name="app_users")
public class AppUser {
    @Id @GeneratedValue(strategy=GenerationType.IDENTITY) private Long id;
    @Column(nullable=false,unique=true,length=255) private String email;
    @Column(nullable=false,length=150) private String nom;
    @Column(name="password_hash",nullable=false,length=255) private String passwordHash;
    @Column(name="totp_secret", length=128) private String totpSecret;
    @Column(name="totp_last_step") private Long totpLastStep;
    @Column(name="totp_pending_secret", length=128) private String totpPendingSecret;
    @Column(name="totp_pending_until") private Instant totpPendingUntil;
    protected AppUser() {}
    public AppUser(String email, String nom, String passwordHash) { this.email=email; this.nom=nom; this.passwordHash=passwordHash; }
    public Long getId() { return id; }
    public String getEmail() { return email; }
    public String getNom() { return nom; }
    public String getPasswordHash() { return passwordHash; }
    public String getTotpSecret() { return totpSecret; }
    public long getTotpLastStep() { return totpLastStep == null ? -1 : totpLastStep; }
    public String getTotpPendingSecret() { return totpPendingSecret; }
    public Instant getTotpPendingUntil() { return totpPendingUntil; }
    public void startTotpSetup(String encryptedSecret, Instant expiresAt) {
        totpPendingSecret = encryptedSecret;
        totpPendingUntil = expiresAt;
    }
    public void enableTotp(String encryptedSecret, long step) {
        totpSecret = encryptedSecret;
        totpLastStep = step;
        totpPendingSecret = null;
        totpPendingUntil = null;
    }
    public void recordTotpStep(long step) { totpLastStep = step; }
    public void disableTotp() {
        totpSecret = null;
        totpLastStep = null;
        totpPendingSecret = null;
        totpPendingUntil = null;
    }
}
