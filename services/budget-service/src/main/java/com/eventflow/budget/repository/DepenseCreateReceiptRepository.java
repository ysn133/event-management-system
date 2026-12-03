package com.eventflow.budget.repository;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import com.eventflow.budget.domain.DepenseCreateReceipt;

public interface DepenseCreateReceiptRepository extends JpaRepository<DepenseCreateReceipt, Long> {
    Optional<DepenseCreateReceipt> findByBudget_IdAndRequestId(Long budgetId, UUID requestId);
}
