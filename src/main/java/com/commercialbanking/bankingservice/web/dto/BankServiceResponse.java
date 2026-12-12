package com.commercialbanking.bankingservice.web.dto;

import com.commercialbanking.bankingservice.domain.BankService;
import com.commercialbanking.bankingservice.domain.BankServiceCode;
import com.commercialbanking.bankingservice.domain.BankServiceScope;
import com.commercialbanking.bankingservice.domain.BankServiceStatus;

import java.util.List;
import java.util.UUID;

/**
 * Safe administrative representation of a bank service.
 *
 * Contains only fields required for catalog display
 * and version-aware maintenance.
 *
 * Does not expose internal creation actors or
 * security review generations.
 */
public record BankServiceResponse(

        UUID id,

        BankServiceCode serviceCode,

        String displayName,

        BankServiceScope scope,

        BankServiceStatus status,

        List<String> permissions,

        Long version

) {

    public BankServiceResponse {

        // Prevent callers from modifying response permissions.
        permissions = List.copyOf(permissions);
    }

    /**
     * Maps a persisted service and its actual permission
     * associations into an administrative response.
     */
    public static BankServiceResponse from(
            BankService service,
            List<String> permissions
    ) {

        return new BankServiceResponse(
                service.getId(),
                service.getServiceCode(),
                service.getDisplayName(),
                service.getScope(),
                service.getStatus(),
                permissions,
                service.getVersion()
        );
    }
}