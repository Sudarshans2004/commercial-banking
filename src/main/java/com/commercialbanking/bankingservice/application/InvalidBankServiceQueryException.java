package com.commercialbanking.bankingservice.application;

/**
 * Indicates an invalid catalog filter,
 * page size or continuation cursor.
 *
 * Translated into the shared HTTP 400
 * REQUEST_MALFORMED response.
 */
public class InvalidBankServiceQueryException
        extends RuntimeException {

    public InvalidBankServiceQueryException(String message) {

        super(message);
    }
}