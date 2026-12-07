package com.commercialbanking.account.application;

import com.commercialbanking.account.domain.AccountTypeFamily;
import com.commercialbanking.account.web.dto.AccountTypeCreateRequest;
import com.commercialbanking.common.idempotency.CommandDigests;

import java.nio.charset.StandardCharsets;
import java.util.Objects;

/**
 * Canonical application command for creating a bank-owned
 * account product.
 *
 * Normalizes incoming business fields consistently before
 * digest generation and eventual domain entity creation.
 *
 * Contains no client-supplied authorization identifiers.
 *
 * Related requirements: FR-002, BR-002 and FR-041.
 */
record AccountTypeCreateCommand(

        String productCode,
        AccountTypeFamily family,
        String displayName,
        boolean interestBearing,
        String reason

) {

    private static final String DIGEST_SCHEMA =
            "account-type.create.v1";

    /**
     * Validates and normalizes all command attributes.
     *
     * Product code and display-name normalization must match
     * the AccountType domain factory.
     */
    AccountTypeCreateCommand {

        productCode = validateText(
                productCode, 32, "Product code"
        ).strip();

        family = Objects.requireNonNull(
                family, "Product family is required"
        );

        displayName = validateText(
                displayName, 90, "Display name"
        ).strip();

        // Preserve the exact validated audit justification.
        reason = validateText(
                reason, 240, "Reason"
        );
    }

    /**
     * Converts an incoming request DTO into a canonical
     * application command.
     *
     * @param request validated account product creation request
     * @return canonical application command
     */
    static AccountTypeCreateCommand from(
            AccountTypeCreateRequest request
    ) {

        Objects.requireNonNull(
                request, "Product request is required"
        );

        Boolean interestBearing = Objects.requireNonNull(
                request.interestBearing(),
                "Interest-bearing attribute is required"
        );

        return new AccountTypeCreateCommand(
                request.productCode(),
                request.family(),
                request.displayName(),
                interestBearing,
                request.reason()
        );
    }

    /**
     * Generates the canonical request-body digest.
     *
     * Field order is part of the digest format and must not
     * change without a compatible versioning strategy.
     *
     * @return 32-byte canonical command digest
     */
    byte[] bodyDigest() {

        return CommandDigests.bodyDigest(
                DIGEST_SCHEMA,
                productCode,
                family.name(),
                displayName,
                Boolean.toString(interestBearing),
                reason
        );
    }

    /**
     * Validates required command text before normalization.
     *
     * Uses the request DTO's character-length convention
     * and rejects values unsuitable for PostgreSQL text.
     *
     * @param value supplied text
     * @param maxLength maximum permitted string length
     * @param field safe field description
     * @return validated text
     */
    private static String validateText(
            String value,
            int maxLength,
            String field
    ) {

        if (value == null
                || value.isBlank()
                || value.length() > maxLength
                || value.indexOf('\0') >= 0
                || !StandardCharsets.UTF_8
                .newEncoder().canEncode(value)) {

            throw new InvalidAccountTypeCommandException(
                    "Display name is required"
            );
        }

        return value;
    }
}