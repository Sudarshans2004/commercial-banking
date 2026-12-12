package com.commercialbanking.audit.api;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Immutable audit evidence for successful company
 * service provisioning.
 *
 * FR-008: Company provisioning.
 * FR-036: Bank and company isolation.
 * FR-038: Transactional audit integrity.
 *
 * Constructed by a trusted application service after
 * authorization and successful persistence.
 *
 * No JPA entities cross the audit module boundary.
 */
public record CompanyServiceCreatedAudit(

        UUID bankId,

        UUID companyId,

        String actorRef,

        UUID companyServiceId,

        UUID serviceId,

        UUID correlationId,

        Instant eventAt,

        String reason,

        String status,

        long version,

        long epoch

) {

    public CompanyServiceCreatedAudit {

        Objects.requireNonNull(
                bankId, "Bank ID is required"
        );

        Objects.requireNonNull(
                companyId, "Company ID is required"
        );

        Objects.requireNonNull(
                companyServiceId,
                "Company service ID is required"
        );

        Objects.requireNonNull(
                serviceId, "Bank service ID is required"
        );

        Objects.requireNonNull(
                correlationId,
                "Correlation ID is required"
        );

        Objects.requireNonNull(
                eventAt, "Event timestamp is required"
        );

        validateText(
                actorRef,
                160,
                "Actor reference"
        );

        validateText(
                reason,
                240,
                "Audit reason"
        );

        if (reason.strip().length() < 5) {

            throw new IllegalArgumentException(
                    "Invalid audit reason"
            );
        }

        /*
         * Initial provisioning must always establish
         * an ENABLED association.
         *
         * Suspension and restoration require separate
         * audit events describing their transitions.
         */
        if (!"ENABLED".equals(status)) {

            throw new IllegalArgumentException(
                    "Invalid initial provisioning status"
            );
        }

        /*
         * Initial optimistic version and review
         * generation must both equal one.
         */
        if (version != 1L || epoch != 1L) {

            throw new IllegalArgumentException(
                    "Invalid initial provisioning generation"
            );
        }
    }

    private static void validateText(
            String value,
            int maxLength,
            String field
    ) {

        if (value == null
                || value.isBlank()
                || value.length() > maxLength
                || value.indexOf('\0') >= 0
                || !StandardCharsets.UTF_8
                .newEncoder()
                .canEncode(value)) {

            throw new IllegalArgumentException(
                    field + " is invalid"
            );
        }
    }
}