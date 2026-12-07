package com.commercialbanking.common.idempotency;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Shared application service for retry-safe commands.
 *
 * Coordinates scoped locking, command receipt lookup,
 * request digest comparison and authorized replay.
 *
 * The command mutation, success audit and receipt must
 * participate in the same enclosing business transaction.
 *
 * Related requirements: FR-038, FR-041 and BR-041.
 */
@Service
public class IdempotencyService {

    private static final Logger log =
            LoggerFactory.getLogger(IdempotencyService.class);

    private final CommandReceiptRepository receiptRepository;
    private final CommandTransactionLock transactionLock;

    /**
     * Creates the shared idempotency service.
     *
     * @param receiptRepository append-only receipt persistence
     * @param transactionLock PostgreSQL command synchronization
     */
    public IdempotencyService(
            CommandReceiptRepository receiptRepository,
            CommandTransactionLock transactionLock
    ) {

        this.receiptRepository = receiptRepository;
        this.transactionLock = transactionLock;
    }

    /**
     * Executes a new command or replays its existing result.
     *
     * The caller must supply trusted authorization callbacks
     * and a business operation that includes its success audit.
     *
     * @param scope server-resolved command scope
     * @param idempotencyKey client-supplied retry key
     * @param bodyDigest canonical request digest
     * @param authorizeCommand verifies current command authority
     * @param authorizeReplay verifies access to retained result
     * @param executeAndAudit performs mutation and success audit
     * @return successful new or replayed command result
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public CommandResult executeOnce(
            CommandScope scope,
            String idempotencyKey,
            byte[] bodyDigest,
            Runnable authorizeCommand,
            Consumer<CommandResult> authorizeReplay,
            Supplier<CommandResult> executeAndAudit
    ) {

        Objects.requireNonNull(scope, "Command scope is required");

        Objects.requireNonNull(
                authorizeCommand,
                "Command authorization is required"
        );

        Objects.requireNonNull(
                authorizeReplay,
                "Replay authorization is required"
        );

        Objects.requireNonNull(
                executeAndAudit,
                "Business operation is required"
        );

        // Reject unauthorized commands before acquiring locks
        // or accessing existing receipt information.
        authorizeCommand.run();

        byte[] keyDigest =
                CommandDigests.keyDigest(idempotencyKey);

        if (bodyDigest == null || bodyDigest.length != 32) {

            throw new IllegalArgumentException(
                    "Invalid canonical command digest"
            );
        }

        byte[] canonicalBodyDigest = bodyDigest.clone();

        // Serialize commands sharing the complete scope and key.
        transactionLock.acquire(scope, keyDigest);

        // Authority may have changed while waiting for the lock.
        // The callback must recheck the original command scope.
        authorizeCommand.run();

        Optional<CommandReceipt> existingReceipt =
                receiptRepository.findByScopeAndKey(
                        scope,
                        keyDigest
                );

        if (existingReceipt.isPresent()) {

            // Evaluate expiry using fresh time after the
            // receipt has been retrieved.
            Instant checkedAt = transactionLock.currentTime();

            return replay(
                    existingReceipt.get(),
                    canonicalBodyDigest,
                    checkedAt,
                    authorizeReplay
            );
        }

        // Execute the business mutation and mandatory audit.
        // Any exception must propagate to the transaction.
        CommandResult result = Objects.requireNonNull(
                executeAndAudit.get(),
                "Business operation must return a result"
        );

        // Use fresh database time for receipt creation.
        Instant createdAt = transactionLock.currentTime();

        CommandReceipt receipt = CommandReceipt.success(
                UUID.randomUUID(),
                scope,
                keyDigest,
                canonicalBodyDigest,
                result.resultRef(),
                result.responseStatus(),
                createdAt
        );

        // Receipt insertion must succeed before the enclosing
        // business transaction is allowed to commit.
        receiptRepository.insert(receipt);

        log.debug(
                "Successful command receipt inserted "
                        + "into current transaction"
        );

        return result;
    }

    /**
     * Evaluates an existing receipt without repeating
     * the original business mutation.
     *
     * @param receipt existing scoped command receipt
     * @param bodyDigest incoming canonical request digest
     * @param checkedAt trusted current timestamp
     * @param authorizeReplay current result-access policy
     * @return original authorized command result
     */
    private CommandResult replay(
            CommandReceipt receipt,
            byte[] bodyDigest,
            Instant checkedAt,
            Consumer<CommandResult> authorizeReplay
    ) {

        // A future receipt timestamp indicates invalid time
        // or inconsistent retained data. Fail closed.
        if (checkedAt.isBefore(receipt.getCreatedAt())) {

            throw new IllegalStateException(
                    "Command receipt timestamp is invalid"
            );
        }

        // Expired keys cannot be reused until the controlled
        // retention and cleanup mechanism is implemented.
        if (receipt.isExpiredAt(checkedAt)) {

            throw new IdempotencyConflictException(
                    "Idempotency key has expired; use a new key"
            );
        }

        // Same scoped key with changed business inputs
        // must not execute another mutation.
        if (!receipt.matchesBody(bodyDigest)) {

            throw new IdempotencyConflictException(
                    "Idempotency key conflicts with an existing command"
            );
        }

        CommandResult result = new CommandResult(
                receipt.getResultRef(),
                receipt.getResponseStatus()
        );

        // Never disclose a retained result without fresh
        // resource-level authorization.
        authorizeReplay.accept(result);

        log.debug("Authorized command receipt replay");

        return result;
    }
}