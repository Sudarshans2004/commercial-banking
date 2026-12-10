
package com.commercialbanking.audit.api;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Immutable audit evidence for successful creation
 * of a company's digital account association.
 *
 * The event must be constructed from the actual
 * persisted CompanyAccountLink after flushing.
 *
 * Creating a digital association does not create
 * or modify the underlying source bank account.
 *
 * Related requirements:
 * FR-005 - Existing account linking.
 * FR-036 - Tenant isolation.
 * FR-038 - Audit integrity.
 *
 * The link, success audit and command receipt
 * must commit in the same business transaction.
 */
public record CompanyAccountLinkCreatedAudit(

        UUID bankId,

        UUID companyId,

        String actorRef,

        UUID linkId,

        UUID accountId,

        UUID correlationId,

        Instant eventAt,

        String reason,

        long version

) {

    /**
     * Validate the immutable audit evidence before
     * it reaches the audit persistence layer.
     */
    public CompanyAccountLinkCreatedAudit {

        Objects.requireNonNull(
                bankId,
                "Bank ID is required"
        );

        Objects.requireNonNull(
                companyId,
                "Company ID is required"
        );

        Objects.requireNonNull(
                linkId,
                "Link ID is required"
        );

        Objects.requireNonNull(
                accountId,
                "Account ID is required"
        );

        Objects.requireNonNull(
                correlationId,
                "Correlation ID is required"
        );

        Objects.requireNonNull(
                eventAt,
                "Audit event time is required"
        );

        /*
         * The actor reference must originate from the
         * authenticated and authorized BankActor.
         *
         * Never accept it directly from the request.
         */
        actorRef = validateText(
                actorRef,
                160,
                "Actor reference"
        );

        /*
         * Preserve the exact validated business reason.
         * Do not trim or replace audit justification.
         */
        reason = validateText(
                reason,
                240,
                "Audit reason"
        );

        if (reason.strip().length() < 5) {

            throw new IllegalArgumentException(
                    "Audit reason is too short"
            );
        }

        /*
         * Newly persisted digital links start at
         * version 1 under the approved database schema.
         *
         * A later lifecycle mutation must use its own
         * audit event rather than a creation event.
         */
        if (version != 1L) {

            throw new IllegalArgumentException(
                    "New account link must have version 1"
            );
        }
    }

    /**
     * The action is controlled by the backend.
     *
     * The caller cannot supply an arbitrary audit action.
     */
    public String action() {

        return "COMPANY_ACCOUNT_LINK.CREATE";
    }

    /**
     * The target is the digital association,
     * not the underlying bank account.
     */
    public String targetType() {

        return "COMPANY_ACCOUNT_LINK";
    }

    /**
     * Every newly created association starts as LINKED.
     */
    public String status() {

        return "LINKED";
    }

    /**
     * Validate text against PostgreSQL storage
     * restrictions and UTF-8 encoding requirements.
     *
     * Internal validation errors must not expose
     * the rejected field values.
     */
    private static String validateText(

            String value,

            int maximumLength,

            String fieldName

    ) {

        if (value == null
            || value.isBlank()
            || value.length() > maximumLength) {

            throw new IllegalArgumentException(
                    "Invalid " + fieldName
            );
        }

        /*
         * PostgreSQL text does not support NUL.
         * Reject malformed Unicode as well.
         */
        if (value.indexOf('\0') >= 0
            || !StandardCharsets.UTF_8
                .newEncoder()
                .canEncode(value)) {

            throw new IllegalArgumentException(
                    "Invalid " + fieldName + " encoding"
            );
        }

        return value;
    }
}
