package com.commercialbanking.bankingservice.application;

import com.commercialbanking.bankingservice.domain.BankServiceStatus;

import java.nio.charset.StandardCharsets;

/**
 * Validated business intent for maintaining an existing
 * bank-owned service definition.
 *
 * Requirements: FR-007, FR-037 and FR-038.
 *
 * Service identity, bank ownership and administrator
 * identity are resolved separately by the server.
 */
public record BankServiceMaintenanceCommand(

        String displayName,

        BankServiceStatus status,

        String reason

) {

    private static final int MAX_DISPLAY_NAME_LENGTH = 90;

    private static final int MIN_REASON_LENGTH = 5;

    private static final int MAX_REASON_LENGTH = 240;

    public BankServiceMaintenanceCommand {

        // PATCH must request at least one maintainable
        // field. A reason alone is not a business change.
        if (displayName == null && status == null) {

            throw new IllegalArgumentException(
                    "At least one maintenance field is required"
            );
        }

        // A null display name means the existing
        // display name must remain unchanged.
        if (displayName != null) {

            displayName = validateText(
                    displayName,
                    MAX_DISPLAY_NAME_LENGTH,
                    "Service display name"
            ).strip();
        }

        // Preserve the exact validated audit justification.
        reason = validateText(
                reason,
                MAX_REASON_LENGTH,
                "Maintenance reason"
        );

        if (reason.strip().length() < MIN_REASON_LENGTH) {

            throw new IllegalArgumentException(
                    "Maintenance reason must contain "
                            + "at least 5 characters"
            );
        }
    }

    /**
     * Reject invalid text before it reaches PostgreSQL
     * or the transactional audit infrastructure.
     */
    private static String validateText(
            String value,
            int maxLength,
            String fieldName
    ) {

        if (value == null
                || value.isBlank()
                || value.length() > maxLength
                || value.indexOf('\0') >= 0
                || !StandardCharsets.UTF_8
                .newEncoder()
                .canEncode(value)) {

            throw new IllegalArgumentException(
                    fieldName + " is invalid"
            );
        }

        return value;
    }
}