package com.commercialbanking.bankingservice.application;

/**
 * Company service data cannot be safely returned
 * because the persisted configuration is inconsistent.
 *
 * Internal diagnostic messages must never be returned
 * directly to the external API client.
 */
public class CompanyServiceListingUnavailableException
        extends IllegalStateException {

    public CompanyServiceListingUnavailableException(
            String message
    ) {

        super(message);
    }
}