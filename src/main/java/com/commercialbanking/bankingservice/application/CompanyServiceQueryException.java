package com.commercialbanking.bankingservice.application;

/**
 * Invalid company service listing parameters.
 *
 * The web boundary will translate this exception
 * into the standardized 400 REQUEST_MALFORMED response.
 */
public class CompanyServiceQueryException
        extends RuntimeException {

    public CompanyServiceQueryException(String message) {

        super(message);
    }
}