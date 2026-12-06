package com.commercialbanking.security.session.domain;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

/**
 * Defines the time-based security policy for banking sessions.
 *
 * Independent of Redis, Keycloak and Spring Security.
 */
public record SessionTimeoutPolicy(
        Duration idleTimeout,
        Duration absoluteTimeout,
        Duration terminalRetention
) {

    public SessionTimeoutPolicy {

        // Invalid timeout configuration must be rejected
        // before it can affect banking sessions.
        requirePositive(idleTimeout, "idleTimeout");
        requirePositive(absoluteTimeout, "absoluteTimeout");
        requirePositive(terminalRetention, "terminalRetention");

        // Inactivity timeout cannot exceed the maximum
        // permitted lifetime of a banking session.
        if (idleTimeout.compareTo(absoluteTimeout) > 0) {
            throw new IllegalArgumentException(
                    "Idle timeout must not exceed absolute timeout"
            );
        }
    }

    /**
     * Default policy proposed for the banking application.
     */
    public static SessionTimeoutPolicy defaults() {
        return new SessionTimeoutPolicy(
                Duration.ofMinutes(15),
                Duration.ofHours(8),
                Duration.ofHours(1)
        );
    }

    /**
     * Calculates the maximum lifetime from the original
     * trusted authentication timestamp.
     *
     * Token refresh and user activity must never change it.
     */
    public Instant absoluteExpiresAt(Instant startedAt) {

        Objects.requireNonNull(startedAt, "startedAt");

        return startedAt.plus(absoluteTimeout);
    }

    /**
     * Calculates the idle deadline after qualifying activity,
     * without extending the absolute session lifetime.
     */
    public Instant idleExpiresAt(
            Instant lastActivityAt,
            Instant absoluteExpiresAt
    ) {

        Objects.requireNonNull(lastActivityAt, "lastActivityAt");
        Objects.requireNonNull(absoluteExpiresAt, "absoluteExpiresAt");

        Instant candidate = lastActivityAt.plus(idleTimeout);

        // Activity must never extend the session
        // beyond its absolute deadline.
        return candidate.isBefore(absoluteExpiresAt)
                ? candidate
                : absoluteExpiresAt;
    }

    /**
     * Calculates the record cleanup deadline.
     *
     * Terminal records are retained beyond the absolute
     * deadline to support replay protection.
     */
    public Instant retentionExpiresAt(
            Instant absoluteExpiresAt
    ) {

        Objects.requireNonNull(
                absoluteExpiresAt,
                "absoluteExpiresAt"
        );

        return absoluteExpiresAt.plus(terminalRetention);
    }

    private static void requirePositive(
            Duration duration,
            String fieldName
    ) {

        if (duration == null
                || duration.isZero()
                || duration.isNegative()) {

            throw new IllegalArgumentException(
                    fieldName + " must be positive"
            );
        }
    }
}