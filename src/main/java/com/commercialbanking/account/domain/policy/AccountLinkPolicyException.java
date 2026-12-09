package com.commercialbanking.account.domain.policy;

/**
 * Represents a rejected digital account-link operation.
 *
 * The application and web layers will translate the failure
 * into the approved API error contract.
 *
 * Exception messages must not expose customer references,
 * source account identifiers or foreign company details.
 */
public final class AccountLinkPolicyException
        extends RuntimeException {

    private final Failure failure;

    public enum Failure {

        RESOURCE_NOT_FOUND,

        COMPANY_NOT_LINKABLE,

        ACCOUNT_NOT_ACTIVE,

        PRODUCT_NOT_ACTIVE,

        LIVE_LINK_EXISTS
    }

    AccountLinkPolicyException(
            Failure failure,
            String message
    ) {
        super(message);
        this.failure = failure;
    }

    public Failure getFailure() {
        return failure;
    }
}