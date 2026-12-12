package com.commercialbanking.bankingservice.domain.policy;

/**
 * Indicates that a maintenance request does not
 * change any maintainable service attributes.
 *
 * Prevents unnecessary version advancement
 * and misleading success audit records.
 */
public class BankServiceNoChangeException
        extends IllegalArgumentException {

    public BankServiceNoChangeException(String message) {

        super(message);
    }
}