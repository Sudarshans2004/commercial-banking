package com.commercialbanking.account.application;

/**
 * Indicates an invalid account product catalog query.
 *
 * Used for malformed pagination cursors, incompatible
 * cursor scopes and unsupported page sizes.
 */
public class InvalidAccountTypeQueryException
        extends RuntimeException {

    /**
     * Creates an exception with a safe validation message.
     *
     * @param message explanation of the invalid query
     */
    public InvalidAccountTypeQueryException(String message) {
        super(message);
    }
}