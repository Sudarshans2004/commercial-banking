package com.commercialbanking.common.idempotency;

/**
 * Indicates that an existing command receipt prevents
 * execution of the requested command.
 *
 * Covers changed request bodies and expired keys that
 * cannot yet be safely reused.
 *
 * The shared API exception handler will translate
 * supported conflicts into HTTP 409.
 */
public class IdempotencyConflictException
        extends RuntimeException {

    /**
     * Creates a conflict exception with a safe message.
     *
     * @param message explanation of the conflict
     */
    public IdempotencyConflictException(String message) {
        super(message);
    }
}