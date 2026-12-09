package com.commercialbanking.account.application;

/**
 * Represents invalid account inventory search parameters
 * or an invalid continuation cursor.
 *
 * The web layer will translate this exception into
 * HTTP 400 using the shared API error contract.
 *
 * Error messages must not expose restricted banking
 * information or the contents of submitted cursors.
 */
public final class InvalidBankAccountQueryException
        extends IllegalArgumentException {

    public InvalidBankAccountQueryException(
            String message
    ) {

        super(message);
    }
}