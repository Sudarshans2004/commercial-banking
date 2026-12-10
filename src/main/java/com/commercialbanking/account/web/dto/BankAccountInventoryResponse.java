package com.commercialbanking.account.web.dto;

import com.commercialbanking.account.application.BankAccountInventoryItem;
import com.commercialbanking.account.domain.AccountTypeFamily;
import com.commercialbanking.account.domain.AccountTypeStatus;
import com.commercialbanking.account.domain.BankAccountPurpose;
import com.commercialbanking.account.domain.BankAccountStatus;

import java.util.UUID;

/**
 * Public API response for an existing source bank account.
 *
 * Requirements:
 * FR-005 - Existing account inventory.
 * FR-006 - Account classification.
 * FR-036 - Tenant isolation.
 *
 * Architecture: A04 and Section 2.4.
 *
 * Only permitted account display information is exposed.
 * Restricted source references and legal customer references
 * must never appear in this response.
 */
public record BankAccountInventoryResponse(

        UUID id,

        UUID accountTypeId,

        String productCode,

        AccountTypeFamily family,

        String productDisplayName,

        boolean interestBearing,

        AccountTypeStatus productStatus,

        String title,

        String lastFour,

        BankAccountPurpose purpose,

        String currency,

        BankAccountStatus status,

        Long version

) {

    /**
     * Converts the safe application-layer projection
     * into the public HTTP response.
     *
     * Explicit field mapping prevents accidental exposure
     * of persistence entities or additional internal fields
     * introduced in future development.
     */
    public static BankAccountInventoryResponse from(
            BankAccountInventoryItem item
    ) {

        return new BankAccountInventoryResponse(
                item.id(),
                item.accountTypeId(),
                item.productCode(),
                item.family(),
                item.productDisplayName(),
                item.interestBearing(),
                item.productStatus(),
                item.title(),
                item.lastFour(),
                item.purpose(),
                item.currency(),
                item.status(),
                item.version()
        );
    }
}
