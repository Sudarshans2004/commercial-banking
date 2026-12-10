package com.commercialbanking.account.web.dto;

import com.commercialbanking.account.domain.CompanyAccountLinkStatus;
import com.commercialbanking.common.idempotency.CommandResult;

import java.util.UUID;

/**
 * Original successful creation result.
 *
 * An authorized replay returns the original creation
 * snapshot, not the link's potentially changed current state.
 */
public record CompanyAccountLinkCreatedResponse(
        UUID id,
        CompanyAccountLinkStatus status,
        long version
) {

    public static CompanyAccountLinkCreatedResponse from(
            CommandResult result
    ) {

        if (result.responseStatus() != 201) {
            throw new IllegalStateException(
                    "Unexpected account link creation result"
            );
        }

        // New digital links always begin at version 1.
        return new CompanyAccountLinkCreatedResponse(
                UUID.fromString(result.resultRef()),
                CompanyAccountLinkStatus.LINKED,
                1L
        );
    }
}