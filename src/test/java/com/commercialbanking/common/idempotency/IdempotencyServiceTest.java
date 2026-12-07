package com.commercialbanking.common.idempotency;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Supplier;
import static org.mockito.AdditionalMatchers.aryEq;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * Unit tests for command execution and authorized replay.
 *
 * Verifies service coordination independently of PostgreSQL.
 * Actual locking and rollback behavior require integration tests.
 *
 * Related requirements: FR-041 and BR-041.
 */
class IdempotencyServiceTest {

    private static final Logger log =
            LoggerFactory.getLogger(IdempotencyServiceTest.class);

    private static final String KEY = "synthetic-command-key";

    private static final Instant NOW =
            Instant.parse("2026-12-04T10:00:00Z");

    private final CommandScope scope = new CommandScope(
            UUID.randomUUID(),
            null,
            "bank-admin:" + UUID.randomUUID(),
            "POST /api/v1/bank/account-types"
    );

    private final byte[] keyDigest =
            CommandDigests.keyDigest(KEY);

    private final byte[] bodyDigest =
            CommandDigests.bodyDigest(
                    "test.v1", "COMM_DDA"
            );

    private final CommandResult originalResult =
            new CommandResult(
                    UUID.randomUUID().toString(),
                    201
            );

    private final CommandReceiptRepository repository =
            mock(CommandReceiptRepository.class);

    private final CommandTransactionLock transactionLock =
            mock(CommandTransactionLock.class);

    private final Runnable authorizeCommand =
            mock(Runnable.class);

    @SuppressWarnings("unchecked")
    private final Consumer<CommandResult> authorizeReplay =
            mock(Consumer.class);

    @SuppressWarnings("unchecked")
    private final Supplier<CommandResult> businessOperation =
            mock(Supplier.class);

    private final IdempotencyService service =
            new IdempotencyService(
                    repository,
                    transactionLock
            );

    /**
     * Establishes a deterministic clock for expiry testing.
     */
    @BeforeEach
    void setUp() {

        when(transactionLock.currentTime())
                .thenReturn(NOW);
    }

    /**
     * Verifies new command execution and receipt insertion.
     */
    @Test
    void executesNewCommandAndStoresReceipt() {

        when(repository.findByScopeAndKey(
                eq(scope), aryEq(keyDigest)
        )).thenReturn(Optional.empty());

        when(businessOperation.get())
                .thenReturn(originalResult);

        CommandResult result = execute();

        assertEquals(originalResult, result);

        // Verify security, locking and mutation ordering.
        var order = inOrder(
                authorizeCommand,
                transactionLock,
                repository,
                businessOperation
        );

        order.verify(authorizeCommand).run();

        order.verify(transactionLock)
                .acquire(eq(scope), aryEq(keyDigest));

        order.verify(authorizeCommand).run();

        order.verify(repository)
                .findByScopeAndKey(
                        eq(scope), aryEq(keyDigest)
                );

        order.verify(businessOperation).get();

        order.verify(transactionLock).currentTime();

        order.verify(repository).insert(argThat(receipt ->
                receipt.getResultRef()
                        .equals(originalResult.resultRef())
                        && receipt.getResponseStatus() == 201
                        && receipt.matchesBody(bodyDigest)
                        && receipt.getCreatedAt().equals(NOW)
        ));

        verifyNoInteractions(authorizeReplay);

        log.info("New command and receipt verified");
    }

    /**
     * Verifies that an identical retry returns the
     * original authorized result without another mutation.
     */
    @Test
    void replaysExistingAuthorizedResult() {

        mockReceipt(
                bodyDigest,
                NOW.minusSeconds(60)
        );

        CommandResult result = execute();

        assertEquals(originalResult, result);

        verify(authorizeCommand, times(2)).run();

        verify(authorizeReplay).accept(originalResult);

        verifyNoInteractions(businessOperation);

        verify(repository, never())
                .insert(any(CommandReceipt.class));

        log.info("Authorized command replay verified");
    }

    /**
     * Verifies that changing the body while retaining
     * the same scoped key rejects the command.
     */
    @Test
    void rejectsChangedRequestBody() {

        byte[] differentBody =
                CommandDigests.bodyDigest(
                        "test.v1", "COMM_SAV"
                );

        mockReceipt(
                differentBody,
                NOW.minusSeconds(60)
        );

        assertThrows(
                IdempotencyConflictException.class,
                this::execute
        );

        verifyNoInteractions(
                businessOperation,
                authorizeReplay
        );

        verify(repository, never())
                .insert(any(CommandReceipt.class));

        log.info("Conflicting command body rejected");
    }

    /**
     * Verifies rejection at the exact expiry boundary.
     */
    @Test
    void rejectsExpiredReceipt() {

        mockReceipt(
                bodyDigest,
                NOW.minusSeconds(86400)
        );

        assertThrows(
                IdempotencyConflictException.class,
                this::execute
        );

        verifyNoInteractions(businessOperation);

        verify(repository, never())
                .insert(any(CommandReceipt.class));

        log.info("Expired command receipt rejected");
    }

    /**
     * Verifies that inconsistent future receipt timestamps
     * fail closed rather than allowing another mutation.
     */
    @Test
    void rejectsFutureReceiptTimestamp() {

        mockReceipt(
                bodyDigest,
                NOW.plusSeconds(1)
        );

        assertThrows(
                IllegalStateException.class,
                this::execute
        );

        verifyNoInteractions(businessOperation);

        log.info("Future receipt timestamp rejected");
    }

    /**
     * Verifies that an unauthorized request cannot
     * acquire a lock or retrieve receipt information.
     */
    @Test
    void rejectsUnauthorizedCommand() {

        doThrow(new SecurityException("Access denied"))
                .when(authorizeCommand).run();

        assertThrows(
                SecurityException.class,
                this::execute
        );

        verifyNoInteractions(
                repository,
                transactionLock,
                businessOperation,
                authorizeReplay
        );

        log.info("Unauthorized command rejected");
    }

    /**
     * Verifies that authority is rechecked after waiting
     * for the transaction-level command lock.
     */
    @Test
    void rejectsAuthorityLostWhileWaiting() {

        doNothing()
                .doThrow(new SecurityException("Access denied"))
                .when(authorizeCommand).run();

        assertThrows(
                SecurityException.class,
                this::execute
        );

        verify(transactionLock)
                .acquire(eq(scope), aryEq(keyDigest));

        verifyNoInteractions(
                repository,
                businessOperation,
                authorizeReplay
        );

        log.info("Authority loss after lock correctly rejected");
    }

    /**
     * Verifies that a retained result is not returned
     * if the caller no longer has access to its resource.
     */
    @Test
    void rejectsUnauthorizedReplay() {

        mockReceipt(
                bodyDigest,
                NOW.minusSeconds(60)
        );

        doThrow(new SecurityException("Access denied"))
                .when(authorizeReplay)
                .accept(originalResult);

        assertThrows(
                SecurityException.class,
                this::execute
        );

        verifyNoInteractions(businessOperation);

        verify(repository, never())
                .insert(any(CommandReceipt.class));

        log.info("Unauthorized replay rejected");
    }

    /**
     * Verifies that failed business operations do not
     * generate successful command receipts.
     */
    @Test
    void doesNotStoreReceiptWhenBusinessOperationFails() {

        when(repository.findByScopeAndKey(
                eq(scope), aryEq(keyDigest)
        )).thenReturn(Optional.empty());

        when(businessOperation.get())
                .thenThrow(new IllegalStateException(
                        "Simulated business failure"
                ));

        assertThrows(
                IllegalStateException.class,
                this::execute
        );

        verify(repository, never())
                .insert(any(CommandReceipt.class));

        log.info("Failed command receipt suppression verified");
    }

    /**
     * Verifies that receipt insertion failures propagate
     * to the enclosing business transaction.
     */
    @Test
    void propagatesReceiptPersistenceFailure() {

        when(repository.findByScopeAndKey(
                eq(scope), aryEq(keyDigest)
        )).thenReturn(Optional.empty());

        when(businessOperation.get())
                .thenReturn(originalResult);

        doThrow(new IllegalStateException(
                "Simulated receipt persistence failure"
        )).when(repository)
                .insert(any(CommandReceipt.class));

        assertThrows(
                IllegalStateException.class,
                this::execute
        );

        verify(businessOperation).get();

        log.info("Receipt persistence failure propagated");
    }

    /**
     * Executes the service with synthetic test callbacks.
     */
    private CommandResult execute() {

        return service.executeOnce(
                scope,
                KEY,
                bodyDigest,
                authorizeCommand,
                authorizeReplay,
                businessOperation
        );
    }

    /**
     * Prepares an existing receipt before Mockito stubbing.
     *
     * @param digest retained canonical body digest
     * @param createdAt retained receipt creation time
     */
    private void mockReceipt(
            byte[] digest,
            Instant createdAt
    ) {

        CommandReceipt receipt = CommandReceipt.success(
                UUID.randomUUID(),
                scope,
                keyDigest,
                digest,
                originalResult.resultRef(),
                originalResult.responseStatus(),
                createdAt
        );

        when(repository.findByScopeAndKey(
                eq(scope), aryEq(keyDigest)
        )).thenReturn(Optional.of(receipt));
    }
}