package com.commercialbanking.bankingservice.application;

import com.commercialbanking.bankingservice.domain.BankServiceCode;
import com.commercialbanking.bankingservice.domain.BankServiceScope;
import com.commercialbanking.bankingservice.domain.policy.ServiceActionPolicy;
import com.commercialbanking.common.idempotency.CommandDigests;

import java.util.ArrayList;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * Validated and canonical application command for creating
 * a bank-owned non-payment service definition.
 *
 * Requirements:
 * FR-007 - Non-payment service catalog.
 * BR-007 - Approved service/action combinations.
 * FR-038 - Audit integrity.
 * FR-041 - Retry safety.
 *
 * Contains only the requested business operation.
 * Bank identity and administrator authority must be
 * resolved from the authenticated server-side context.
 */
public record BankServiceCreateCommand(

        BankServiceCode serviceCode,

        String displayName,

        BankServiceScope scope,

        List<String> permissions,

        String reason

) {

    private static final int MAX_DISPLAY_NAME_LENGTH = 90;

    private static final int MIN_REASON_LENGTH = 5;

    private static final int MAX_REASON_LENGTH = 240;

    /**
     * Identifies the canonical service creation digest format.
     *
     * Existing receipts must remain compatible with this
     * format throughout their permitted replay window.
     */
    private static final String DIGEST_SCHEMA =
            "bank-service.create.v1";
    /**
     * Validates and normalizes the command before it can
     * participate in service creation or digest generation.
     */
    public BankServiceCreateCommand {

        if (serviceCode == null) {

            throw new IllegalArgumentException(
                    "Service code is required"
            );
        }

        if (scope == null) {

            throw new IllegalArgumentException(
                    "Service scope is required"
            );
        }

        // Apply the same display-name normalization
        // used by the existing BankService domain factory.
        displayName = validateText(
                displayName,
                MAX_DISPLAY_NAME_LENGTH,
                "Service display name"
        ).strip();

        // Preserve the supplied audit justification.
        // Validate its meaningful length after removing
        // leading and trailing whitespace.
        reason = validateText(
                reason,
                MAX_REASON_LENGTH,
                "Reason"
        );

        if (reason.strip().length() < MIN_REASON_LENGTH) {

            throw new IllegalArgumentException(
                    "Reason must contain at least 5 characters"
            );
        }

        // Reuse the centralized P6.2 action policy.
        //
        // Reject unsupported services, incorrect scopes,
        // incompatible permissions and duplicate actions.
        //
        // The current proposed launch policy requires
        // the complete approved action set.
        ServiceActionPolicy.validateActionSet(
                serviceCode,
                scope,
                permissions
        );

        // Permission order does not change business intent.
        //
        // Canonical sorting prepares the command for
        // deterministic idempotency digest generation.
        //
        // Stream.toList() returns an unmodifiable list.
        permissions = permissions.stream()
                .sorted()
                .toList();
    }

    /**
     * Validates required text before normalization.
     *
     * PostgreSQL text values must not contain NUL
     * characters or malformed UTF-8 input.
     */
    /**
     * Generates a deterministic SHA-256 digest from
     * the validated and normalized creation command.
     *
     * FR-041 / BR-041:
     * Identical business commands must produce identical
     * digests regardless of the original permission ordering.
     *
     * Changing any meaningful business field must change
     * the canonical command representation.
     *
     * Bank and actor identities are bound separately
     * through the existing CommandScope.
     */
    public byte[] bodyDigest() {

        List<String> fields = new ArrayList<>();

        // Stable field ordering is part of the digest format.
        fields.add(serviceCode.name());

        fields.add(displayName);

        fields.add(scope.name());

        // Preserve the permission collection boundary.
        fields.add(Integer.toString(permissions.size()));

        // Permissions are already sorted and immutable
        // because of the canonical command constructor.
        fields.addAll(permissions);

        // Changing the submitted audit justification
        // represents a different administrative command.
        fields.add(reason);

        // Reuse the shared length-prefixed SHA-256 utility.
        // Do not introduce another hashing implementation.
        return CommandDigests.bodyDigest(
                DIGEST_SCHEMA,
                fields.toArray(String[]::new)
        );
    }

    private static String validateText(
            String value,
            int maxLength,
            String fieldName
    ) {

        if (value == null
                || value.isBlank()
                || value.length() > maxLength
                || value.indexOf('\0') >= 0
                || !StandardCharsets.UTF_8
                .newEncoder()
                .canEncode(value)) {

            throw new IllegalArgumentException(
                    fieldName + " is invalid"
            );
        }

        return value;
    }
}