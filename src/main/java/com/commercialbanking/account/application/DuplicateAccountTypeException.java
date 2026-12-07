package com.commercialbanking.account.application;

/**
 * Indicates a duplicate product code or display name
 * within the authorized bank's account product catalog.
 *
 * The shared exception handler will translate this
 * business conflict into HTTP 409.
 */
public class DuplicateAccountTypeException
        extends RuntimeException {

    public DuplicateAccountTypeException(String message) {
        super(message);
    }

    public DuplicateAccountTypeException(
            String message,
            Throwable cause
    ) {
        super(message, cause);
    }
}