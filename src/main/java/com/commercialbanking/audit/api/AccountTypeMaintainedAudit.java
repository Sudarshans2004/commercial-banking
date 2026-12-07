package com.commercialbanking.audit.api;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Immutable audit event for account product maintenance.
 *
 * Records the previous and resulting product metadata
 * without retaining sensitive banking information.
 *
 * Related requirements: FR-002, FR-038 and BR-038.
 */
public record AccountTypeMaintainedAudit(

        UUID bankId,
        String actorRef,
        UUID productId,
        UUID correlationId,
        Instant eventAt,
        String reason,
        ProductState before,
        ProductState after

) {

    /**
     * Validates the audit event before persistence.
     */
    public AccountTypeMaintainedAudit {

        Objects.requireNonNull(bankId, "Bank ID is required");

        Objects.requireNonNull(productId, "Product ID is required");

        Objects.requireNonNull(
                correlationId,
                "Correlation ID is required"
        );

        Objects.requireNonNull(eventAt, "Event time is required");

        Objects.requireNonNull(before, "Previous state is required");

        Objects.requireNonNull(after, "Resulting state is required");

        actorRef = validateText(actorRef, 160, "Actor reference");

        reason = validateText(reason, 240, "Audit reason");

        // One successful product mutation must advance
        // the persisted optimistic-lock version.
        if (after.version() - before.version() != 1) {

            throw new IllegalArgumentException(
                    "Invalid product version transition"
            );
        }

        // Maintenance events represent actual state changes.
        if (before.displayName().equals(after.displayName())
                && before.status().equals(after.status())) {

            throw new IllegalArgumentException(
                    "Product maintenance requires a state change"
            );
        }

        // Retirement must not be reversed through maintenance.
        if ("RETIRED".equals(before.status())
                && "ACTIVE".equals(after.status())) {

            throw new IllegalArgumentException(
                    "Invalid product status transition"
            );
        }
    }

    /**
     * Determines the allowlisted audit action from the
     * actual product state transition.
     *
     * @return product retirement or metadata update action
     */
    public String action() {

        if ("ACTIVE".equals(before.status())
                && "RETIRED".equals(after.status())) {

            return "ACCOUNT_TYPE.RETIRE";
        }

        return "ACCOUNT_TYPE.UPDATE";
    }

    /**
     * Immutable snapshot of the maintainable product
     * attributes and their persisted version.
     *
     * Prevents subsequent entity mutations from changing
     * the previously captured audit state.
     */
    public record ProductState(

            String displayName,
            String status,
            long version

    ) {

        /**
         * Validates the permitted audit snapshot fields.
         */
        public ProductState {

            displayName = validateText(
                    displayName,
                    90,
                    "Product display name"
            );

            if (!"ACTIVE".equals(status)
                    && !"RETIRED".equals(status)) {

                throw new IllegalArgumentException(
                        "Invalid product status"
                );
            }

            if (version < 1) {

                throw new IllegalArgumentException(
                        "Invalid product version"
                );
            }
        }
    }

    /**
     * Validates required audit text against storage limits
     * and PostgreSQL-compatible character encoding.
     */
    private static String validateText(
            String value,
            int maxLength,
            String field
    ) {

        if (value == null
                || value.isBlank()
                || value.indexOf('\0') >= 0
                || value.codePointCount(
                0, value.length()
        ) > maxLength
                || !StandardCharsets.UTF_8
                .newEncoder().canEncode(value)) {

            throw new IllegalArgumentException(
                    field + " is invalid"
            );
        }

        return value;
    }
}