package com.commercialbanking.account.web.dto;

import com.commercialbanking.account.application.CompanyAccountLinkCreateCommand;

import java.util.UUID;

/**
 * External request for linking an existing source account.
 * Bank scope and administrator identity are server-resolved.
 */
public record CompanyAccountLinkCreateRequest(
        UUID accountId,
        String reason
) {

    public CompanyAccountLinkCreateCommand toCommand(
            UUID companyId
    ) {

        return new CompanyAccountLinkCreateCommand(
                companyId,
                accountId,
                reason
        );
    }
}