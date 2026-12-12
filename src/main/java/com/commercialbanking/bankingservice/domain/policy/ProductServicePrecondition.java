package com.commercialbanking.bankingservice.domain.policy;

/**
 * Represents a validated compatibility write precondition.
 *
 * FR-037 - Concurrent update protection.
 *
 * The HTTP layer will convert If-Match or If-None-Match
 * into this representation.
 *
 * Exactly one mutation mode must be selected:
 * create-only or version-checked update.
 */
public record ProductServicePrecondition(

        boolean createOnly,

        Long expectedVersion

) {

    public ProductServicePrecondition {

        if (createOnly) {

            // Creation cannot also specify an existing version.
            if (expectedVersion != null) {

                throw new IllegalArgumentException(
                        "Create-only precondition cannot contain a version"
                );
            }

        } else {

            // Existing mappings require a positive version.
            if (expectedVersion == null
                    || expectedVersion < 1) {

                throw new IllegalArgumentException(
                        "Expected compatibility version must be positive"
                );
            }
        }
    }

    /**
     * Corresponds to a create-only conditional request.
     */
    public static ProductServicePrecondition forCreation() {

        return new ProductServicePrecondition(
                true,
                null
        );
    }

    /**
     * Corresponds to an update using the resource's
     * current expected version.
     */
    public static ProductServicePrecondition forUpdate(
            long expectedVersion
    ) {

        return new ProductServicePrecondition(
                false,
                expectedVersion
        );
    }
}