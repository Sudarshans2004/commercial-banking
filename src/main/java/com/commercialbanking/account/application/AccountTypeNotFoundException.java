package com.commercialbanking.account.application;

/**
 * Indicates that an account product is not available
 * within the authenticated bank's scope.
 *
 * Does not distinguish unknown resources from resources
 * belonging to another bank.
 */
public class AccountTypeNotFoundException
        extends RuntimeException {

    public AccountTypeNotFoundException(String message) {
        super(message);
    }
}