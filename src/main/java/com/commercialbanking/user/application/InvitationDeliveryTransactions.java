package com.commercialbanking.user.application;

import com.commercialbanking.user.domain.InvitationDeliveryOutcome;
import com.commercialbanking.user.domain.InvitationDeliveryState;
import com.commercialbanking.user.persistence.Invitation;
import com.commercialbanking.user.persistence.InvitationRepository;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Manages short database transactions required for
 * post-commit invitation delivery.
 *
 * This class must not perform external network operations.
 *
 * Keeping these operations in a separate Spring bean
 * ensures that transactional proxy interception works.
 */
@Service
public class InvitationDeliveryTransactions {

    private final InvitationRepository invitations;

    private final Clock clock;

    public InvitationDeliveryTransactions(
            InvitationRepository invitations,
            ObjectProvider<Clock> clocks) {

        this.invitations = invitations;

        this.clock = clocks.getIfAvailable(
                Clock::systemUTC
        );
    }

    /**
     * Revalidates a committed invitation before its initial
     * delivery attempt.
     *
     * The method runs in a separate transaction because
     * the original issuance transaction has already committed.
     *
     * All locks acquired here must be released before
     * contacting the external delivery provider.
     */
    @Transactional(
            propagation = Propagation.REQUIRES_NEW,
            isolation = Isolation.READ_COMMITTED
    )
    public boolean prepare(
            UUID bankId,
            UUID companyId,
            UUID memberId,
            UUID invitationId,
            String expectedEmail,
            Instant expectedExpiresAt) {

        // STEP 1:
        // Revalidate current company ownership and status.
        // Preserve the company-first locking order.
        if (!invitations.active(bankId, companyId)) {

            return false;
        }

        // STEP 2:
        // Lock and revalidate the intended company member.
        var target = invitations.lock(
                companyId,
                memberId
        );

        if (target.isEmpty()) {

            return false;
        }

        var member = target.get();

        // STEP 3:
        // Ensure the member remains eligible and the
        // original destination has not changed.
        if (!member.eligible()
                || expectedEmail == null
                || expectedEmail.isBlank()
                || !Objects.equals(
                expectedEmail,
                member.email()
        )) {

            return false;
        }

        // STEP 4:
        // A replacement may have occurred after the
        // original issuance transaction committed.
        //
        // Never initiate delivery for an invitation that
        // is no longer the currently issued invitation.
        UUID currentInvitationId =
                invitations.current(
                        companyId,
                        memberId
                );

        if (!invitationId.equals(currentInvitationId)) {

            return false;
        }

        // STEP 5:
        // Load the exact tenant-scoped invitation.
        Invitation invitation = invitations.get(
                companyId,
                memberId,
                invitationId
        );

        // STEP 6:
        // Ensure the original expiration was not changed.
        if (!invitation.metadata()
                .expiresAt()
                .equals(expectedExpiresAt)) {

            return false;
        }

        // STEP 7:
        // Check lifecycle status, delivery state and
        // current server-controlled time.
        //
        // PENDING is necessary but not sufficient for
        // safe retry. This method is intended exclusively
        // for the original post-commit handoff.
        return invitation.deliverable(
                clock.instant()
        );
    }

    /**
     * Records a confirmed delivery outcome.
     *
     * This transaction runs only after the external
     * provider call has finished.
     *
     * It updates only the specific invitation that was
     * submitted to the provider.
     */
    @Transactional(
            propagation = Propagation.REQUIRES_NEW,
            isolation = Isolation.READ_COMMITTED
    )
    public void recordOutcome(
            UUID companyId,
            UUID memberId,
            UUID invitationId,
            InvitationDeliveryOutcome outcome) {

        Objects.requireNonNull(
                outcome,
                "Delivery outcome is required"
        );

        // An uncertain outcome must not change PENDING
        // into a confirmed failure.
        if (outcome == InvitationDeliveryOutcome.UNKNOWN) {

            return;
        }

        // The provider outcome belongs to this exact issue,
        // even if the invitation was subsequently revoked.
        //
        // This operation locks only the invitation row.
        // It must not acquire parent locks afterwards.
        Invitation invitation = invitations.get(
                companyId,
                memberId,
                invitationId
        );

        InvitationDeliveryState existingState =
                invitation.metadata().deliveryState();

        InvitationDeliveryState expectedState =
                outcome == InvitationDeliveryOutcome.ACCEPTED
                        ? InvitationDeliveryState.SENT
                        : InvitationDeliveryState.FAILED;

        // Recording the same confirmed outcome again
        // must not cause another version increment.
        if (existingState == expectedState) {

            return;
        }

        // Never silently overwrite conflicting confirmed
        // provider evidence.
        if (existingState != InvitationDeliveryState.PENDING) {

            throw new IllegalStateException(
                    "Conflicting invitation delivery outcome"
            );
        }

        // Hibernate manages persistence and version increments.
        // No manual version update is required.
        invitation.recordDeliveryOutcome(outcome);
    }
}