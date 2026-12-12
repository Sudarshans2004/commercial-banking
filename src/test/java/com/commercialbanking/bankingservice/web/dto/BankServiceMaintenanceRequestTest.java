package com.commercialbanking.bankingservice.web.dto;

import com.commercialbanking.bankingservice.domain.BankServiceStatus;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Verifies HTTP request conversion into validated
 * bank service maintenance business commands.
 *
 * Actual JSON deserialization and HTTP error mapping
 * are verified separately using MockMvc.
 */
class BankServiceMaintenanceRequestTest {

    private static final String REASON =
            "Approved service maintenance";

    /**
     * Metadata maintenance does not require
     * a lifecycle status change.
     */
    @Test
    void shouldConvertRenameRequest() {

        var request = new BankServiceMaintenanceRequest(
                "Monthly Statements",
                null,
                REASON
        );

        var command = request.toCommand();

        assertEquals(
                "Monthly Statements",
                command.displayName()
        );

        assertNull(command.status());

        assertEquals(REASON, command.reason());
    }

    /**
     * Retirement does not require a display name change.
     */
    @Test
    void shouldConvertRetirementRequest() {

        var request = new BankServiceMaintenanceRequest(
                null,
                "RETIRED",
                REASON
        );

        var command = request.toCommand();

        assertNull(command.displayName());

        assertEquals(
                BankServiceStatus.RETIRED,
                command.status()
        );

        assertEquals(REASON, command.reason());
    }

    @Test
    void shouldConvertCombinedMaintenanceRequest() {

        var request = new BankServiceMaintenanceRequest(
                "Legacy Statements",
                "RETIRED",
                REASON
        );

        var command = request.toCommand();

        assertEquals(
                "Legacy Statements",
                command.displayName()
        );

        assertEquals(
                BankServiceStatus.RETIRED,
                command.status()
        );
    }

    /**
     * ACTIVE is a valid enum value.
     * Whether it represents a permitted lifecycle
     * transition is determined by the domain policy.
     */
    @Test
    void shouldConvertActiveStatus() {

        var request = new BankServiceMaintenanceRequest(
                "Monthly Statements",
                "ACTIVE",
                REASON
        );

        assertEquals(
                BankServiceStatus.ACTIVE,
                request.toCommand().status()
        );
    }

    /**
     * Reuses the existing maintenance command's
     * display name normalization.
     */
    @Test
    void shouldNormalizeDisplayName() {

        var request = new BankServiceMaintenanceRequest(
                "  Monthly Statements  ",
                null,
                REASON
        );

        assertEquals(
                "Monthly Statements",
                request.toCommand().displayName()
        );
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "",
            " ",
            "SUSPENDED",
            "DELETED",
            "retired",
            " RETIRED "
    })
    void shouldRejectUnsupportedStatus(String status) {

        var request = new BankServiceMaintenanceRequest(
                null,
                status,
                REASON
        );

        assertThrows(
                IllegalArgumentException.class,
                request::toCommand
        );
    }

    @Test
    void shouldRejectMissingMaintenanceFields() {

        var request = new BankServiceMaintenanceRequest(
                null,
                null,
                REASON
        );

        assertThrows(
                IllegalArgumentException.class,
                request::toCommand
        );
    }

    @Test
    void shouldRejectMissingReason() {

        var request = new BankServiceMaintenanceRequest(
                null,
                "RETIRED",
                null
        );

        assertThrows(
                IllegalArgumentException.class,
                request::toCommand
        );
    }

    @Test
    void shouldRejectInvalidReason() {

        var request = new BankServiceMaintenanceRequest(
                "Monthly Statements",
                null,
                "abc"
        );

        assertThrows(
                IllegalArgumentException.class,
                request::toCommand
        );
    }

    @Test
    void shouldRejectOversizedDisplayName() {

        var request = new BankServiceMaintenanceRequest(
                "A".repeat(91),
                null,
                REASON
        );

        assertThrows(
                IllegalArgumentException.class,
                request::toCommand
        );
    }

    /**
     * The request must not accept immutable resource
     * fields or client-supplied authority information.
     */
    @ParameterizedTest
    @ValueSource(strings = {
            "id",
            "bankId",
            "serviceCode",
            "scope",
            "permissions",
            "version",
            "epoch",
            "createdBy"
    })
    void shouldRejectProtectedField(String fieldName) {

        var request = new BankServiceMaintenanceRequest(
                "Monthly Statements",
                null,
                REASON
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> request.rejectUnknownField(
                        fieldName,
                        "untrusted-value"
                )
        );
    }
}