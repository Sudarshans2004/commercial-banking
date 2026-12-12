package com.commercialbanking.bankingservice.application;

import com.commercialbanking.bankingservice.domain.BankServiceStatus;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Verifies validated and normalized service
 * maintenance commands.
 */
class BankServiceMaintenanceCommandTest {

    private static final String REASON =
            "Approved service maintenance";

    @Test
    void shouldAcceptRenameCommand() {

        var command = new BankServiceMaintenanceCommand(
                "Monthly Statements",
                null,
                REASON
        );

        assertEquals(
                "Monthly Statements",
                command.displayName()
        );

        assertNull(command.status());

        assertEquals(REASON, command.reason());
    }

    @Test
    void shouldAcceptRetirementCommand() {

        var command = new BankServiceMaintenanceCommand(
                null,
                BankServiceStatus.RETIRED,
                REASON
        );

        assertNull(command.displayName());

        assertEquals(
                BankServiceStatus.RETIRED,
                command.status()
        );
    }

    @Test
    void shouldAcceptCombinedRenameAndRetirement() {

        var command = new BankServiceMaintenanceCommand(
                "Legacy Statements",
                BankServiceStatus.RETIRED,
                REASON
        );

        assertEquals(
                "Legacy Statements",
                command.displayName()
        );

        assertEquals(
                BankServiceStatus.RETIRED,
                command.status()
        );
    }

    @Test
    void shouldNormalizeDisplayName() {

        var command = new BankServiceMaintenanceCommand(
                "  Monthly Statements  ",
                null,
                REASON
        );

        assertEquals(
                "Monthly Statements",
                command.displayName()
        );
    }

    @Test
    void shouldPreserveAuditReason() {

        String reason =
                "  Approved maintenance  ";

        var command = new BankServiceMaintenanceCommand(
                "Monthly Statements",
                null,
                reason
        );

        assertEquals(reason, command.reason());
    }

    @Test
    void shouldRejectMissingMaintenanceFields() {

        assertThrows(
                IllegalArgumentException.class,
                () -> new BankServiceMaintenanceCommand(
                        null,
                        null,
                        REASON
                )
        );
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "",
            " ",
            "Invalid\0Name",
            "Invalid\uD800"
    })
    void shouldRejectInvalidDisplayName(String name) {

        assertThrows(
                IllegalArgumentException.class,
                () -> new BankServiceMaintenanceCommand(
                        name,
                        null,
                        REASON
                )
        );
    }

    @Test
    void shouldRejectOversizedDisplayName() {

        assertThrows(
                IllegalArgumentException.class,
                () -> new BankServiceMaintenanceCommand(
                        "A".repeat(91),
                        null,
                        REASON
                )
        );
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "",
            " ",
            "abc",
            "  abc  "
    })
    void shouldRejectInvalidReason(String reason) {

        assertThrows(
                IllegalArgumentException.class,
                () -> new BankServiceMaintenanceCommand(
                        null,
                        BankServiceStatus.RETIRED,
                        reason
                )
        );
    }

    @Test
    void shouldRejectMissingReason() {

        assertThrows(
                IllegalArgumentException.class,
                () -> new BankServiceMaintenanceCommand(
                        null,
                        BankServiceStatus.RETIRED,
                        null
                )
        );
    }

    @Test
    void shouldRejectOversizedReason() {

        assertThrows(
                IllegalArgumentException.class,
                () -> new BankServiceMaintenanceCommand(
                        null,
                        BankServiceStatus.RETIRED,
                        "R".repeat(241)
                )
        );
    }

    @Test
    void shouldAcceptMaximumSupportedTextLengths() {

        var command = new BankServiceMaintenanceCommand(
                "A".repeat(90),
                null,
                "R".repeat(240)
        );

        assertEquals(
                90,
                command.displayName().length()
        );

        assertEquals(
                240,
                command.reason().length()
        );
    }
}