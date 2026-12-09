package com.commercialbanking.account.domain;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class BankAccountStatusTest {

    /**
     * Verify every combination of source and target states.
     *
     * Same-state requests are not transitions.
     * CLOSED must remain a terminal state.
     */
    @ParameterizedTest
    @CsvSource({
            "ACTIVE, ACTIVE, false",
            "ACTIVE, SUSPENDED, true",
            "ACTIVE, CLOSED, true",

            "SUSPENDED, ACTIVE, true",
            "SUSPENDED, SUSPENDED, false",
            "SUSPENDED, CLOSED, true",

            "CLOSED, ACTIVE, false",
            "CLOSED, SUSPENDED, false",
            "CLOSED, CLOSED, false"
    })
    void shouldEnforceAccountLifecycleTransitions(
            BankAccountStatus currentStatus,
            BankAccountStatus targetStatus,
            boolean expected
    ) {

        assertEquals(
                expected,
                currentStatus.canTransitionTo(targetStatus)
        );
    }

    /**
     * A missing target status must never be treated
     * as an authorized lifecycle transition.
     */
    @Test
    void shouldRejectNullTargetStatus() {

        for (BankAccountStatus status
                : BankAccountStatus.values()) {

            assertFalse(status.canTransitionTo(null));
        }
    }
}