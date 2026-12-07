package com.commercialbanking.account.web.dto;

import com.commercialbanking.account.domain.AccountType;
import com.commercialbanking.account.domain.AccountTypeFamily;
import com.commercialbanking.account.domain.AccountTypeStatus;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Response DTO representing permitted account product
 * information returned to an authorized Bank Admin.
 *
 * Separates the external API representation from
 * the internal JPA entity.
 *
 * Internal actor references and bank ownership details
 * are not exposed unnecessarily.
 *
 * Related requirements: FR-002 and BR-002.
 */
public record AccountTypeResponse(

        UUID id,
        String productCode,
        AccountTypeFamily family,
        String displayName,
        boolean interestBearing,
        AccountTypeStatus status,
        Instant createdAt,
        Instant updatedAt,
        long version

) {

    /**
     * Maps a persisted AccountType entity to its
     * external response representation.
     *
     * Must be invoked only after the application service
     * has established authorization and bank scope.
     *
     * For mutations, flush persistence changes before mapping
     * so that the returned version reflects the saved entity.
     *
     * @param accountType authorized and persisted product
     * @return account product response DTO
     */
    public static AccountTypeResponse from(AccountType accountType) {

        Objects.requireNonNull(
                accountType, "Account type is required");

        // A newly constructed entity has no persisted version.
        Long version = accountType.getVersion();

        if (version == null || version < 1) {
            throw new IllegalStateException(
                    "Account product must be persisted before response mapping"
            );
        }

        // Expose only the permitted product information.
        return new AccountTypeResponse(
                accountType.getId(),
                accountType.getProductCode(),
                accountType.getFamily(),
                accountType.getDisplayName(),
                accountType.isInterestBearing(),
                accountType.getStatus(),
                accountType.getCreatedAt(),
                accountType.getUpdatedAt(),
                version
        );
    }
}