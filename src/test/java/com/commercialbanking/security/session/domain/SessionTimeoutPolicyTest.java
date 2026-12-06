package com.commercialbanking.security.session.domain;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Duration;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.*;

class SessionTimeoutPolicyTest {

    private static final Instant STARTED_AT =
            Instant.parse("2026-12-04T09:00:00Z");

    private final SessionTimeoutPolicy policy =
            SessionTimeoutPolicy.defaults();

    @Test
    void createsDefaultTimeoutPolicy() {

        assertAll(
                () -> assertEquals(
                        Duration.ofMinutes(15),
                        policy.idleTimeout()
                ),
                () -> assertEquals(
                        Duration.ofHours(8),
                        policy.absoluteTimeout()
                ),
                () -> assertEquals(
                        Duration.ofHours(1),
                        policy.terminalRetention()
                )
        );
    }

    @Test
    void calculatesAbsoluteDeadlineFromAuthenticationTime() {

        // The maximum session lifetime is calculated
        // from the original authentication timestamp.
        Instant expiresAt =
                policy.absoluteExpiresAt(STARTED_AT);

        assertEquals(
                Instant.parse("2026-12-04T17:00:00Z"),
                expiresAt
        );
    }

    @Test
    void calculatesInitialIdleDeadline() {

        Instant absoluteExpiresAt =
                policy.absoluteExpiresAt(STARTED_AT);

        Instant idleExpiresAt =
                policy.idleExpiresAt(
                        STARTED_AT,
                        absoluteExpiresAt
                );

        assertEquals(
                Instant.parse("2026-12-04T09:15:00Z"),
                idleExpiresAt
        );
    }

    @Test
    void calculatesIdleDeadlineAfterQualifyingActivity() {

        Instant lastActivityAt =
                Instant.parse("2026-12-04T09:10:00Z");

        Instant absoluteExpiresAt =
                policy.absoluteExpiresAt(STARTED_AT);

        Instant idleExpiresAt =
                policy.idleExpiresAt(
                        lastActivityAt,
                        absoluteExpiresAt
                );

        assertEquals(
                Instant.parse("2026-12-04T09:25:00Z"),
                idleExpiresAt
        );
    }

    @Test
    void idleDeadlineCannotExceedAbsoluteDeadline() {

        // Activity at 4:55 PM must not extend
        // the session beyond its 5:00 PM absolute limit.
        Instant lastActivityAt =
                Instant.parse("2026-12-04T16:55:00Z");

        Instant absoluteExpiresAt =
                policy.absoluteExpiresAt(STARTED_AT);

        Instant idleExpiresAt =
                policy.idleExpiresAt(
                        lastActivityAt,
                        absoluteExpiresAt
                );

        assertEquals(
                absoluteExpiresAt,
                idleExpiresAt
        );
    }

    @Test
    void calculatesRetentionDeadline() {

        Instant absoluteExpiresAt =
                policy.absoluteExpiresAt(STARTED_AT);

        Instant retentionExpiresAt =
                policy.retentionExpiresAt(
                        absoluteExpiresAt
                );

        assertEquals(
                Instant.parse("2026-12-04T18:00:00Z"),
                retentionExpiresAt
        );
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"PT0S", "PT-1S"})
    void rejectsInvalidTimeoutDurations(String invalidValue) {

        Duration invalidDuration = invalidValue == null
                ? null
                : Duration.parse(invalidValue);

        // Every configured duration must be positive.
        assertAll(
                () -> assertThrows(
                        IllegalArgumentException.class,
                        () -> new SessionTimeoutPolicy(
                                invalidDuration,
                                Duration.ofHours(8),
                                Duration.ofHours(1)
                        )
                ),
                () -> assertThrows(
                        IllegalArgumentException.class,
                        () -> new SessionTimeoutPolicy(
                                Duration.ofMinutes(15),
                                invalidDuration,
                                Duration.ofHours(1)
                        )
                ),
                () -> assertThrows(
                        IllegalArgumentException.class,
                        () -> new SessionTimeoutPolicy(
                                Duration.ofMinutes(15),
                                Duration.ofHours(8),
                                invalidDuration
                        )
                )
        );
    }

    @Test
    void rejectsIdleTimeoutGreaterThanAbsoluteTimeout() {

        assertThrows(
                IllegalArgumentException.class,
                () -> new SessionTimeoutPolicy(
                        Duration.ofHours(10),
                        Duration.ofHours(8),
                        Duration.ofHours(1)
                )
        );
    }
}