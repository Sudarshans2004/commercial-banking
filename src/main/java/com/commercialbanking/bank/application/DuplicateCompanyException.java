package com.commercialbanking.bank.application;

/**
 * Thrown when attempting to register a company with a duplicate
 * (bank_id, customer_ref) pair.
 *
 * Maps to HTTP 409 Conflict per SRS FR-003:
 * "409 on duplicate bank/customer reference."
 *
 * Business Rule (BR-003): Each customer reference can only have
 * one company registration per bank. Repeating registration for
 * the same customer reference leaves one pending company.
 */
public class DuplicateCompanyException extends RuntimeException {

    public DuplicateCompanyException(String message) {
        super(message);
    }

    /**
     * Factory method for consistent error messaging.
     */
    public static DuplicateCompanyException forCustomerRef(String customerRef) {
        return new DuplicateCompanyException(
                "Company already registered for customer reference: " + customerRef);
    }
}