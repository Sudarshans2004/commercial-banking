package com.commercialbanking.account.web.dto;

import com.commercialbanking.account.application.CompanyAccountLinkEndCommand;
import com.commercialbanking.account.application.InvalidCompanyAccountLinkCommandException;

import java.util.UUID;

/**
 * External request for permanent digital link withdrawal.
 */
public record CompanyAccountLinkEndRequest(
        String status,
        String reason
) {

    public CompanyAccountLinkEndCommand toCommand(
            UUID companyId,
            UUID linkId,
            long expectedVersion
    ) {

        // ENDED is the only permitted target state.
        if (!"ENDED".equals(status)) {

            throw new InvalidCompanyAccountLinkCommandException(
                    "Target link status must be ENDED"
            );
        }

        return new CompanyAccountLinkEndCommand(
                companyId,
                linkId,
                expectedVersion,
                reason
        );
    }
}