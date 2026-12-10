package com.commercialbanking.account.application;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

/**
 * Validated command for permanent digital link withdrawal.
 *
 * FR-026, FR-036 and FR-037.
 *
 * The expected version belongs to the digital link,
 * not the underlying source bank account.
 */
public record CompanyAccountLinkEndCommand(
        UUID companyId,
        UUID linkId,
        long expectedVersion,
        String reason
) {

    public CompanyAccountLinkEndCommand {

        if (companyId == null) {
            throw invalid("Company identifier is required");
        }

        if (linkId == null) {
            throw invalid("Account link identifier is required");
        }

        // The version originates from the If-Match header.
        if (expectedVersion < 1) {
            throw invalid("Expected version must be positive");
        }

        // Preserve the exact validated business justification.
        if (reason == null
            || reason.strip().length() < 5
            || reason.length() > 240) {

            throw invalid(
                    "Reason must contain between 5 and 240 characters"
            );
        }

        // Reject unsupported PostgreSQL text and malformed Unicode.
        if (reason.indexOf('\0') >= 0
            || !StandardCharsets.UTF_8
                .newEncoder()
                .canEncode(reason)) {

            throw invalid("Reason contains unsupported characters");
        }
    }

    private static InvalidCompanyAccountLinkCommandException
    invalid(String message) {

        return new InvalidCompanyAccountLinkCommandException(
                message
        );
    }
}