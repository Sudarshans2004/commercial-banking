package com.commercialbanking.security.session.domain;

import java.time.Instant;
import java.util.Objects;

/**
 * Represents an application-managed banking session.
 *
 * Session transitions are immutable and independent
 * of the underlying identity provider or storage system.
 */
public record BankingSession(
        SessionIdentity identity,
        SessionTimeoutPolicy policy,
        Instant startedAt,
        Instant lastActivityAt,
        BankingSessionStatus status
) {

    public BankingSession {

        Objects.requireNonNull(identity, "identity");
        Objects.requireNonNull(policy, "policy");
        Objects.requireNonNull(startedAt, "startedAt");
        Objects.requireNonNull(lastActivityAt, "lastActivityAt");
        Objects.requireNonNull(status, "status");

        // Activity cannot occur before the original
        // authentication timestamp.
        if (lastActivityAt.isBefore(startedAt)) {
            throw new IllegalArgumentException(
                    "Last activity cannot precede session start"
            );
        }

        // No qualifying activity can occur at or after
        // the maximum permitted session lifetime.
        if (!lastActivityAt.isBefore(
                policy.absoluteExpiresAt(startedAt))) {

            throw new IllegalArgumentException(
                    "Last activity must precede absolute expiration"
            );
        }
    }

    /**
     * Creates a session using a trusted authentication timestamp.
     *
     * The caller must verify fresh authentication, MFA
     * and registration eligibility before invoking this method.
     */
    public static BankingSession start(
            SessionIdentity identity,
            SessionTimeoutPolicy policy,
            Instant authenticatedAt
    ) {

        return new BankingSession(
                identity,
                policy,
                authenticatedAt,
                authenticatedAt,
                BankingSessionStatus.ACTIVE
        );
    }

    /**
     * Absolute expiration remains fixed for the session lifetime.
     */
    public Instant absoluteExpiresAt() {
        return policy.absoluteExpiresAt(startedAt);
    }

    /**
     * Idle expiration depends on the last qualifying activity,
     * but cannot exceed absolute expiration.
     */
    public Instant idleExpiresAt() {
        return policy.idleExpiresAt(
                lastActivityAt,
                absoluteExpiresAt()
        );
    }

    /**
     * Determines when the stored session record can be removed.
     */
    public Instant retentionExpiresAt() {
        return policy.retentionExpiresAt(
                absoluteExpiresAt()
        );
    }

    /**
     * Evaluates the current session lifecycle state.
     *
     * Expiration applies at the exact deadline,
     * not only after the deadline has passed.
     */
    public BankingSession evaluateAt(Instant now) {

        Objects.requireNonNull(now, "now");

        // Terminal states are permanent.
        if (status.isTerminal()) {
            return this;
        }

        // Reject inconsistent time instead of extending
        // a session using a stale or reversed clock.
        if (now.isBefore(lastActivityAt)) {
            throw new IllegalArgumentException(
                    "Evaluation time cannot precede last activity"
            );
        }

        // Absolute expiration takes precedence when
        // both deadlines have been reached.
        if (!now.isBefore(absoluteExpiresAt())) {

            return withStatus(
                    BankingSessionStatus.ABSOLUTE_EXPIRED
            );
        }

        if (!now.isBefore(idleExpiresAt())) {

            return withStatus(
                    BankingSessionStatus.IDLE_EXPIRED
            );
        }

        return this;
    }

    /**
     * Records qualifying activity for a valid session.
     *
     * Authorization and activity eligibility must already
     * have been established by the application layer.
     */
    public BankingSession recordActivity(Instant now) {

        // Always evaluate expiration before updating activity.
        // Otherwise an expired session could be revived.
        BankingSession evaluated = evaluateAt(now);

        if (evaluated.status().isTerminal()) {
            return evaluated;
        }

        // Repeated activity at the same timestamp
        // does not require a new state.
        if (now.equals(lastActivityAt)) {
            return this;
        }

        return new BankingSession(
                identity,
                policy,
                startedAt,
                now,
                BankingSessionStatus.ACTIVE
        );
    }

    /**
     * Terminates the session without allowing reactivation.
     *
     * Revocation does not depend on the current clock.
     */
    public BankingSession revoke() {

        // Preserve an already recorded terminal state.
        if (status.isTerminal()) {
            return this;
        }

        return withStatus(BankingSessionStatus.REVOKED);
    }

    private BankingSession withStatus(
            BankingSessionStatus newStatus
    ) {

        return new BankingSession(
                identity,
                policy,
                startedAt,
                lastActivityAt,
                newStatus
        );
    }
}