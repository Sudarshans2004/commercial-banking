package com.commercialbanking.bankingservice.web.dto;

import com.commercialbanking.bankingservice.application.ProductServiceCompatibilityResult;

import java.util.Objects;
import java.util.UUID;

/**
 * Public representation of a persisted
 * product-service compatibility decision.
 *
 * Exposes only the permitted resource identity,
 * parent identities, supported flag and version.
 *
 * Internal authorization and audit information
 * must not be exposed through this DTO.
 */
public record ProductServiceCompatibilityResponse(

        UUID id,

        UUID accountTypeId,

        UUID serviceId,

        boolean supported,

        long version

) {

    /**
     * Converts an immutable application result into
     * the public HTTP response representation.
     *
     * The internal mutation decision is deliberately
     * excluded from the public response.
     */
    public static ProductServiceCompatibilityResponse from(
            ProductServiceCompatibilityResult result
    ) {

        Objects.requireNonNull(
                result,
                "Compatibility result is required"
        );

        return new ProductServiceCompatibilityResponse(

                result.id(),

                result.accountTypeId(),

                result.serviceId(),

                result.supported(),

                result.version()
        );
    }
}