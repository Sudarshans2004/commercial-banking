package com.commercialbanking.bankingservice.application;

import java.nio.charset.StandardCharsets;

/**
 * Validated business command for changing product-service
 * compatibility.
 *
 * Bank ownership, administrator identity and resource
 * versions are established separately.
 */
public record ProductServiceCompatibilityCommand(

        boolean supported,

        String reason

) {

    public ProductServiceCompatibilityCommand {

        // Every privileged compatibility decision requires
        // a valid justification for audit evidence.
        if (reason == null
                || reason.strip().length() < 5
                || reason.length() > 240
                || reason.indexOf('\0') >= 0
                || !StandardCharsets.UTF_8
                .newEncoder()
                .canEncode(reason)) {

            throw new IllegalArgumentException(
                    "Valid compatibility reason is required"
            );
        }

        // Preserve the exact validated reason.
    }
}