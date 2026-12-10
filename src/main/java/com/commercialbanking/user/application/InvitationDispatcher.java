package com.commercialbanking.user.application;

import com.commercialbanking.user.application.port.InvitationDelivery;
import com.commercialbanking.user.application.port.InvitationDispatch;
import com.commercialbanking.user.domain.InvitationDeliveryOutcome;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Clock;
import java.time.Instant;
import java.util.UUID;

/**
 * Coordinates the initial delivery attempt for a
 * successfully committed company member invitation.
 *
 * External delivery is deliberately separated from
 * database transaction boundaries.
 *
 * This dispatcher must not be used as an automatic
 * retry mechanism for existing PENDING invitations.
 */
@Service
public class InvitationDispatcher
        implements InvitationDispatch {

    private static final Logger log =
            LoggerFactory.getLogger(
                    InvitationDispatcher.class
            );

    private final InvitationDeliveryTransactions transactions;

    private final ObjectProvider<InvitationDelivery> providers;

    private final Clock clock;

    public InvitationDispatcher(
            InvitationDeliveryTransactions transactions,
            ObjectProvider<InvitationDelivery> providers,
            ObjectProvider<Clock> clocks) {

        this.transactions = transactions;
        this.providers = providers;

        this.clock = clocks.getIfAvailable(
                Clock::systemUTC
        );
    }

    /**
     * Checks whether a delivery adapter is configured.
     *
     * This is a local Spring bean lookup.
     * No external provider health check is performed.
     */
    @Override
    public boolean available() {

        return providers.getIfUnique() != null;
    }

    /**
     * Performs the initial post-commit delivery attempt.
     *
     * NOT_SUPPORTED suspends any surrounding transaction
     * context before external delivery is performed.
     *
     * This is especially important because Spring's
     * afterCommit callback may still have transactional
     * resources associated with the current thread.
     */
    @Override
    @Transactional(
            propagation = Propagation.NOT_SUPPORTED
    )
    public void dispatch(
            UUID bankId,
            UUID companyId,
            UUID memberId,
            UUID invitationId,
            String storedEmail,
            String rawToken,
            Instant expiresAt) {

        // STEP 1:
        // Defensive check against accidental invocation
        // inside an active database transaction.
        requireNonTransactionalExecution();

        // STEP 2:
        // Resolve the configured provider.
        InvitationDelivery provider =
                providers.getIfUnique();

        if (provider == null) {

            // Issuance may already have committed.
            // Preserve PENDING instead of inventing a
            // confirmed provider failure.
            log.warn(
                    "Invitation delivery provider unavailable "
                            + "for issue {}",
                    invitationId
            );

            return;
        }

        // STEP 3:
        // Perform eligibility validation inside a separate,
        // short-lived database transaction.
        boolean eligible = transactions.prepare(
                bankId,
                companyId,
                memberId,
                invitationId,
                storedEmail,
                expiresAt
        );

        if (!eligible) {

            // No provider call is permitted.
            //
            // Preserve the persisted state because this
            // callback cannot establish whether another
            // previous delivery attempt occurred.
            log.debug(
                    "Invitation delivery eligibility rejected "
                            + "for issue {}",
                    invitationId
            );

            return;
        }

        // STEP 4:
        // Recheck expiration immediately before making
        // the external provider request.
        if (!clock.instant().isBefore(expiresAt)) {

            return;
        }

        // The eligibility transaction must have completed
        // before external network communication begins.
        requireNonTransactionalExecution();

        // STEP 5:
        // Perform the provider call without holding
        // PostgreSQL authorization or invitation locks.
        InvitationDeliveryOutcome outcome;

        try {

            outcome = provider.deliver(
                    companyId,
                    memberId,
                    invitationId,
                    storedEmail,
                    rawToken,
                    expiresAt
            );

        } catch (RuntimeException exception) {

            // A provider exception does not prove rejection.
            //
            // The provider may have accepted the invitation
            // before the connection failed.
            //
            // Never log the exception payload because it
            // could contain credentials or recipient data.
            log.warn(
                    "Invitation delivery outcome is uncertain "
                            + "for issue {}",
                    invitationId
            );

            return;
        }

        // STEP 6:
        // A null provider response violates the adapter
        // contract and must be treated as uncertain.
        if (outcome == null
                || outcome == InvitationDeliveryOutcome.UNKNOWN) {

            log.warn(
                    "Invitation delivery requires reconciliation "
                            + "for issue {}",
                    invitationId
            );

            return;
        }

        // STEP 7:
        // Record the confirmed outcome inside a new
        // database transaction.
        //
        // Any persistence failure propagates to the
        // existing afterCommit failure handler.
        //
        // Do not repeat the provider call if recording
        // the outcome fails.
        transactions.recordOutcome(
                companyId,
                memberId,
                invitationId,
                outcome
        );
    }

    /**
     * Prevent accidental network delivery while a
     * database transaction is active.
     */
    private static void requireNonTransactionalExecution() {

        if (TransactionSynchronizationManager
                .isActualTransactionActive()) {

            throw new IllegalStateException(
                    "Invitation delivery cannot execute "
                            + "inside an active transaction"
            );
        }
    }
}