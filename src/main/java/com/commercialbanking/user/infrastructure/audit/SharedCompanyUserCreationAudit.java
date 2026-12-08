package com.commercialbanking.user.infrastructure.audit;

import com.commercialbanking.audit.api.AuditPort;
import com.commercialbanking.audit.api.CompanyUserCreatedAudit;
import com.commercialbanking.user.application.port.CompanyUserCreationAudit;
import com.commercialbanking.user.application.port.CompanyUserCreationAuthority.CreationScope;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Production adapter connecting the company user module
 * to the shared banking audit infrastructure.
 *
 * Translates authorized member creation information
 * into an immutable shared audit event.
 *
 * Does not perform independent database operations
 * or create a separate transaction.
 */
@Component
public class SharedCompanyUserCreationAudit
        implements CompanyUserCreationAudit {

    private final AuditPort auditPort;

    public SharedCompanyUserCreationAudit(
            AuditPort auditPort) {

        this.auditPort = Objects.requireNonNull(auditPort);
    }

    /**
     * Appends successful company member creation evidence
     * within the existing member creation transaction.
     *
     * Any audit failure must propagate to the caller
     * so that the member creation is rolled back.
     */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void memberCreated(
            CreationScope scope,
            UUID memberId,
            Instant eventAt,
            UUID correlationId) {

        // STEP 1:
        // Require the server-resolved authorization scope.
        // Never derive these values from client request data.
        Objects.requireNonNull(
                scope, "Creation scope is required"
        );

        // STEP 2:
        // Convert the user module's authorized command
        // information into the shared immutable audit event.
        CompanyUserCreatedAudit event =
                new CompanyUserCreatedAudit(
                        scope.bankId(),
                        scope.companyId(),
                        scope.actorRef(),
                        memberId,
                        correlationId,
                        eventAt
                );

        // STEP 3:
        // Delegate to the shared audit infrastructure.
        // Do not suppress persistence exceptions or retry
        // independently of the enclosing business transaction.
        auditPort.appendCompanyUserCreationSuccess(event);
    }
}