package com.commercialbanking.user.application;

import com.commercialbanking.user.application.port.InvitationDelivery;
import com.commercialbanking.user.domain.InvitationDeliveryOutcome;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class InvitationDispatcherTest {

    private static final Instant NOW =
            Instant.parse("2026-12-09T10:00:00Z");

    private static final Instant EXPIRES_AT =
            NOW.plus(Duration.ofHours(24));

    private static final String EMAIL =
            "member@example.test";

    // Synthetic credential used only for automated testing.
    private static final String TOKEN =
            "A".repeat(43);

    private final UUID bankId = UUID.randomUUID();

    private final UUID companyId = UUID.randomUUID();

    private final UUID memberId = UUID.randomUUID();

    private final UUID invitationId = UUID.randomUUID();

    @Mock
    private InvitationDeliveryTransactions transactions;

    @Mock
    private ObjectProvider<InvitationDelivery> providers;

    @Mock
    private ObjectProvider<Clock> clocks;

    @Mock
    private InvitationDelivery provider;

    private InvitationDispatcher dispatcher;

    @BeforeEach
    void setUp() {

        when(clocks.getIfAvailable(any()))
                .thenReturn(
                        Clock.fixed(NOW, ZoneOffset.UTC)
                );

        dispatcher = new InvitationDispatcher(
                transactions,
                providers,
                clocks
        );
    }

    @Test
    void availableReturnsFalseWithoutProvider() {

        when(providers.getIfUnique())
                .thenReturn(null);

        assertFalse(dispatcher.available());

        verifyNoInteractions(
                transactions,
                provider
        );
    }

    @Test
    void availableReturnsTrueWithConfiguredProvider() {

        when(providers.getIfUnique())
                .thenReturn(provider);

        assertTrue(dispatcher.available());

        // Availability checking must not perform
        // a database operation or provider network call.
        verifyNoInteractions(
                transactions,
                provider
        );
    }

    @Test
    void missingProviderDoesNotAttemptDelivery() {

        when(providers.getIfUnique())
                .thenReturn(null);

        dispatch();

        verifyNoInteractions(
                transactions,
                provider
        );
    }

    @Test
    void failedEligibilityPreventsProviderInvocation() {

        when(providers.getIfUnique())
                .thenReturn(provider);

        when(transactions.prepare(
                bankId,
                companyId,
                memberId,
                invitationId,
                EMAIL,
                EXPIRES_AT
        )).thenReturn(false);

        dispatch();

        verifyNoInteractions(provider);

        verify(transactions, never()).recordOutcome(
                any(),
                any(),
                any(),
                any()
        );
    }

    @Test
    void acceptedDeliveryRecordsConfirmedOutcome() {

        stubEligibleDelivery();

        when(provider.deliver(
                companyId,
                memberId,
                invitationId,
                EMAIL,
                TOKEN,
                EXPIRES_AT
        )).thenReturn(
                InvitationDeliveryOutcome.ACCEPTED
        );

        dispatch();

        // Eligibility validation must finish before
        // invoking the external provider.
        InOrder order = inOrder(
                transactions,
                provider
        );

        order.verify(transactions).prepare(
                bankId,
                companyId,
                memberId,
                invitationId,
                EMAIL,
                EXPIRES_AT
        );

        order.verify(provider).deliver(
                companyId,
                memberId,
                invitationId,
                EMAIL,
                TOKEN,
                EXPIRES_AT
        );

        order.verify(transactions).recordOutcome(
                companyId,
                memberId,
                invitationId,
                InvitationDeliveryOutcome.ACCEPTED
        );

        order.verifyNoMoreInteractions();
    }

    @Test
    void rejectedDeliveryRecordsConfirmedRejection() {

        stubEligibleDelivery();

        when(provider.deliver(
                companyId,
                memberId,
                invitationId,
                EMAIL,
                TOKEN,
                EXPIRES_AT
        )).thenReturn(
                InvitationDeliveryOutcome.REJECTED
        );

        dispatch();

        verify(transactions).recordOutcome(
                companyId,
                memberId,
                invitationId,
                InvitationDeliveryOutcome.REJECTED
        );
    }

    @Test
    void unknownDeliveryDoesNotRecordFailure() {

        stubEligibleDelivery();

        when(provider.deliver(
                companyId,
                memberId,
                invitationId,
                EMAIL,
                TOKEN,
                EXPIRES_AT
        )).thenReturn(
                InvitationDeliveryOutcome.UNKNOWN
        );

        dispatch();

        // An uncertain result must preserve PENDING.
        verify(transactions, never()).recordOutcome(
                any(),
                any(),
                any(),
                any()
        );
    }

    @Test
    void providerExceptionDoesNotTriggerAutomaticRetry() {

        stubEligibleDelivery();

        when(provider.deliver(
                companyId,
                memberId,
                invitationId,
                EMAIL,
                TOKEN,
                EXPIRES_AT
        )).thenThrow(
                new IllegalStateException(
                        "Simulated provider timeout"
                )
        );

        assertDoesNotThrow(this::dispatch);

        // A timeout must not cause a second submission.
        verify(provider, times(1)).deliver(
                companyId,
                memberId,
                invitationId,
                EMAIL,
                TOKEN,
                EXPIRES_AT
        );

        verify(transactions, never()).recordOutcome(
                any(),
                any(),
                any(),
                any()
        );
    }

    @Test
    void nullProviderOutcomeRemainsUnconfirmed() {

        stubEligibleDelivery();

        when(provider.deliver(
                companyId,
                memberId,
                invitationId,
                EMAIL,
                TOKEN,
                EXPIRES_AT
        )).thenReturn(null);

        dispatch();

        verify(transactions, never()).recordOutcome(
                any(),
                any(),
                any(),
                any()
        );
    }

    @Test
    void outcomePersistenceFailureDoesNotResendInvitation() {

        stubEligibleDelivery();

        when(provider.deliver(
                companyId,
                memberId,
                invitationId,
                EMAIL,
                TOKEN,
                EXPIRES_AT
        )).thenReturn(
                InvitationDeliveryOutcome.ACCEPTED
        );

        doThrow(
                new IllegalStateException(
                        "Simulated database failure"
                )
        ).when(transactions).recordOutcome(
                companyId,
                memberId,
                invitationId,
                InvitationDeliveryOutcome.ACCEPTED
        );

        // The original issuance has already committed.
        // The afterCommit handler will report reconciliation.
        assertThrows(
                IllegalStateException.class,
                this::dispatch
        );

        verify(provider, times(1)).deliver(
                companyId,
                memberId,
                invitationId,
                EMAIL,
                TOKEN,
                EXPIRES_AT
        );
    }

    @Test
    void expirationAfterEligibilityPreventsDelivery() {

        when(providers.getIfUnique())
                .thenReturn(provider);

        when(transactions.prepare(
                bankId,
                companyId,
                memberId,
                invitationId,
                EMAIL,
                NOW
        )).thenReturn(true);

        // Simulate the invitation reaching its exact
        // expiration boundary before provider invocation.
        dispatcher.dispatch(
                bankId,
                companyId,
                memberId,
                invitationId,
                EMAIL,
                TOKEN,
                NOW
        );

        verifyNoInteractions(provider);
    }

    @Test
    void activeTransactionPreventsUnsafeNetworkDelivery() {

        // Direct invocation bypasses the Spring proxy.
        // The defensive guard must still prevent delivery.
        TransactionSynchronizationManager
                .setActualTransactionActive(true);

        try {

            assertThrows(
                    IllegalStateException.class,
                    this::dispatch
            );

            verifyNoInteractions(
                    providers,
                    transactions,
                    provider
            );

        } finally {

            // Never leak transaction state into other
            // tests in the shared UIT suite.
            TransactionSynchronizationManager
                    .setActualTransactionActive(false);
        }
    }

    // ---------- Shared test helpers ----------

    private void dispatch() {

        dispatcher.dispatch(
                bankId,
                companyId,
                memberId,
                invitationId,
                EMAIL,
                TOKEN,
                EXPIRES_AT
        );
    }

    private void stubEligibleDelivery() {

        when(providers.getIfUnique())
                .thenReturn(provider);

        when(transactions.prepare(
                bankId,
                companyId,
                memberId,
                invitationId,
                EMAIL,
                EXPIRES_AT
        )).thenReturn(true);
    }
}