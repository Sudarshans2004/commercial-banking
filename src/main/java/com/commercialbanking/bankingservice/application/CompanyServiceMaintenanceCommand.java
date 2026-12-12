package com.commercialbanking.bankingservice.application;

import com.commercialbanking.bankingservice.domain.CompanyServiceStatus;

import java.nio.charset.StandardCharsets;

/**
 * Validated company service lifecycle maintenance command.
 *
 * FR-027: Service withdrawal.
 * FR-028: Selective restoration.
 * FR-038: Mandatory audit justification.
 *
 * The client cannot modify tenant identity, service identity,
 * version or epoch through the request body.
 */
public record CompanyServiceMaintenanceCommand(

        CompanyServiceStatus status,

        String reason

) {

    public CompanyServiceMaintenanceCommand {

        if (status == null) {

            throw new IllegalArgumentException(
                    "Target provisioning status is required"
            );
        }

        /*
         * Preserve the administrative justification.
         *
         * Reject malformed text before persistence
         * and audit record construction.
         */
        if (reason == null
                || reason.strip().length() < 5
                || reason.length() > 240
                || reason.indexOf('\0') >= 0
                || !StandardCharsets.UTF_8
                .newEncoder()
                .canEncode(reason)) {

            throw new IllegalArgumentException(
                    "Invalid company service maintenance reason"
            );
        }
    }
}