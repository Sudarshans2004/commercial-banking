package com.commercialbanking.user.application.port;

import java.time.Instant;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Application port for retry-safe company user creation.
 *
 * Delegates command receipt coordination to the shared
 * idempotency infrastructure.
 *
 * Matching retries return the original member ID without
 * repeating the member creation or success audit.
 *
 * Member creation, audit and receipt persistence must
 * participate in the same database transaction.
 */
public interface CompanyUserCreationReceipts {

    /**
     * Executes a new command or returns an existing result.
     *
     * @param scope server-resolved authorization scope
     * @param route server-defined command route
     * @param idempotencyKey validated client-supplied key
     * @param bodyDigest canonical company user request digest
     * @param now current command timestamp
     * @param create callback that creates and audits the member
     * @return newly created or previously created member ID
     */
    UUID execute(
            CompanyUserCreationAuthority.CreationScope scope,
            String route,
            String idempotencyKey,
            byte[] bodyDigest,
            Instant now,
            Supplier<UUID> create
    );
}