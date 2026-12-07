package com.commercialbanking.common.idempotency;

/**
 * Represents the permitted successful outcome of an
 * idempotent command.
 *
 * Stores only the resource reference and HTTP status,
 * rather than the complete response or sensitive data.
 *
 * @param resultRef original resource reference
 * @param responseStatus successful HTTP response status
 */
public record CommandResult(
        String resultRef,
        int responseStatus
) {

    /**
     * Validates the result against receipt storage rules.
     */
    public CommandResult {

        if (resultRef == null
                || resultRef.isBlank()
                || resultRef.indexOf('\0') >= 0
                || resultRef.codePointCount(
                0, resultRef.length()
        ) > 160) {

            throw new IllegalArgumentException(
                    "Invalid command result reference"
            );
        }

        if (responseStatus < 200 || responseStatus > 299) {

            throw new IllegalArgumentException(
                    "Command result requires a successful status"
            );
        }
    }
}