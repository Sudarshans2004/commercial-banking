package com.commercialbanking.bankingservice.application;

import com.commercialbanking.bankingservice.domain.ProductService;
import com.commercialbanking.bankingservice.domain.policy.ProductServiceMutationPolicy.Decision;

import java.util.Objects;
import java.util.UUID;

/**
 * Immutable result of a compatibility application
 * operation.
 *
 * Does not expose managed JPA entities outside the
 * application service.
 */
public record ProductServiceCompatibilityResult(

        UUID id,

        UUID accountTypeId,

        UUID serviceId,

        boolean supported,

        long version,

        Decision decision

) {

    public ProductServiceCompatibilityResult {

        Objects.requireNonNull(id);
        Objects.requireNonNull(accountTypeId);
        Objects.requireNonNull(serviceId);
        Objects.requireNonNull(decision);

        if (version < 1) {

            throw new IllegalArgumentException(
                    "Persisted compatibility version is required"
            );
        }
    }

    /**
     * Builds the result from actual persisted state,
     * not from client-supplied request values.
     */
    public static ProductServiceCompatibilityResult from(

            ProductService compatibility,

            Decision decision

    ) {

        Objects.requireNonNull(compatibility);

        Long version = compatibility.getVersion();

        if (version == null || version < 1) {

            throw new IllegalStateException(
                    "Persisted compatibility version is unavailable"
            );
        }

        return new ProductServiceCompatibilityResult(

                compatibility.getId(),

                compatibility.getAccountTypeId(),

                compatibility.getServiceId(),

                compatibility.isSupported(),

                version,

                decision
        );
    }
}