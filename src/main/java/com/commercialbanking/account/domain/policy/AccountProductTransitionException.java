package com.commercialbanking.account.domain.policy;

/**
 * Indicates that a requested account product lifecycle
 * transition is not supported by the current business policy.
 *
 * Related requirements: FR-002 and BR-002.
 */
public class AccountProductTransitionException
        extends RuntimeException {

    /**
     * Creates an exception with a safe business-level message.
     *
     * @param message explanation of the rejected transition
     */
    public AccountProductTransitionException(String message) {
        super(message);
    }
}