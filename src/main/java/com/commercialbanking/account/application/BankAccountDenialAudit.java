package com.commercialbanking.account.application;

import com.commercialbanking.audit.api.BankAccountDeniedAudit;
import com.commercialbanking.audit.api.BankAccountDeniedAudit.DenialReason;
import com.commercialbanking.audit.api.DenialAuditPort;

import com.commercialbanking.bank.application.BankActor;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.stereotype.Component;

import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Instant;
import java.util.UUID;

/**
 * Coordinates independent source account denial auditing.
 *
 * Captures trusted actor information during authorization
 * and persists denial evidence after the rejected business
 * transaction completes.
 *
 * Related requirements:
 * FR-036, FR-038, BR-038 and NFR-009.
 */
@Component
public class BankAccountDenialAudit {

    private static final Logger log =
            LoggerFactory.getLogger(
                    BankAccountDenialAudit.class
            );

    private final DenialAuditPort denialAuditPort;

    public BankAccountDenialAudit(
            DenialAuditPort denialAuditPort
    ) {

        this.denialAuditPort = denialAuditPort;
    }

    /**
     * Records a denial for an already resolved Bank Actor.
     *
     * Bank and administrator identifiers originate from
     * trusted server-side identity resolution.
     *
     * Never derive audit scope from the requested account.
     */
    public void recordScopedDenial(

            BankActor actor,

            UUID correlationId,

            DenialReason reason

    ) {

        BankAccountDeniedAudit event =
                new BankAccountDeniedAudit(

                        actor.bankId(),

                        actor.adminId(),

                        correlationId,

                        Instant.now(),

                        reason
                );

        /*
         * If a business transaction is active, defer audit
         * persistence until transaction completion.
         *
         * Capture the immutable event now so that identity
         * does not need to be resolved again after rollback.
         */
        if (TransactionSynchronizationManager
                .isActualTransactionActive()) {

            if (!TransactionSynchronizationManager
                    .isSynchronizationActive()) {

                // Never attempt an unsafe fallback inside
                // an active transaction without synchronization.
                log.error(
                        "Denial audit synchronization unavailable; "
                                + "correlationId={}",
                        correlationId
                );

                return;
            }

            TransactionSynchronizationManager
                    .registerSynchronization(

                            new TransactionSynchronization() {

                                @Override
                                public void afterCompletion(
                                        int status
                                ) {

                                    /*
                                     * The original transaction
                                     * has completed.
                                     *
                                     * The separate denial recorder
                                     * starts a new transaction.
                                     */
                                    persistSafely(event);
                                }
                            }
                    );

            return;
        }

        // If no business transaction exists, persist
        // independently without scheduling a callback.
        persistSafely(event);
    }

    /**
     * Records a sanitized security event when trusted
     * Bank Admin scope cannot be established.
     *
     * The audit_log table requires a valid bank_id.
     * Never fabricate a bank identity to satisfy it.
     */
    public void recordUnscopedDenial(
            UUID correlationId
    ) {

        log.warn(

                "Bank account maintenance denied; "
                        + "verified bank scope unavailable; "
                        + "correlationId={}",

                correlationId
        );
    }

    /**
     * Attempts independent denial persistence.
     *
     * Audit-store failure must not turn an unauthorized
     * operation into an authorized operation or expose
     * database details to the caller.
     */
    private void persistSafely(
            BankAccountDeniedAudit event
    ) {

        try {

            denialAuditPort.appendDenial(event);

        } catch (RuntimeException exception) {

            /*
             * Preserve the original access denial.
             *
             * Emit a sanitized operational error so that
             * audit persistence failure can be monitored.
             *
             * Do not log raw exception messages, SQL,
             * credentials or target account identifiers.
             */
            log.error(

                    "Independent bank account denial audit failed; "
                            + "correlationId={}",

                    event.correlationId()
            );
        }
    }
}