package com.commercialbanking.user.application;

import com.commercialbanking.user.domain.InvitationDeliveryOutcome;
import com.commercialbanking.user.domain.InvitationDeliveryState;
import com.commercialbanking.user.domain.InvitationStatus;
import com.commercialbanking.user.persistence.Invitation;
import com.commercialbanking.user.persistence.InvitationRepository;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import org.springframework.beans.factory.ObjectProvider;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class InvitationDeliveryTransactionsTest {

    private static final Instant NOW =
            Instant.parse("2026-12-09T10:00:00Z");

    private static final Instant EXPIRES_AT =
            NOW.plus(Duration.ofHours(24));

    private static final String EMAIL =
            "member@example.test";

    private final UUID bankId = UUID.randomUUID();

    private final UUID companyId = UUID.randomUUID();

    private final UUID memberId = UUID.randomUUID();

    private final UUID invitationId = UUID.randomUUID();

    @Mock
    private InvitationRepository invitations;

    @Mock
    private ObjectProvider<Clock> clocks;

    @Mock
    private Invitation invitation;

    private InvitationDeliveryTransactions transactions;

    @BeforeEach
    void setUp() {

        when(clocks.getIfAvailable(any()))
                .thenReturn(
                        Clock.fixed(NOW, ZoneOffset.UTC)
                );

        transactions = new InvitationDeliveryTransactions(
                invitations,
                clocks
        );
    }

    @Test
    void inactiveCompanyPreventsDelivery() {

        when(invitations.active(bankId, companyId))
                .thenReturn(false);

        assertFalse(prepare());

        verify(invitations).active(
                bankId,
                companyId
        );

        // Do not access the member or invitation
        // when company authorization is unavailable.
        verifyNoMoreInteractions(invitations);
    }

    @Test
    void missingMemberPreventsDelivery() {

        when(invitations.active(bankId, companyId))
                .thenReturn(true);

        when(invitations.lock(companyId, memberId))
                .thenReturn(Optional.empty());

        assertFalse(prepare());

        verify(invitations, never()).current(
                any(),
                any()
        );
    }

    @Test
    void ineligibleMemberPreventsDelivery() {

        when(invitations.active(bankId, companyId))
                .thenReturn(true);

        when(invitations.lock(companyId, memberId))
                .thenReturn(
                        Optional.of(
                                new InvitationRepository.Target(
                                        EMAIL,
                                        1L,
                                        false
                                )
                        )
                );

        assertFalse(prepare());

        verify(invitations, never()).current(
                any(),
                any()
        );
    }

    @Test
    void changedRecipientEmailPreventsDelivery() {

        when(invitations.active(bankId, companyId))
                .thenReturn(true);

        when(invitations.lock(companyId, memberId))
                .thenReturn(
                        Optional.of(
                                new InvitationRepository.Target(
                                        "changed@example.test",
                                        2L,
                                        true
                                )
                        )
                );

        assertFalse(prepare());

        // Never deliver an original credential to a
        // destination that has changed after issuance.
        verify(invitations, never()).current(
                any(),
                any()
        );
    }

    @Test
    void replacedInvitationCannotBeDelivered() {

        stubEligibleMember();

        when(invitations.current(companyId, memberId))
                .thenReturn(UUID.randomUUID());

        assertFalse(prepare());

        verify(invitations, never()).get(
                any(),
                any(),
                any()
        );
    }

    @Test
    void eligibleInvitationPreservesDatabaseLockOrder() {

        stubCurrentInvitation();

        stubMetadata(
                InvitationStatus.ISSUED,
                InvitationDeliveryState.PENDING,
                EXPIRES_AT
        );

        when(invitation.deliverable(NOW))
                .thenReturn(true);

        assertTrue(prepare());

        // Preserve the company -> member -> invitation
        // locking protocol established in previous tasks.
        InOrder order = inOrder(invitations);

        order.verify(invitations).active(
                bankId,
                companyId
        );

        order.verify(invitations).lock(
                companyId,
                memberId
        );

        order.verify(invitations).current(
                companyId,
                memberId
        );

        order.verify(invitations).get(
                companyId,
                memberId,
                invitationId
        );
    }

    @Test
    void changedExpirationPreventsDelivery() {

        stubCurrentInvitation();

        stubMetadata(
                InvitationStatus.ISSUED,
                InvitationDeliveryState.PENDING,
                EXPIRES_AT.plusSeconds(60)
        );

        assertFalse(prepare());

        verify(invitation, never()).deliverable(any());
    }

    @Test
    void invalidOrExpiredInvitationPreventsDelivery() {

        stubCurrentInvitation();

        stubMetadata(
                InvitationStatus.ISSUED,
                InvitationDeliveryState.PENDING,
                EXPIRES_AT
        );

        when(invitation.deliverable(NOW))
                .thenReturn(false);

        assertFalse(prepare());
    }

    @Test
    void confirmedAcceptanceUpdatesPendingInvitation() {

        when(invitations.get(
                companyId,
                memberId,
                invitationId
        )).thenReturn(invitation);

        stubMetadata(
                InvitationStatus.ISSUED,
                InvitationDeliveryState.PENDING,
                EXPIRES_AT
        );

        transactions.recordOutcome(
                companyId,
                memberId,
                invitationId,
                InvitationDeliveryOutcome.ACCEPTED
        );

        verify(invitation).recordDeliveryOutcome(
                InvitationDeliveryOutcome.ACCEPTED
        );
    }

    @Test
    void revokedInvitationCanRecordConfirmedDelivery() {

        when(invitations.get(
                companyId,
                memberId,
                invitationId
        )).thenReturn(invitation);

        stubMetadata(
                InvitationStatus.REVOKED,
                InvitationDeliveryState.PENDING,
                EXPIRES_AT
        );

        // The provider accepted the original issue
        // before or during intentional replacement.
        transactions.recordOutcome(
                companyId,
                memberId,
                invitationId,
                InvitationDeliveryOutcome.ACCEPTED
        );

        verify(invitation).recordDeliveryOutcome(
                InvitationDeliveryOutcome.ACCEPTED
        );

        // Only the specific historical issue is accessed.
        verify(invitations).get(
                companyId,
                memberId,
                invitationId
        );

        verifyNoMoreInteractions(invitations);
    }

    @Test
    void unknownOutcomeDoesNotAccessDatabase() {

        transactions.recordOutcome(
                companyId,
                memberId,
                invitationId,
                InvitationDeliveryOutcome.UNKNOWN
        );

        verifyNoInteractions(
                invitations,
                invitation
        );
    }

    @Test
    void repeatedConfirmedOutcomeDoesNotModifyInvitation() {

        when(invitations.get(
                companyId,
                memberId,
                invitationId
        )).thenReturn(invitation);

        stubMetadata(
                InvitationStatus.ISSUED,
                InvitationDeliveryState.SENT,
                EXPIRES_AT
        );

        transactions.recordOutcome(
                companyId,
                memberId,
                invitationId,
                InvitationDeliveryOutcome.ACCEPTED
        );

        // Avoid unnecessary persistence and version increments.
        verify(invitation, never())
                .recordDeliveryOutcome(any());
    }

    @Test
    void conflictingConfirmedOutcomeIsRejected() {

        when(invitations.get(
                companyId,
                memberId,
                invitationId
        )).thenReturn(invitation);

        stubMetadata(
                InvitationStatus.ISSUED,
                InvitationDeliveryState.SENT,
                EXPIRES_AT
        );

        assertThrows(
                IllegalStateException.class,

                () -> transactions.recordOutcome(
                        companyId,
                        memberId,
                        invitationId,
                        InvitationDeliveryOutcome.REJECTED
                )
        );

        verify(invitation, never())
                .recordDeliveryOutcome(any());
    }

    // ---------- Shared test helpers ----------

    private boolean prepare() {

        return transactions.prepare(
                bankId,
                companyId,
                memberId,
                invitationId,
                EMAIL,
                EXPIRES_AT
        );
    }

    private void stubEligibleMember() {

        when(invitations.active(bankId, companyId))
                .thenReturn(true);

        when(invitations.lock(companyId, memberId))
                .thenReturn(
                        Optional.of(
                                new InvitationRepository.Target(
                                        EMAIL,
                                        1L,
                                        true
                                )
                        )
                );
    }

    private void stubCurrentInvitation() {

        stubEligibleMember();

        when(invitations.current(companyId, memberId))
                .thenReturn(invitationId);

        when(invitations.get(
                companyId,
                memberId,
                invitationId
        )).thenReturn(invitation);
    }

    private void stubMetadata(
            InvitationStatus status,
            InvitationDeliveryState deliveryState,
            Instant expiresAt) {

        when(invitation.metadata())
                .thenReturn(
                        new Invitation.Metadata(
                                invitationId,
                                status,
                                deliveryState,
                                expiresAt
                        )
                );
    }
}