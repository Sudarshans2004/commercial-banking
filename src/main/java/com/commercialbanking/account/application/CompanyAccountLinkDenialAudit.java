package com.commercialbanking.account.application;

import com.commercialbanking.account.domain.policy.AccountLinkPolicyException;

import com.commercialbanking.audit.api.CompanyAccountLinkDeniedAudit;
import com.commercialbanking.audit.api.CompanyAccountLinkDeniedAudit.Operation;
import com.commercialbanking.audit.api.CompanyAccountLinkDeniedAudit.DenialReason;
import com.commercialbanking.audit.application.CompanyAccountLinkDenialAuditWriter;

import com.commercialbanking.bank.application.BankActor;
import com.commercialbanking.bank.application.CompanyNotFoundException;
import com.commercialbanking.bank.application.UnauthorizedBankAdminException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Instant;
import java.util.UUID;

/**
 * Coordinates sanitized denial auditing for account link commands.
 *
 * FR-036, FR-038 and BR-038.
 */
@Component
public class CompanyAccountLinkDenialAudit {

    private static final Logger log =
            LoggerFactory.getLogger(
                    CompanyAccountLinkDenialAudit.class
            );

    private final CompanyAccountLinkDenialAuditWriter writer;

    public CompanyAccountLinkDenialAudit(
            CompanyAccountLinkDenialAuditWriter writer
    ) {
        this.writer = writer;
    }

    public void record(
            BankActor actor,
            UUID correlationId,
            Operation operation,
            RuntimeException failure
    ) {

        DenialReason reason = classify(failure);

        // Only known authorization and visibility denials
        // are recorded by this coordinator.
        if (reason == null) {
            return;
        }

        /*
         * Without a trusted actor, do not invent tenant scope
         * or persist unverified request identifiers.
         */
        if (actor == null || correlationId == null) {

            log.warn(
                    "Unscoped account link denial: operation={}, "
                    + "reason={}, correlationId={}",
                    operation,
                    reason,
                    correlationId
            );

            return;
        }

        var event = new CompanyAccountLinkDeniedAudit(
                actor.bankId(),
                actor.actorRef(),
                correlationId,
                Instant.now(),
                operation,
                reason
        );

        /*
         * Wait until the rejected business transaction rolls
         * back before opening the independent audit transaction.
         *
         * This avoids retaining competing business row locks
         * while writing denial evidence.
         */
        if (TransactionSynchronizationManager
                .isSynchronizationActive()) {

            TransactionSynchronizationManager
                    .registerSynchronization(
                            new TransactionSynchronization() {

                                @Override
                                public void afterCompletion(int status) {

                                    if (status == STATUS_ROLLED_BACK) {

                                        appendSafely(event);

                                    } else {

                                        log.warn(
                                                "Unexpected denial transaction "
                                                + "completion: correlationId={}",
                                                event.correlationId()
                                        );
                                    }
                                }
                            }
                    );

        } else if (!TransactionSynchronizationManager
                .isActualTransactionActive()) {

            // Safe when invoked outside a business transaction.
            appendSafely(event);

        } else {

            log.error(
                    "Denial audit synchronization unavailable: "
                    + "correlationId={}",
                    correlationId
            );
        }
    }

    /**
     * Use only controlled failure categories.
     * Never persist raw exception messages.
     */
    private DenialReason classify(RuntimeException failure) {

        if (failure instanceof UnauthorizedBankAdminException) {

            return DenialReason.ACTION_FORBIDDEN;
        }

        if (failure instanceof CompanyNotFoundException
            || failure instanceof BankAccountNotFoundException
            || failure instanceof CompanyAccountLinkNotFoundException) {

            return DenialReason.RESOURCE_NOT_FOUND;
        }

        if (failure instanceof AccountLinkPolicyException policy
            && policy.getFailure()
               == AccountLinkPolicyException.Failure.RESOURCE_NOT_FOUND) {

            return DenialReason.RESOURCE_NOT_FOUND;
        }

        return null;
    }

    /**
     * Audit failure must not replace the original denial.
     * Emit sanitized operational evidence if persistence fails.
     */
    private void appendSafely(CompanyAccountLinkDeniedAudit event) {

        try {

            writer.appendDenied(event);

        } catch (RuntimeException exception) {

            log.error(
                    "Account link denial audit persistence failed: "
                    + "operation={}, correlationId={}",
                    event.operation(),
                    event.correlationId()
            );
        }
    }
}