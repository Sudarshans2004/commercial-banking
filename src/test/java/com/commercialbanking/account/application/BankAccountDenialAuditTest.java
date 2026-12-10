package com.commercialbanking.account.application;

import com.commercialbanking.audit.api.BankAccountDeniedAudit;
import com.commercialbanking.audit.api.BankAccountDeniedAudit.DenialReason;
import com.commercialbanking.audit.api.DenialAuditPort;

import com.commercialbanking.bank.application.BankActor;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.mockito.ArgumentCaptor;

import org.springframework.dao.DataAccessResourceFailureException;

import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Verifies independent denial audit coordination.
 *
 * Simulates transaction synchronization to test when
 * denial persistence is invoked.
 *
 * Actual transaction independence is verified separately
 * using PostgreSQL integration tests.
 */
class BankAccountDenialAuditTest {

    private static final UUID BANK_ID =
            UUID.randomUUID();

    private static final UUID ADMIN_ID =
            UUID.randomUUID();

    private static final UUID CORRELATION_ID =
            UUID.randomUUID();

    private static final BankActor ACTOR =
            new BankActor(BANK_ID, ADMIN_ID);

    private DenialAuditPort auditPort;

    private BankAccountDenialAudit denialAudit;

    @BeforeEach
    void setUp() {

        auditPort = mock(DenialAuditPort.class);

        denialAudit =
                new BankAccountDenialAudit(auditPort);
    }

    /**
     * Without an existing business transaction,
     * denial persistence can execute immediately.
     */
    @Test
    void shouldRecordDenialWithoutBusinessTransaction() {

        denialAudit.recordScopedDenial(

                ACTOR,

                CORRELATION_ID,

                DenialReason.RESOURCE_NOT_FOUND
        );

        ArgumentCaptor<BankAccountDeniedAudit> captor =
                ArgumentCaptor.forClass(
                        BankAccountDeniedAudit.class
                );

        verify(auditPort).appendDenial(
                captor.capture()
        );

        BankAccountDeniedAudit event =
                captor.getValue();

        assertEquals(BANK_ID, event.bankId());

        assertEquals(ADMIN_ID, event.adminId());

        assertEquals(
                CORRELATION_ID,
                event.correlationId()
        );

        assertEquals(
                DenialReason.RESOURCE_NOT_FOUND,
                event.reason()
        );

        assertEquals(
                ACTOR.actorRef(),
                event.actorRef()
        );

        assertNotNull(event.eventAt());

        verifyNoMoreInteractions(auditPort);
    }

    /**
     * Denial persistence must not execute while the
     * rejected business transaction is still active.
     */
    @Test
    void shouldDeferDenialUntilTransactionCompletion() {

        TransactionSynchronizationManager
                .setActualTransactionActive(true);

        TransactionSynchronizationManager
                .initSynchronization();

        denialAudit.recordScopedDenial(

                ACTOR,

                CORRELATION_ID,

                DenialReason.ACTION_FORBIDDEN
        );

        // Business transaction has not completed yet.
        verifyNoInteractions(auditPort);

        var synchronizations =
                TransactionSynchronizationManager
                        .getSynchronizations();

        assertEquals(1, synchronizations.size());

        /*
         * Simulate Spring notifying the registered
         * callback after business transaction rollback.
         */
        synchronizations.getFirst()
                .afterCompletion(
                        TransactionSynchronization
                                .STATUS_ROLLED_BACK
                );

        ArgumentCaptor<BankAccountDeniedAudit> captor =
                ArgumentCaptor.forClass(
                        BankAccountDeniedAudit.class
                );

        verify(auditPort).appendDenial(
                captor.capture()
        );

        assertEquals(
                DenialReason.ACTION_FORBIDDEN,
                captor.getValue().reason()
        );

        assertEquals(
                BANK_ID,
                captor.getValue().bankId()
        );
    }

    /**
     * Unscoped denial events must not create database
     * audit rows using invented tenant information.
     */
    @Test
    void shouldNotPersistUnscopedDenial() {

        denialAudit.recordUnscopedDenial(
                CORRELATION_ID
        );

        verifyNoInteractions(auditPort);
    }

    /**
     * Denial audit failure must not replace the original
     * access rejection with an unrelated database error.
     */
    @Test
    void shouldPreserveDenialWhenAuditStoreFails() {

        doThrow(

                new DataAccessResourceFailureException(
                        "Simulated audit database unavailable"
                )

        ).when(auditPort).appendDenial(
                any(BankAccountDeniedAudit.class)
        );

        assertDoesNotThrow(() ->

                denialAudit.recordScopedDenial(

                        ACTOR,

                        CORRELATION_ID,

                        DenialReason.RESOURCE_NOT_FOUND
                )
        );

        verify(auditPort).appendDenial(
                any(BankAccountDeniedAudit.class)
        );
    }

    /**
     * If transaction synchronization is unavailable,
     * do not attempt independent persistence while
     * the business transaction is still active.
     */
    @Test
    void shouldAvoidUnsafePersistenceWithoutSynchronization() {

        TransactionSynchronizationManager
                .setActualTransactionActive(true);

        denialAudit.recordScopedDenial(

                ACTOR,

                CORRELATION_ID,

                DenialReason.ACTION_FORBIDDEN
        );

        verifyNoInteractions(auditPort);
    }

    /**
     * Transaction synchronization state is thread-local.
     * Always clear test-created state between tests.
     */
    @AfterEach
    void cleanUp() {

        if (TransactionSynchronizationManager
                .isSynchronizationActive()) {

            TransactionSynchronizationManager
                    .clearSynchronization();
        }

        TransactionSynchronizationManager
                .setActualTransactionActive(false);
    }
}