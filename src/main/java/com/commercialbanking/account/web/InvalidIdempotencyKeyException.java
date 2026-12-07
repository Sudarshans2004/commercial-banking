package com.commercialbanking.account.web;

/**
 * Indicates that the HTTP request does not contain
 * exactly one supported idempotency key.
 *
 * The supplied key must never appear in the error message.
 */
public final class InvalidIdempotencyKeyException
        extends IllegalArgumentException {

    public InvalidIdempotencyKeyException() {

        super("A valid Idempotency-Key header is required");
    }
}