package com.commercialbanking.account.application;

/**
 * Represents an unsupported digital link lifecycle transition.
 *
 * The web layer will map this exception to HTTP 409.
 */
public class CompanyAccountLinkLifecycleConflictException
        extends RuntimeException {

    public CompanyAccountLinkLifecycleConflictException(
            String message
    ) {
        super(message);
    }
}