package com.commercialbanking.bankingservice.application;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

/**
 * Validated command for initial company service provisioning.
 *
 * FR-008: Bank-controlled provisioning.
 * FR-038: Mandatory audit justification.
 * FR-041: Retry safety.
 *
 * Bank identity, provisioning status, version and epoch
 * are controlled by the server, not by the client.
 */
public record CompanyServiceProvisioningCommand(

        UUID serviceId,

        String reason

) {

    public CompanyServiceProvisioningCommand {

        if (serviceId == null) {
            throw new IllegalArgumentException(
                    "Bank service ID is required"
            );
        }

        /*
         * Preserve the supplied justification for auditing.
         *
         * Reject blank, excessively short, oversized or
         * PostgreSQL-incompatible text before persistence.
         */
        if (reason == null
                || reason.strip().length() < 5
                || reason.length() > 240
                || reason.indexOf('\0') >= 0
                || !StandardCharsets.UTF_8
                .newEncoder()
                .canEncode(reason)) {

            throw new IllegalArgumentException(
                    "Invalid provisioning reason"
            );
        }
    }
}