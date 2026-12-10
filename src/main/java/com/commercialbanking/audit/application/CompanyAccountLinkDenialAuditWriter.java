package com.commercialbanking.audit.application;

import com.commercialbanking.audit.api.CompanyAccountLinkDeniedAudit;
import com.commercialbanking.audit.infrastructure.persistence.AuditLogRepository;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;
import java.util.UUID;

/**
 * Independently persists denied account link operations.
 *
 * Must be invoked through the Spring-managed bean,
 * preferably after the rejected business transaction
 * has completed its rollback.
 */
@Service
public class CompanyAccountLinkDenialAuditWriter {

    private final AuditLogRepository repository;

    public CompanyAccountLinkDenialAuditWriter(
            AuditLogRepository repository
    ) {
        this.repository = repository;
    }

    /**
     * Denial evidence must survive business rollback.
     *
     * Unlike success auditing, this operation owns
     * an independent database transaction.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void appendDenied(
            CompanyAccountLinkDeniedAudit event
    ) {

        Objects.requireNonNull(
                event,
                "Denial audit event is required"
        );

        repository.insertCompanyAccountLinkDenied(
                UUID.randomUUID(),
                event
        );
    }
}