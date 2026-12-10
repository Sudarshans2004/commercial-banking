
package com.commercialbanking.account.application;

import com.commercialbanking.common.idempotency.CommandDigests;

import java.util.Objects;

/**
 * Canonical request digest for company account link creation.
 *
 * Reuses the shared SHA-256 implementation instead of
 * introducing another hashing mechanism.
 *
 * Related requirements:
 * FR-005, FR-041, BR-041 and AT-005.
 *
 * Architecture: Section 5.5 - Retry safety.
 */
public final class CompanyAccountLinkDigest {

    /*
     * Stable command type and encoding version.
     *
     * Changing the field order or canonical representation
     * requires an explicit compatibility decision.
     */
    private static final String SCHEMA =
            "company-account-link-create:v1";

    private CompanyAccountLinkDigest() {
    }

    /**
     * Generates a deterministic SHA-256 digest from
     * the validated account-link creation command.
     *
     * The company identifier is included because it
     * originates from the URL rather than the JSON body.
     *
     * Canonical field order:
     * 1. Company identifier.
     * 2. Source account identifier.
     * 3. Exact validated business justification.
     *
     * Authentication and tenant scope are handled
     * separately by the shared idempotency service.
     */
    public static byte[] compute(
            CompanyAccountLinkCreateCommand command
    ) {

        Objects.requireNonNull(
                command,
                "Link creation command is required"
        );

        /*
         * Preserve the exact reason used by the business
         * operation and its mandatory success audit.
         *
         * Do not trim, lowercase or otherwise normalize
         * an already validated command.
         */
        return CommandDigests.bodyDigest(

                SCHEMA,

                command.companyId().toString(),

                command.accountId().toString(),

                command.reason()
        );
    }
}
