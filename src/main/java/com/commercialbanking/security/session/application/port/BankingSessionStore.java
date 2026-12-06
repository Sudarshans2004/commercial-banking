package com.commercialbanking.security.session.application.port;

import com.commercialbanking.security.session.domain.SessionIdentity;
import com.commercialbanking.security.session.domain.SessionTimeoutPolicy;

import java.time.Instant;

/**
 * Storage contract for application-managed banking sessions.
 *
 * Implementations must enforce session state transitions atomically.
 * Ordinary validation and activity operations must never create sessions.
 */
public interface BankingSessionStore {

    /**
     * Registers a session following trusted fresh authentication.
     *
     * The caller must verify authentication evidence, MFA,
     * event authenticity and registration eligibility.
     *
     * The implementation must atomically enforce freshness,
     * duplicate protection and the current recovery generation.
     *
     * Duplicate registration must never reset existing deadlines.
     */
    RegistrationResult register(
            SessionIdentity identity,
            SessionTimeoutPolicy policy,
            Instant authenticatedAt,
            String registrationEventId,
            long generation
    );

    /**
     * Validates an existing session using trusted server time.
     *
     * Checks identity, lifecycle state, idle deadline,
     * absolute deadline and recovery generation.
     *
     * May persist an expiration transition, but must not
     * extend the session's activity deadline.
     */
    AccessResult validate(SessionIdentity identity);

    /**
     * Atomically validates the session and records activity.
     *
     * The application layer must establish authorization
     * and activity eligibility before invoking this operation.
     *
     * Expired, revoked or missing sessions must not be recreated.
     */
    AccessResult recordActivity(SessionIdentity identity);

    /**
     * Revokes a session belonging to the authenticated identity.
     *
     * Must verify ownership and preserve existing terminal states.
     * A missing session requires a revocation marker to prevent
     * a pending registration event from activating it later.
     */
    RevocationResult revoke(SessionIdentity identity);

    /**
     * Revokes a session identified by a trusted provider event.
     *
     * Only the authenticated provider adapter may initiate
     * this operation after validating the event.
     *
     * The event's administrator identity must not be
     * mistaken for the terminated session's owner.
     */
    RevocationResult revokeProviderSession(
            String issuer,
            String sessionId
    );

    enum RegistrationResult {

        CREATED,

        // Same valid event was previously processed.
        // Existing deadlines remain unchanged.
        ALREADY_REGISTERED,

        // Invalid, stale, conflicting or terminated session.
        REJECTED,

        // Required storage or recovery authority unavailable.
        UNAVAILABLE
    }

    enum AccessResult {

        ACTIVE,

        IDLE_EXPIRED,

        ABSOLUTE_EXPIRED,

        REVOKED,

        NOT_FOUND,

        IDENTITY_MISMATCH,

        // Session data or trusted time cannot be safely evaluated.
        INVALID_STATE,

        // Required authoritative dependency unavailable.
        UNAVAILABLE
    }

    enum RevocationResult {

        // Session revoked or a blocking marker created.
        REVOKED,

        ALREADY_TERMINAL,

        IDENTITY_MISMATCH,

        UNAVAILABLE
    }
}