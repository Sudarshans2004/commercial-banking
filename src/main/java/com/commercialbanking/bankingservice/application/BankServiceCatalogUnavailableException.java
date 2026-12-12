package com.commercialbanking.bankingservice.application;

/**
 * Indicates that persisted catalog data cannot
 * be interpreted safely.
 *
 * Invalid service/permission associations must
 * never be presented as valid catalog configuration.
 */
public class BankServiceCatalogUnavailableException
        extends RuntimeException {

    public BankServiceCatalogUnavailableException() {

        super("Bank service catalog is unavailable");
    }

    public BankServiceCatalogUnavailableException(
            Throwable cause
    ) {

        super(
                "Bank service catalog is unavailable",
                cause
        );
    }
}