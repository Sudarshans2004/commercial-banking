package com.commercialbanking.audit.api;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Immutable audit evidence for successful creation
 * of a bank-owned service definition.
 *
 * Requirements: FR-007, FR-038 and BR-038.
 *
 * Constructed by a trusted application service
 * after authorization and successful persistence.
 *
 * Contains only explicitly permitted audit attributes.
 */
public record BankServiceCreatedAudit(

        UUID bankId,
        String actorRef,
        UUID serviceId,
        UUID correlationId,
        Instant eventAt,
        String reason,
        String serviceCode,
        String displayName,
        String scope,
        List<String> permissions,
        long version,
        long epoch

) {

    public BankServiceCreatedAudit {

        Objects.requireNonNull(
                bankId, "Bank ID is required"
        );

        Objects.requireNonNull(
                serviceId, "Service ID is required"
        );

        Objects.requireNonNull(
                correlationId, "Correlation ID is required"
        );

        Objects.requireNonNull(
                eventAt, "Event timestamp is required"
        );

        validateText(actorRef, 160, "Actor reference");

        validateText(reason, 240, "Audit reason");

        validateText(serviceCode, 32, "Service code");

        validateText(displayName, 90, "Display name");

        validateText(scope, 10, "Service scope");

        if (reason.strip().length() < 5) {

            throw new IllegalArgumentException(
                    "Invalid audit reason"
            );
        }

        // Validate the structural format without importing
        // another module's domain entities or policies.
        if (!serviceCode.matches("[A-Z]+")) {

            throw new IllegalArgumentException(
                    "Invalid audit service code"
            );
        }

        // Release 1.0 catalog creation is account-scoped.
        if (!"ACCOUNT".equals(scope)) {

            throw new IllegalArgumentException(
                    "Invalid audit service scope"
            );
        }

        if (permissions == null || permissions.isEmpty()) {

            throw new IllegalArgumentException(
                    "Audit permissions are required"
            );
        }

        var uniquePermissions = new HashSet<String>();

        for (String permission : permissions) {

            validateText(
                    permission,
                    64,
                    "Audit permission"
            );

            // Protect the structured audit representation.
            // Reject commas, wildcards and foreign service codes.
            if (!permission.matches("[A-Z]+\\.[A-Z]+")
                    || !permission.startsWith(serviceCode + ".")) {

                throw new IllegalArgumentException(
                        "Invalid audit permission"
                );
            }

            if (!uniquePermissions.add(permission)) {

                throw new IllegalArgumentException(
                        "Duplicate audit permission"
                );
            }
        }

        // Creation must represent the initial persisted state.
        if (version != 1L || epoch != 1L) {

            throw new IllegalArgumentException(
                    "Invalid service creation generation"
            );
        }

        // Preserve immutable, deterministic audit evidence.
        permissions = uniquePermissions.stream()
                .sorted()
                .toList();
    }

    /**
     * Reject text values unsuitable for PostgreSQL storage.
     */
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