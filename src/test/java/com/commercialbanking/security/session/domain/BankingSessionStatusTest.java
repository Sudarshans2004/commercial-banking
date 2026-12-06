package com.commercialbanking.security.session.domain;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BankingSessionStatusTest {

    @Test
    void activeSessionIsNotTerminal() {

        // An active session remains eligible for further
        // deadline and authorization validation.
        assertFalse(BankingSessionStatus.ACTIVE.isTerminal());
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
    void endedSessionsAreTerminal(BankingSessionStatus status) {

        // All ended session states must be classified as terminal.
        assertTrue(status.isTerminal());
    }
}