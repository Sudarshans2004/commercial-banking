package com.commercialbanking.bankingservice.application;

import com.commercialbanking.bankingservice.domain.CompanyServiceStatus;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.*;

class CompanyServiceMaintenanceCommandTest {

    /**
     * Both supported lifecycle targets are valid inputs.
     */
    @ParameterizedTest
    @EnumSource(CompanyServiceStatus.class)
    void shouldAcceptValidLifecycleCommand(
            CompanyServiceStatus status
    ) {

        var command = new CompanyServiceMaintenanceCommand(
                status,
                "Approved lifecycle maintenance"
        );

        assertEquals(status, command.status());

        assertEquals(
                "Approved lifecycle maintenance",
                command.reason()
        );
    }

    @Test
    void shouldRejectMissingStatus() {

        assertThrowsExactly(
                IllegalArgumentException.class,
                () -> new CompanyServiceMaintenanceCommand(
                        null,
                        "Approved maintenance"
                )
        );
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", " ", "abc", "   ab   "})
    void shouldRejectInvalidReason(String reason) {

        assertThrowsExactly(
                IllegalArgumentException.class,
                () -> new CompanyServiceMaintenanceCommand(
                        CompanyServiceStatus.SUSPENDED,
                        reason
                )
        );
    }

    @Test
    void shouldAcceptMaximumReasonLength() {

        String reason = "A".repeat(240);

        var command = new CompanyServiceMaintenanceCommand(
                CompanyServiceStatus.SUSPENDED,
                reason
        );

        assertEquals(reason, command.reason());
    }

    @Test
    void shouldRejectOversizedReason() {

        assertThrowsExactly(
                IllegalArgumentException.class,
                () -> new CompanyServiceMaintenanceCommand(
                        CompanyServiceStatus.ENABLED,
                        "A".repeat(241)
                )
        );
    }

    @Test
    void shouldRejectNullCharacter() {

        assertThrowsExactly(
                IllegalArgumentException.class,
                () -> new CompanyServiceMaintenanceCommand(
                        CompanyServiceStatus.SUSPENDED,
                        "Approved\0maintenance"
                )
        );
    }

    @Test
    void shouldRejectMalformedUnicode() {

        String reason =
                "Approved maintenance " + '\uD800';

        assertThrowsExactly(
                IllegalArgumentException.class,
                () -> new CompanyServiceMaintenanceCommand(
                        CompanyServiceStatus.ENABLED,
                        reason
                )
        );
    }

    @Test
    void shouldPreserveOriginalReason() {

        String reason = "  Approved restoration  ";

        var command = new CompanyServiceMaintenanceCommand(
                CompanyServiceStatus.ENABLED,
                reason
        );

        assertEquals(reason, command.reason());
    }
}