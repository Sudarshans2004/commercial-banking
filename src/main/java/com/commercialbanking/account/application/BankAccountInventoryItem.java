package com.commercialbanking.account.application;

import com.commercialbanking.account.domain.AccountTypeFamily;
import com.commercialbanking.account.domain.AccountTypeStatus;
import com.commercialbanking.account.domain.BankAccountPurpose;
import com.commercialbanking.account.domain.BankAccountStatus;

import java.util.UUID;

/**
 * Safe read projection for the Bank Admin account inventory.
 *
 * Requirements:
 * FR-005 - Existing source account linking.
 * FR-006 - Account classification.
 * FR-036 - Tenant isolation.
 *
 * Contains only the information required to inspect
 * and select existing source accounts.
 *
 * Restricted source account references and legal customer
 * references are deliberately excluded.
 *
 * This is an internal application read model.
 * The web layer will define the final API response DTO.
 */
public record BankAccountInventoryItem(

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
}