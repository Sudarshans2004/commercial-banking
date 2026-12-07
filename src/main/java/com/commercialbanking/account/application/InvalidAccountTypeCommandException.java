package com.commercialbanking.account.application;

/**
 * Indicates that a syntactically valid account product
 * command contains invalid business input.
 *
 * Distinguished from unexpected programming errors so
 * the HTTP layer can safely return 422.
 */
public final class InvalidAccountTypeCommandException
        extends IllegalArgumentException {

    public InvalidAccountTypeCommandException(String message) {
        super(message);
    }
}