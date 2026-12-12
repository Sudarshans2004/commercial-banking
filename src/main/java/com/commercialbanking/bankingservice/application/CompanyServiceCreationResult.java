package com.commercialbanking.bankingservice.application;

import com.commercialbanking.bankingservice.domain.CompanyServiceStatus;

import java.util.Objects;
import java.util.UUID;

/**
 * Immutable result of initial company service provisioning.
 *
 * Represents the original creation result, including
 * when returned through an authorized command replay.
 *
 * Current lifecycle information must be obtained
 * through the company service listing API.
 */
public record CompanyServiceCreationResult(

        UUID id,

        UUID companyId,

        UUID serviceId,

        CompanyServiceStatus status,

        long version,

        long epoch

) {

    public CompanyServiceCreationResult {

        Objects.requireNonNull(id);
        Objects.requireNonNull(companyId);
        Objects.requireNonNull(serviceId);

        if (status != CompanyServiceStatus.ENABLED
                || version != 1L
                || epoch != 1L) {

            throw new IllegalArgumentException(
                    "Invalid initial provisioning result"
            );
        }
    }

    /**
     * Reconstruct the original successful creation result
     * using the association's immutable identifiers.
     */
    public static CompanyServiceCreationResult created(
            UUID id,
            UUID companyId,
            UUID serviceId
    ) {

        return new CompanyServiceCreationResult(
                id,
                companyId,
                serviceId,
                CompanyServiceStatus.ENABLED,
                1L,
                1L
        );
    }
}