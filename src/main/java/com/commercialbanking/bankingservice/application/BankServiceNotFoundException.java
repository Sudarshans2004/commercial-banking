package com.commercialbanking.bankingservice.application;

/**
 * Indicates that a service does not exist within
 * the authenticated administrator's authorized bank.
 *
 * Foreign-bank and nonexistent resources must
 * produce the same safe HTTP 404 response.
 */
public class BankServiceNotFoundException
        extends RuntimeException {

    public BankServiceNotFoundException(String message) {

        super(message);
    }
}