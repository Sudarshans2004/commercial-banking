package com.commercialbanking.user.application.port;

import java.time.Instant;
import java.util.UUID;

/**
 * Coordinates post-commit invitation delivery.
 *
 * Implementations must revalidate the company, member,
 * invitation and approved recipient before delivery.
 *
 * External network operations must not hold database
 * authorization or invitation mutation locks.
 */
public interface InvitationDispatch {

    /**
     * Indicates whether a supported delivery mechanism
     * is configured.
     *
     * This check must be local and must not perform
     * external network operations because the issuance
     * transaction is still active.
     */
    boolean available();

    /**
     * Dispatches a newly issued invitation after commit.
     *
     * The raw credential is temporary and must not be
     * persisted or logged.
     *
     * Implementations must distinguish confirmed rejection
     * from uncertain delivery outcomes.
     */
    void dispatch(
            UUID bankId,
            UUID companyId,
            UUID memberId,
            UUID invitationId,
            String storedEmail,
            String rawToken,
            Instant expiresAt
    );
}