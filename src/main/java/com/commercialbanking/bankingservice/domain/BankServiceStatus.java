package com.commercialbanking.bankingservice.domain;

/**
 * Lifecycle states of a bank-owned service definition.
 *
 * Retirement preserves the service record and its history
 * while preventing effective access and new provisioning.
 */
public enum BankServiceStatus {

    ACTIVE,
    RETIRED;

    /**
     * Determines whether the service can be considered
     * for new company provisioning.
     *
     * Additional eligibility and authorization checks
     * remain mandatory in the application layer.
     */
    public boolean isActive() {

        return this == ACTIVE;
    }

    /**
     * Conservative lifecycle policy:
     * retired catalog definitions cannot be reactivated
     * through the current Release 1.0 workflow.
     */
    public boolean canTransitionTo(
            BankServiceStatus targetStatus
    ) {

        return this == ACTIVE
                && targetStatus == RETIRED;
    }
}