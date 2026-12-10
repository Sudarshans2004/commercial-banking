package com.commercialbanking.user.persistence;

import com.commercialbanking.user.domain.InvitationDeliveryState;
import com.commercialbanking.user.domain.InvitationStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import com.commercialbanking.user.domain.InvitationDeliveryOutcome;

import static org.junit.jupiter.api.Assertions.*;

class InvitationEntityTest {

    private static final Instant CREATED_AT =
            Instant.parse("2026-12-09T10:00:00Z");

    private static final Instant EXPIRES_AT =
            CREATED_AT.plus(Duration.ofHours(24));

    private UUID invitationId;

    private Invitation invitation;

    @BeforeEach
    void setUp() {

        invitationId = UUID.randomUUID();

        invitation = new Invitation();

        // Simulate an invitation loaded by JPA from PostgreSQL.
        ReflectionTestUtils.setField(
                invitation, "id", invitationId
        );

        ReflectionTestUtils.setField(
                invitation, "createdAt", CREATED_AT
        );

        ReflectionTestUtils.setField(
                invitation, "expiresAt", EXPIRES_AT
        );

        ReflectionTestUtils.setField(
                invitation, "status", InvitationStatus.ISSUED
        );

        ReflectionTestUtils.setField(
                invitation,
                "deliveryState",
                InvitationDeliveryState.PENDING
        );
    }

    @Test
    void invitationIsInvalidBeforeCreation() {

        // Future-dated invitations must not be accepted.
        assertFalse(
                invitation.isValidAt(CREATED_AT.minusSeconds(1))
        );
    }

    @Test
    void invitationIsValidAtCreationTime() {

        assertTrue(invitation.isValidAt(CREATED_AT));
    }

    @Test
    void invitationIsValidImmediatelyBeforeExpiration() {

        assertTrue(
                invitation.isValidAt(EXPIRES_AT.minusNanos(1))
        );
    }

    @Test
    void invitationIsInvalidAtExactExpirationTime() {

        // At the exact 24-hour boundary, validity ends.
        assertFalse(invitation.isValidAt(EXPIRES_AT));
    }

    @Test
    void invitationIsInvalidAfterExpiration() {

        assertFalse(
                invitation.isValidAt(EXPIRES_AT.plusSeconds(1))
        );
    }

    @Test
    void revokedInvitationIsNeverValid() {

        ReflectionTestUtils.setField(
                invitation,
                "status",
                InvitationStatus.REVOKED
        );

        assertFalse(invitation.isValidAt(CREATED_AT));
        assertFalse(invitation.deliverable(CREATED_AT));
    }

    @Test
    void consumedInvitationCannotBeReused() {

        ReflectionTestUtils.setField(
                invitation,
                "status",
                InvitationStatus.CONSUMED
        );

        assertFalse(invitation.isValidAt(CREATED_AT));
        assertFalse(invitation.deliverable(CREATED_AT));
    }

    @Test
    void validPendingInvitationIsDeliverable() {

        assertTrue(invitation.deliverable(CREATED_AT));
    }

    @Test
    void expiredInvitationCannotBeDelivered() {

        assertFalse(invitation.deliverable(EXPIRES_AT));
    }

    @Test
    void successfulDeliveryChangesStateToSent() {

        invitation.finish(true);

        assertEquals(
                InvitationDeliveryState.SENT,
                invitation.metadata().deliveryState()
        );

        assertFalse(invitation.deliverable(CREATED_AT));
    }

    @Test
    void unsuccessfulDeliveryChangesStateToFailed() {

        invitation.finish(false);

        assertEquals(
                InvitationDeliveryState.FAILED,
                invitation.metadata().deliveryState()
        );

        assertFalse(invitation.deliverable(CREATED_AT));
    }

    @Test
    void recordedDeliveryOutcomeCannotBeOverwritten() {

        invitation.finish(true);

        // A completed delivery outcome must not be
        // accidentally overwritten by another attempt.
        assertThrows(
                IllegalStateException.class,
                () -> invitation.finish(false)
        );

        assertEquals(
                InvitationDeliveryState.SENT,
                invitation.metadata().deliveryState()
        );
    }

    @Test
    void deliveryDoesNotModifyInvitationStatusOrExpiration() {

        invitation.finish(true);

        assertEquals(
                InvitationStatus.ISSUED,
                invitation.metadata().status()
        );

        assertEquals(
                EXPIRES_AT,
                invitation.metadata().expiresAt()
        );
    }

    @Test
    void metadataContainsExpectedInvitationDetails() {

        Invitation.Metadata metadata = invitation.metadata();

        assertEquals(invitationId, metadata.id());

        assertEquals(
                InvitationStatus.ISSUED,
                metadata.status()
        );

        assertEquals(
                InvitationDeliveryState.PENDING,
                metadata.deliveryState()
        );

        assertEquals(EXPIRES_AT, metadata.expiresAt());
    }

    @Test
    void nullCurrentTimeIsRejected() {

        assertThrows(
                NullPointerException.class,
                () -> invitation.isValidAt(null)
        );
    }
    @Test
    void acceptedOutcomeChangesDeliveryStateToSent() {

        invitation.recordDeliveryOutcome(
                InvitationDeliveryOutcome.ACCEPTED
        );

        assertEquals(
                InvitationDeliveryState.SENT,
                invitation.metadata().deliveryState()
        );
    }

    @Test
    void rejectedOutcomeChangesDeliveryStateToFailed() {

        invitation.recordDeliveryOutcome(
                InvitationDeliveryOutcome.REJECTED
        );

        assertEquals(
                InvitationDeliveryState.FAILED,
                invitation.metadata().deliveryState()
        );
    }

    @Test
    void unknownOutcomePreservesPendingDeliveryState() {

        // A provider timeout does not necessarily mean
        // that the invitation was rejected.
        invitation.recordDeliveryOutcome(
                InvitationDeliveryOutcome.UNKNOWN
        );

        assertEquals(
                InvitationDeliveryState.PENDING,
                invitation.metadata().deliveryState()
        );
    }

    @Test
    void unknownOutcomeDoesNotModifyInvitationValidity() {

        invitation.recordDeliveryOutcome(
                InvitationDeliveryOutcome.UNKNOWN
        );

        assertEquals(
                InvitationStatus.ISSUED,
                invitation.metadata().status()
        );

        assertEquals(
                EXPIRES_AT,
                invitation.metadata().expiresAt()
        );

        assertTrue(
                invitation.isValidAt(CREATED_AT)
        );
    }

    @Test
    void unknownOutcomeCannotOverwriteConfirmedDelivery() {

        invitation.recordDeliveryOutcome(
                InvitationDeliveryOutcome.ACCEPTED
        );

        assertThrows(
                IllegalStateException.class,

                () -> invitation.recordDeliveryOutcome(
                        InvitationDeliveryOutcome.UNKNOWN
                )
        );

        assertEquals(
                InvitationDeliveryState.SENT,
                invitation.metadata().deliveryState()
        );
    }

    @Test
    void nullDeliveryOutcomeIsRejected() {

        assertThrows(
                NullPointerException.class,
                () -> invitation.recordDeliveryOutcome(null)
        );

        // Invalid input must not change persisted delivery state.
        assertEquals(
                InvitationDeliveryState.PENDING,
                invitation.metadata().deliveryState()
        );
    }
}