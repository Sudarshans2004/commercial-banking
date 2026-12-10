package com.commercialbanking.account.application;

/**
 * Indicates a prohibited source account lifecycle
 * transition.
 *
 * For example, a permanently CLOSED account cannot
 * be restored to ACTIVE.
 *
 * Related requirements: FR-025 and BR-025.
 */
public class BankAccountLifecycleConflictException
        extends RuntimeException {

    public BankAccountLifecycleConflictException(
            String message
    ) {

        super(message);
    }
}