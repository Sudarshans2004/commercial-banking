package com.commercialbanking.account.application;

/**
 * Conceals missing and unauthorized account associations
 * behind the same resource-not-found response.
 */
public class CompanyAccountLinkNotFoundException
        extends RuntimeException {

    public CompanyAccountLinkNotFoundException() {
        super("Resource not found");
    }
}