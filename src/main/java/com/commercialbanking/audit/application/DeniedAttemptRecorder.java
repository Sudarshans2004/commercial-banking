package com.commercialbanking.audit.application;

import com.commercialbanking.audit.api.BankAccountDeniedAudit;
import com.commercialbanking.audit.api.DenialAuditPort;

import com.commercialbanking.audit.infrastructure.persistence.AuditLogRepository;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;
import java.util.UUID;

/**
 * Shared application service responsible for
 * independently persisting denied business attempts.
 *
 * Unlike successful mutation auditing, denial
 * auditing must not participate in a business
 * transaction that is being rolled back.
 *
 * Related requirements:
 * FR-038, FR-039 and BR-038.
 */
@Service
public class DeniedAttemptRecorder
        implements DenialAuditPort {

    private static final Logger log =
            LoggerFactory.getLogger(
                    DeniedAttemptRecorder.class
            );

    private final AuditLogRepository repository;

    public DeniedAttemptRecorder(
            AuditLogRepository repository
    ) {

        this.repository = repository;
    }

    /**
     * Appends denial evidence in an independent
     * database transaction.
     *
     * REQUIRES_NEW suspends an existing transaction,
     * if present, and starts a separate transaction.
     *
     * The denial audit can therefore commit independently
     * of a rejected business mutation.
     */
    @Override
    @Transactional(
            propagation = Propagation.REQUIRES_NEW
    )
    public void appendDenial(
            BankAccountDeniedAudit event
    ) {

        Objects.requireNonNull(
                event,
                "Denial audit event is required"
        );

        // Audit record identity is generated internally.
        UUID auditId = UUID.randomUUID();

        /*
         * Persistence failures must propagate to the
         * calling boundary so audit-store failures
         * can be detected and handled explicitly.
         */
        repository.insertBankAccountDenied(
                auditId,
                event
        );

        // Do not log raw request data or target details.
        log.debug(
                "Bank account denial audit inserted "
                        + "into independent transaction"
        );
    }
}