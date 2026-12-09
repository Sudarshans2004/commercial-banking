
package com.commercialbanking.account.application;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

/**
 * Validated application command for linking an existing
 * source bank account to a registered company.
 *
 * Related requirements:
 *
 * FR-005 - Existing account linking.
 * FR-036 - Tenant isolation.
 * FR-037 - Concurrent updates.
 * FR-038 - Audit integrity.
 *
 * Architecture:
 * A04 and Section 4.2.
 *
 * This command contains only client-controlled
 * resource identifiers and business justification.
 *
 * Bank scope, administrator identity, account ownership,
 * company eligibility and initial link status must be
 * independently established by the backend.
 */
public record CompanyAccountLinkCreateCommand(

        UUID companyId,

        UUID accountId,

        String reason

) {

    private static final int MIN_REASON_LENGTH = 5;

    private static final int MAX_REASON_LENGTH = 240;

    /**
     * Validate command input before authorization,
     * persistence or domain mutation is attempted.
     *
     * Valid identifiers do not establish resource
     * existence, ownership or authorization.
     */
    public CompanyAccountLinkCreateCommand {

        if (companyId == null) {

            throw invalid(
                    "Company identifier is required"
            );
        }

        if (accountId == null) {

            throw invalid(
                    "Source account identifier is required"
            );
        }

        validateReason(reason);
    }

    /**
     * Require a meaningful business justification
     * consistent with the existing CompanyAccountLink
     * domain and database constraints.
     *
     * Preserve the original validated reason for
     * audit consistency and command receipt processing.
     */
    private static void validateReason(String reason) {

        if (reason == null
                || reason.strip().length() < MIN_REASON_LENGTH
                || reason.length() > MAX_REASON_LENGTH) {

            throw invalid(
                    "Reason must contain between 5 and 240 characters"
            );
        }

        /*
         * PostgreSQL text values cannot contain NUL.
         *
         * Reject unsupported characters at the command
         * boundary instead of allowing a database failure.
         */
        if (reason.indexOf('\0') >= 0) {

            throw invalid(
                    "Reason contains unsupported characters"
            );
        }

        /*
         * Reject malformed Unicode, such as an unpaired
         * surrogate, before UTF-8 encoding.
         *
         * This prevents silent character replacement
         * during audit storage or digest generation.
         */
        if (!StandardCharsets.UTF_8
                .newEncoder()
                .canEncode(reason)) {

            throw invalid(
                    "Reason contains unsupported characters"
            );
        }
    }

    private static InvalidCompanyAccountLinkCommandException
    invalid(String message) {

        return new InvalidCompanyAccountLinkCommandException(
                message
        );
    }
}
