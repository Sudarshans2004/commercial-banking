
package com.commercialbanking.account.application;

/**
 * Represents invalid input supplied to a company
 * account link mutation command.
 *
 * Keeps business input validation separate from
 * malformed listing queries and lifecycle conflicts.
 *
 * The web layer will translate this exception into
 * the approved validation error response.
 */
public class InvalidCompanyAccountLinkCommandException
        extends RuntimeException {

    public InvalidCompanyAccountLinkCommandException(
            String message
    ) {

        super(message);
    }
}
