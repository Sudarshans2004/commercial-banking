package com.commercialbanking.security.session.domain;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.time.Duration;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.*;

class BankingSessionTest {

    private static final Instant STARTED_AT =
            Instant.parse("2026-12-04T09:00:00Z");

    private static final SessionIdentity IDENTITY =
            new SessionIdentity(
                    "http://localhost:8180/realms/company",
                    "user-101",
                    "session-001"
            );

    private static final SessionTimeoutPolicy POLICY =
            SessionTimeoutPolicy.defaults();

    private final BankingSession session =
            BankingSession.start(
                    IDENTITY,
                    POLICY,
                    STARTED_AT
            );

    @Test
    void createsActiveSessionWithInitialDeadlines() {

        assertAll(
                () -> assertEquals(
                        BankingSessionStatus.ACTIVE,
                        session.status()
                ),
                () -> assertEquals(
                        IDENTITY,
                        session.identity()
                ),
                () -> assertEquals(
                        STARTED_AT,
                        session.startedAt()
                ),
                () -> assertEquals(
                        STARTED_AT,
                        session.lastActivityAt()
                ),
                () -> assertEquals(
                        STARTED_AT.plus(Duration.ofMinutes(15)),
                        session.idleExpiresAt()
                ),
                () -> assertEquals(
                        STARTED_AT.plus(Duration.ofHours(8)),
                        session.absoluteExpiresAt()
                ),
                () -> assertEquals(
                        STARTED_AT.plus(Duration.ofHours(9)),
                        session.retentionExpiresAt()
                )
        );
    }

    @Test
    void remainsActiveBeforeIdleDeadline() {

        Instant now = session.idleExpiresAt().minusMillis(1);

        BankingSession evaluated = session.evaluateAt(now);

        assertEquals(
                BankingSessionStatus.ACTIVE,
                evaluated.status()
        );
    }

    @Test
    void expiresAtExactIdleDeadline() {

        // Expiration must occur at the exact boundary.
        BankingSession evaluated = session.evaluateAt(
                session.idleExpiresAt()
        );

        assertEquals(
                BankingSessionStatus.IDLE_EXPIRED,
                evaluated.status()
        );
    }

    @Test
    void qualifyingActivityExtendsOnlyIdleDeadline() {

        Instant activityAt =
                STARTED_AT.plus(Duration.ofMinutes(10));

        BankingSession updated =
                session.recordActivity(activityAt);

        assertAll(
                () -> assertEquals(
                        BankingSessionStatus.ACTIVE,
                        updated.status()
                ),
                () -> assertEquals(
                        activityAt,
                        updated.lastActivityAt()
                ),
                () -> assertEquals(
                        STARTED_AT.plus(Duration.ofMinutes(25)),
                        updated.idleExpiresAt()
                ),
                () -> assertEquals(
                        session.startedAt(),
                        updated.startedAt()
                ),
                () -> assertEquals(
                        session.absoluteExpiresAt(),
                        updated.absoluteExpiresAt()
                ),
                () -> assertEquals(
                        session.retentionExpiresAt(),
                        updated.retentionExpiresAt()
                ),
                // The original object must remain unchanged.
                () -> assertEquals(
                        STARTED_AT,
                        session.lastActivityAt()
                )
        );
    }

    @Test
    void activityAtIdleDeadlineCannotReviveSession() {

        BankingSession updated = session.recordActivity(
                session.idleExpiresAt()
        );

        assertAll(
                () -> assertEquals(
                        BankingSessionStatus.IDLE_EXPIRED,
                        updated.status()
                ),
                () -> assertEquals(
                        STARTED_AT,
                        updated.lastActivityAt()
                )
        );
    }

    @Test
    void continuousActivityCannotBypassAbsoluteTimeout() {

        BankingSession current = session;

        // Simulate qualifying activity every ten minutes.
        // No real waiting is required.
        for (int minute = 10; minute < 480; minute += 10) {

            current = current.recordActivity(
                    STARTED_AT.plus(
                            Duration.ofMinutes(minute)
                    )
            );

            assertEquals(
                    BankingSessionStatus.ACTIVE,
                    current.status()
            );
        }

        Instant absoluteDeadline =
                STARTED_AT.plus(Duration.ofHours(8));

        // Activity near the end of the session must
        // not extend the original absolute deadline.
        assertEquals(
                absoluteDeadline,
                current.idleExpiresAt()
        );

        assertEquals(
                BankingSessionStatus.ACTIVE,
                current.evaluateAt(
                        absoluteDeadline.minusMillis(1)
                ).status()
        );

        BankingSession expired =
                current.recordActivity(absoluteDeadline);

        assertEquals(
                BankingSessionStatus.ABSOLUTE_EXPIRED,
                expired.status()
        );
    }

    @Test
    void revokesActiveSession() {

        BankingSession revoked = session.revoke();

        assertEquals(
                BankingSessionStatus.REVOKED,
                revoked.status()
        );

        assertEquals(
                BankingSessionStatus.ACTIVE,
                session.status()
        );
    }

    @ParameterizedTest
    @EnumSource(
            value = BankingSessionStatus.class,
            names = {
                    "IDLE_EXPIRED",
                    "ABSOLUTE_EXPIRED",
                    "REVOKED"
            }
    )
    void terminalSessionsCannotBeReactivated(
            BankingSessionStatus terminalStatus
    ) {

        BankingSession ended = switch (terminalStatus) {

            case IDLE_EXPIRED ->
                    session.evaluateAt(session.idleExpiresAt());

            case ABSOLUTE_EXPIRED ->
                    session.evaluateAt(session.absoluteExpiresAt());

            case REVOKED ->
                    session.revoke();

            default ->
                    throw new IllegalArgumentException(
                            "Expected terminal status"
                    );
        };

        Instant later =
                STARTED_AT.plus(Duration.ofHours(9));

        // Every transition must preserve a terminal state.
        assertAll(
                () -> assertSame(
                        ended,
                        ended.recordActivity(later)
                ),
                () -> assertSame(
                        ended,
                        ended.evaluateAt(later)
                ),
                () -> assertSame(
                        ended,
                        ended.revoke()
                )
        );
    }

    @Test
    void rejectsClockRollback() {

        BankingSession updated = session.recordActivity(
                STARTED_AT.plus(Duration.ofMinutes(10))
        );

        Instant olderTime =
                STARTED_AT.plus(Duration.ofMinutes(5));

        // Stale timestamps must never overwrite
        // newer activity or extend a session.
        assertThrows(
                IllegalArgumentException.class,
                () -> updated.recordActivity(olderTime)
        );
    }

    @Test
    void rejectsInvalidSessionTimestamps() {

        assertAll(
                () -> assertThrows(
                        IllegalArgumentException.class,
                        () -> new BankingSession(
                                IDENTITY,
                                POLICY,
                                STARTED_AT,
                                STARTED_AT.minusSeconds(1),
                                BankingSessionStatus.ACTIVE
                        )
                ),
                () -> assertThrows(
                        IllegalArgumentException.class,
                        () -> new BankingSession(
                                IDENTITY,
                                POLICY,
                                STARTED_AT,
                                session.absoluteExpiresAt(),
                                BankingSessionStatus.ACTIVE
                        )
                )
        );
    }

    @Test
    void repeatedActivityAtSameTimeDoesNotChangeSession() {

        assertSame(
                session,
                session.recordActivity(STARTED_AT)
        );
    }
}