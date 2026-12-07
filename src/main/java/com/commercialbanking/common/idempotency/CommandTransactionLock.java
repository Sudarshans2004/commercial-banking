package com.commercialbanking.common.idempotency;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.ResultSetExtractor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.HexFormat;
import java.util.Objects;

/**
 * Provides PostgreSQL transaction-level synchronization
 * for commands sharing the same idempotency scope and key.
 *
 * Locks remain active until the enclosing transaction
 * commits or rolls back.
 *
 * Related requirements: FR-041 and BR-041.
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
public class CommandTransactionLock {

    private final JdbcTemplate jdbcTemplate;

    /**
     * Uses the application's transaction-aware DataSource.
     *
     * @param jdbcTemplate Spring-managed JDBC operations
     */
    public CommandTransactionLock(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    /**
     * Acquires an advisory lock for the complete command scope.
     *
     * @param scope authenticated command scope
     * @param keyDigest SHA-256 idempotency key digest
     */
    public void acquire(
            CommandScope scope,
            byte[] keyDigest
    ) {

        Objects.requireNonNull(scope, "Command scope is required");

        if (keyDigest == null || keyDigest.length != 32) {
            throw new IllegalArgumentException(
                    "Invalid command key digest"
            );
        }

        if (TransactionSynchronizationManager
                .isCurrentTransactionReadOnly()) {

            throw new IllegalStateException(
                    "Command requires a writable transaction"
            );
        }

        // READ COMMITTED allows a waiting request to see
        // the receipt committed by the preceding transaction.
        String isolation = jdbcTemplate.queryForObject(
                "SHOW transaction_isolation",
                String.class
        );

        if (!"read committed".equals(isolation)) {
            throw new IllegalStateException(
                    "Command requires READ COMMITTED isolation"
            );
        }

        String lockScope =
                scope.bankId() + ":"
                        + scope.companyId() + ":"
                        + scope.actorRef() + ":"
                        + scope.route() + ":"
                        + HexFormat.of().formatHex(keyDigest);

        // Use a transaction-level lock rather than a
        // session-level lock that could survive a commit.
        jdbcTemplate.query(
                """
                SELECT pg_advisory_xact_lock(
                    hashtextextended(?, 0)
                )
                """,
                (ResultSetExtractor<Void>) resultSet -> {

                    if (!resultSet.next()) {
                        throw new IllegalStateException(
                                "Command lock acquisition failed"
                        );
                    }

                    return null;
                },
                lockScope
        );
    }

    /**
     * Reads the actual current PostgreSQL time.
     *
     * Unlike transaction_timestamp(), clock_timestamp()
     * advances while a transaction waits for a lock.
     *
     * @return trusted database timestamp
     */
    public Instant currentTime() {

        OffsetDateTime currentTime =
                jdbcTemplate.queryForObject(
                        "SELECT clock_timestamp()",
                        OffsetDateTime.class
                );

        return Objects.requireNonNull(currentTime)
                .toInstant();
    }
}