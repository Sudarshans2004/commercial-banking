package com.commercialbanking.bankingservice.domain.policy;

import java.util.Objects;

/**
 * Represents a rejected product-service compatibility decision.
 *
 * Explicit failure classifications allow the HTTP layer
 * to return safe and consistent responses without
 * exposing foreign-bank resource information.
 */
public class ProductServicePolicyException
        extends RuntimeException {

    public enum Reason {

        // Missing and foreign resources must be concealed
        // using the same HTTP 404 response.
        RESOURCE_NOT_FOUND,

        // An inactive parent prevents enabling compatibility.
        INACTIVE_PARENT,

        // The service scope is incompatible with an
        // account product compatibility decision.
        UNSUPPORTED_SCOPE
    }

    private final Reason reason;

    public ProductServicePolicyException(
            Reason reason
    ) {

        super(
                Objects.requireNonNull(
                        reason,
                        "Policy failure reason is required"
                ).name()
        );

        this.reason = reason;
    }

    public Reason getReason() {

        return reason;
    }
}