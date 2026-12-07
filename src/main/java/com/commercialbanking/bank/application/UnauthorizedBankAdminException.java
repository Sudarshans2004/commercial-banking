package com.commercialbanking.bank.application;

/**
 * Thrown when a caller is not authorized as an active Bank Admin
 * for the requested bank scope.
 */
public class UnauthorizedBankAdminException extends RuntimeException {

    public UnauthorizedBankAdminException(String message) {
        super(message);
    }
}