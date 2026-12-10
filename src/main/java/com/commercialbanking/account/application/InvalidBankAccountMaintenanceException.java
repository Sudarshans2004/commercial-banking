package com.commercialbanking.account.application;

/**
 * Indicates invalid account maintenance command data.
 *
 * The web layer will translate semantic validation
 * failures into the standard API error response.
 *
 * Exception messages must not contain restricted
 * source account or customer information.
 */
public final class InvalidBankAccountMaintenanceException
        extends IllegalArgumentException {

    public InvalidBankAccountMaintenanceException(
            String message
    ) {
        super(message);
    }
}