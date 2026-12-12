package com.commercialbanking.bankingservice.application;

/**
 * The requested provisioning status is identical
 * to the current persisted status.
 *
 * An unchanged request must not advance the
 * resource version or review epoch.
 */
public class CompanyServiceNoChangeException
        extends IllegalArgumentException {

    public CompanyServiceNoChangeException(String message) {

        super(message);
    }
}