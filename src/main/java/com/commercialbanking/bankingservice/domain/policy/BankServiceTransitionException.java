package com.commercialbanking.bankingservice.domain.policy;

/**
 * Indicates an unsupported bank service lifecycle
 * transition.
 *
 * Translated into HTTP 409 STATE_CONFLICT
 * by the service catalog exception handler.
 */
public class BankServiceTransitionException
        extends RuntimeException {

    public BankServiceTransitionException(String message) {

        super(message);
    }
}