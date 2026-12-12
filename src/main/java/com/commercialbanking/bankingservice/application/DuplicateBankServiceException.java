package com.commercialbanking.bankingservice.application;

/**
 * Indicates that the requested service code already
 * exists within the authenticated administrator's bank.
 *
 * Translated into HTTP 409 by the web exception handler.
 */
public class DuplicateBankServiceException
        extends RuntimeException {

    public DuplicateBankServiceException(String message) {

        super(message);
    }

    public DuplicateBankServiceException(
            String message,
            Throwable cause
    ) {

        super(message, cause);
    }
}