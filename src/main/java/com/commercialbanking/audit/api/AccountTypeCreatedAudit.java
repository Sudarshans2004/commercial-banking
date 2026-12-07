package com.commercialbanking.audit.api;

import java.time.Instant;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Immutable audit event describing a successfully created
 * bank-owned account product.
 *
 * Contains only the permitted product attributes and
 * server-resolved identity information required for auditing.
 *
 * This event must be constructed by a trusted application
 * service after authentication and authorization.
 *
 * Related requirements: FR-002, FR-038 and BR-038.
 */
public record AccountTypeCreatedAudit(

        UUID bankId,
        String actorRef,
        UUID productId,
        UUID correlationId,
        Instant eventAt,
        String reason,
        String productCode,
        String family,
        String displayName,
        boolean interestBearing,
        long version

) {

    private static final Set<String> SUPPORTED_FAMILIES =
            Set.of("DDA", "SAVINGS", "MMDA");

    /**
     * Validates mandatory audit attributes before
     * the event reaches the persistence layer.
     */
    public AccountTypeCreatedAudit {

        Objects.requireNonNull(
                bankId, "Bank ID is required");

        Objects.requireNonNull(
                productId, "Product ID is required");

        Objects.requireNonNull(
                correlationId, "Correlation ID is required");

        Objects.requireNonNull(
                eventAt, "Event timestamp is required");

        validateText(actorRef, 160, "Actor reference");
        validateText(reason, 240, "Audit reason");
        validateText(productCode, 32, "Product code");
        validateText(displayName, 90, "Display name");

        // Restrict the recorded family to known product values.
        if (family == null
                || !SUPPORTED_FAMILIES.contains(family)) {

            throw new IllegalArgumentException(
                    "Invalid audit product family"
            );
        }

        // A successful creation must have a persisted version.
        if (version < 1) {

            throw new IllegalArgumentException(
                    "Invalid persisted product version"
            );
        }
    }

    /**
     * Validates required text against database length limits.
     *
     * Rejects null, blank and null-character-containing values.
     *
     * @param value text to validate
     * @param maxLength maximum permitted character count
     * @param field field description used in safe error messages
     */
    private static void validateText(
            String value,
            int maxLength,
            String field
    ) {

        if (value == null
                || value.isBlank()
                || value.indexOf('\0') >= 0
                || value.codePointCount(
                0, value.length()) > maxLength) {

            throw new IllegalArgumentException(
                    field + " is invalid"
            );
        }
    }
}