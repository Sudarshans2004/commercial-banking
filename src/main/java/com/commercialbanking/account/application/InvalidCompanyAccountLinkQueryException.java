package com.commercialbanking.account.application;

/**
 * Represents malformed company account link listing
 * parameters or an invalid continuation cursor.
 *
 * The web layer will map this exception to
 * HTTP 400 REQUEST_MALFORMED.
 */
public class InvalidCompanyAccountLinkQueryException
        extends RuntimeException {

    public InvalidCompanyAccountLinkQueryException(
            String message
    ) {
        super(message);
    }
}