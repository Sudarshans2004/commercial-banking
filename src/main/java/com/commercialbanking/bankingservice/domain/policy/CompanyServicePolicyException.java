package com.commercialbanking.bankingservice.domain.policy;

import java.util.Objects;

/**
 * Classified company provisioning business-rule failure.
 *
 * Public HTTP error mapping will be implemented
 * at the web boundary.
 */
public class CompanyServicePolicyException
        extends RuntimeException {

    public enum Reason {

        RESOURCE_NOT_FOUND,

        INVALID_COMPANY_STATUS,

        INACTIVE_BANK_SERVICE,

        UNSUPPORTED_SERVICE_SCOPE,

        DUPLICATE_PROVISIONING
    }

    private final Reason reason;

    public CompanyServicePolicyException(Reason reason) {

        super(Objects.requireNonNull(reason).name());

        this.reason = reason;
    }

    public Reason getReason() {

        return reason;
    }
}