package com.commercialbanking.bankingservice.web.dto;

import com.commercialbanking.bankingservice.application.BankServiceMaintenanceCommand;
import com.commercialbanking.bankingservice.domain.BankServiceStatus;

import com.fasterxml.jackson.annotation.JsonAnySetter;

/**
 * HTTP request representation for maintaining
 * an existing bank service definition.
 *
 * Requirements: FR-007, FR-037 and FR-038.
 *
 * Bank identity, administrator identity and resource
 * version must be resolved separately by the server.
 */
public record BankServiceMaintenanceRequest(

        String displayName,

        String status,

        String reason

) {

    /**
     * Converts HTTP input into validated business intent.
     *
     * Reuses the existing maintenance command rather
     * than duplicating business validation rules.
     */
    public BankServiceMaintenanceCommand toCommand() {

        BankServiceStatus requestedStatus = null;

        // A missing status means that the existing
        // lifecycle status should remain unchanged.
        if (status != null) {

            try {

                requestedStatus =
                        BankServiceStatus.valueOf(status);

            } catch (IllegalArgumentException exception) {

                throw new IllegalArgumentException(
                        "Unsupported bank service status"
                );
            }
        }

        // The application command validates the display
        // name, audit reason and requested maintenance fields.
        return new BankServiceMaintenanceCommand(
                displayName,
                requestedStatus,
                reason
        );
    }

    /**
     * Reject attributes outside the maintenance contract.
     *
     * Prevent attempts to modify immutable service
     * attributes or supply untrusted security context.
     */
    @JsonAnySetter
    public void rejectUnknownField(
            String fieldName,
            Object ignoredValue
    ) {

        throw new IllegalArgumentException(
                "Unsupported service maintenance field"
        );
    }
}