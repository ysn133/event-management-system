package com.eventflow.budget.domain;

import java.util.UUID;

import org.hibernate.annotations.OnDelete;
import org.hibernate.annotations.OnDeleteAction;
import jakarta.persistence.*;

@Entity
@Table(name = "depense_create_requests",
        uniqueConstraints = @UniqueConstraint(name = "uq_depense_create_budget_request", columnNames = {"budget_id", "request_id"}))
public class DepenseCreateReceipt {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "budget_id", nullable = false)
    @OnDelete(action = OnDeleteAction.CASCADE)
    private Budget budget;

    @Column(name = "request_id", nullable = false)
    private UUID requestId;

    @Column(name = "depense_id", nullable = false)
    private Long depenseId;

    @Column(nullable = false, length = 64)
    private String fingerprint;

    protected DepenseCreateReceipt() {}

    public DepenseCreateReceipt(Budget budget, UUID requestId, Long depenseId, String fingerprint) {
        this.budget = budget;
        this.requestId = requestId;
        this.depenseId = depenseId;
        this.fingerprint = fingerprint;
    }

    public Long getDepenseId() { return depenseId; }
    public String getFingerprint() { return fingerprint; }
}
