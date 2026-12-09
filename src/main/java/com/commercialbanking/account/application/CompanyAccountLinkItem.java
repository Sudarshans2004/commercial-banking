package com.commercialbanking.account.application;

import com.commercialbanking.account.domain.BankAccountPurpose;
import com.commercialbanking.account.domain.BankAccountStatus;
import com.commercialbanking.account.domain.CompanyAccountLinkStatus;

import java.time.Instant;
import java.util.UUID;

/**
 * Immutable read projection for a company's digital
 * account associations.
 *
 * Separates digital link status from source account
 * lifecycle status.
 *
 * Deliberately excludes sensitive source account
 * identifiers, legal customer references, administrator
 * identity references and internal audit reasons.
 *
 * Related requirements:
 * FR-005, FR-006, FR-026 and FR-036.
 *
 * Architecture: A04.
 */
public record CompanyAccountLinkItem(

        UUID id,

        UUID companyId,

        UUID accountId,

        UUID accountTypeId,

        String title,

        String lastFour,

        BankAccountPurpose purpose,

        String currency,

        BankAccountStatus accountStatus,

        CompanyAccountLinkStatus linkStatus,

        Instant createdAt,

        Instant endedAt,

        Long version

) {
}