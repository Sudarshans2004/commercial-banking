package com.commercialbanking.account.application;

import com.commercialbanking.audit.api.CompanyAccountLinkDeniedAudit;
import com.commercialbanking.audit.api.CompanyAccountLinkDeniedAudit.Operation;
import com.commercialbanking.audit.api.CompanyAccountLinkDeniedAudit.DenialReason;
import com.commercialbanking.audit.application.CompanyAccountLinkDenialAuditWriter;

import com.commercialbanking.bank.application.BankActor;
import com.commercialbanking.bank.application.UnauthorizedBankAdminException;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import org.mockito.ArgumentCaptor;

import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CompanyAccountLinkDenialAuditTest {

    private final CompanyAccountLinkDenialAuditWriter writer =
            mock(CompanyAccountLinkDenialAuditWriter.class);

    private final CompanyAccountLinkDenialAudit coordinator =
            new CompanyAccountLinkDenialAudit(writer);

    private final BankActor actor =
            new BankActor(UUID.randomUUID(), UUID.randomUUID());

    private final UUID correlationId = UUID.randomUUID();

    @AfterEach
    void cleanUp() {

        if (TransactionSynchronizationManager
                .isSynchronizationActive()) {

            TransactionSynchronizationManager
                    .clearSynchronization();
        }
    }

    @Test
    void shouldWriteDenialOnlyAfterRollback() {

        TransactionSynchronizationManager.initSynchronization();

        coordinator.record(
                actor,
                correlationId,
                Operation.END,
                new CompanyAccountLinkNotFoundException()
        );

        // Audit must not execute while the business transaction
        // is still awaiting completion.
        verifyNoInteractions(writer);

        var callbacks = TransactionSynchronizationManager
                .getSynchronizations();

        assertEquals(1, callbacks.size());

        callbacks.getFirst().afterCompletion(
                TransactionSynchronization.STATUS_ROLLED_BACK
        );

        var captor = ArgumentCaptor.forClass(
                CompanyAccountLinkDeniedAudit.class
        );

        verify(writer).appendDenied(captor.capture());

        var event = captor.getValue();

        assertEquals(actor.bankId(), event.bankId());
        assertEquals(actor.actorRef(), event.actorRef());
        assertEquals(correlationId, event.correlationId());
        assertEquals(Operation.END, event.operation());

        assertEquals(
                DenialReason.RESOURCE_NOT_FOUND,
                event.reason()
        );
    }

    @Test
    void shouldNotWriteDenialAfterCommit() {

        TransactionSynchronizationManager.initSynchronization();

        coordinator.record(
                actor,
                correlationId,
                Operation.CREATE,
                new CompanyAccountLinkNotFoundException()
        );

        TransactionSynchronizationManager
                .getSynchronizations()
                .getFirst()
                .afterCompletion(
                        TransactionSynchronization.STATUS_COMMITTED
                );

        verifyNoInteractions(writer);
    }

    @Test
    void shouldClassifyUnauthorizedActor() {

        coordinator.record(
                actor,
                correlationId,
                Operation.CREATE,
                new UnauthorizedBankAdminException(
                        "Current authority required"
                )
        );

        verify(writer).appendDenied(argThat(event ->
                event.reason() == DenialReason.ACTION_FORBIDDEN
                && event.operation() == Operation.CREATE
        ));
    }

    @Test
    void shouldNotInventUntrustedBankScope() {

        coordinator.record(
                null,
                correlationId,
                Operation.CREATE,
                new UnauthorizedBankAdminException(
                        "No trusted authority"
                )
        );

        verifyNoInteractions(writer);
    }

    @Test
    void shouldIgnoreUnclassifiedFailures() {

        coordinator.record(
                actor,
                correlationId,
                Operation.END,
                new IllegalStateException("Unexpected failure")
        );

        verifyNoInteractions(writer);
    }

    @Test
    void shouldNotReplaceOriginalDenialWithAuditFailure() {

        doThrow(new IllegalStateException("Audit unavailable"))
                .when(writer)
                .appendDenied(any());

        assertDoesNotThrow(() -> coordinator.record(
                actor,
                correlationId,
                Operation.END,
                new CompanyAccountLinkNotFoundException()
        ));

        verify(writer).appendDenied(any());
    }
}