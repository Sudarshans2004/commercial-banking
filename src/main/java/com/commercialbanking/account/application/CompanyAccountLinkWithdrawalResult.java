package com.commercialbanking.account.application;

import com.commercialbanking.account.domain.CompanyAccountLink;
import com.commercialbanking.account.domain.CompanyAccountLinkStatus;

import java.time.Instant;
import java.util.UUID;

/**
 * Safe application result for successful link withdrawal.
 *
 * Excludes customer references, administrator identity
 * and internal audit justification.
 */
public record CompanyAccountLinkWithdrawalResult(
        UUID id,
        UUID companyId,
        UUID accountId,
        CompanyAccountLinkStatus status,
        Instant endedAt,
        long version
) {

    public static CompanyAccountLinkWithdrawalResult from(
            CompanyAccountLink link
    ) {

        return new CompanyAccountLinkWithdrawalResult(
                link.getId(),
                link.getCompanyId(),
                link.getAccountId(),
                link.getStatus(),
                link.getEndedAt(),
                link.getVersion()
        );
    }
}