package com.commercialbanking.account.application;

/**
 * Indicates that a source account could not be found
 * within the authenticated administrator's bank.
 *
 * Unknown accounts and accounts belonging to another
 * bank must produce the same error to prevent
 * unauthorized resource discovery.
 *
 * Related requirement: FR-036.
 */
public class BankAccountNotFoundException
        extends RuntimeException {

    public BankAccountNotFoundException(String message) {

        super(message);
    }
}