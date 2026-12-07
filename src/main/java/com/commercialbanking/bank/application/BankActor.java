package com.commercialbanking.bank.application;

import java.util.Objects;
import java.util.UUID;

/**
 * Immutable application-level identity context for a
 * resolved Bank Admin.
 *
 * Contains the local administrator identity and the bank
 * scope established through authenticated identity resolution.
 *
 * Does not contain JWT tokens, credentials or MFA secrets.
 *
 * Related requirements: FR-036, FR-038 and FR-041.
 *
 * @param bankId authorized bank identifier
 * @param adminId local Bank Admin identifier
 */
public record BankActor(
        UUID bankId,
        UUID adminId
) {

    /**
     * Ensures that the resolved actor has both a valid
     * bank identity and administrator identity.
     */
    public BankActor {

        Objects.requireNonNull(
                bankId, "Bank ID is required"
        );

        Objects.requireNonNull(
                adminId, "Bank Admin ID is required"
        );
    }

    /**
     * Returns the stable internal actor reference used
     * by audit events and idempotency receipts.
     *
     * Uses the local administrator identity instead of
     * exposing raw identity-provider claims.
     *
     * @return namespaced administrator reference
     */
    public String actorRef() {

        return "bank-admin:" + adminId;
    }
}