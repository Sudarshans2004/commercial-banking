
package com.commercialbanking.account.web.dto;

import com.commercialbanking.account.application.CompanyAccountLinkItem;
import com.commercialbanking.account.domain.BankAccountPurpose;
import com.commercialbanking.account.domain.BankAccountStatus;
import com.commercialbanking.account.domain.CompanyAccountLinkStatus;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;
import java.util.UUID;

/**
 * External response for a company's digital account association.
 *
 * Separates the source account lifecycle from the
 * digital link lifecycle.
 *
 * Sensitive source account references, customer ownership
 * references, internal audit reasons and creator identities
 * must never be exposed through this response.
 *
 * Related requirements:
 * FR-005, FR-006, FR-026 and FR-036.
 *
 * Architecture: A04.
 */
public record CompanyAccountLinkResponse(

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

        // A current LINKED association has no ending timestamp.
        @JsonInclude(JsonInclude.Include.ALWAYS)
        Instant endedAt,

        // This is the digital link version, not account version.
        long version

) {

    /**
     * Converts an authorized application projection
     * into the external REST response.
     *
     * Mapping is explicit so future persistence fields
     * cannot accidentally become public API fields.
     */
    public static CompanyAccountLinkResponse from(
            CompanyAccountLinkItem item
    ) {

        return new CompanyAccountLinkResponse(

                item.id(),

                item.companyId(),

                item.accountId(),

                item.accountTypeId(),

                item.title(),

                item.lastFour(),

                item.purpose(),

                item.currency(),

                item.accountStatus(),

                item.linkStatus(),

                item.createdAt(),

                item.endedAt(),

                item.version()
        );
    }
}
