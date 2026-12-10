package com.commercialbanking.account.web.dto;

import com.commercialbanking.account.application.BankAccountMaintenanceResult;

import com.commercialbanking.account.domain.BankAccountPurpose;
import com.commercialbanking.account.domain.BankAccountStatus;

import java.util.Objects;
import java.util.UUID;

/**
 * Safe external representation of a maintained
 * source bank account.
 *
 * Returns only the permitted account display fields
 * and the current persisted resource version.
 *
 * Deliberately excludes:
 * - Source account reference.
 * - Legal customer ownership reference.
 * - Full account number.
 * - Internal authorization epoch.
 * - Authentication and administrator details.
 * - Internal audit reason.
 *
 * Related requirements:
 * FR-006, FR-025, FR-036 and FR-037.
 */
public record BankAccountMaintenanceResponse(

        UUID id,

        UUID accountTypeId,

        String title,

        String lastFour,

        BankAccountPurpose purpose,

        String currency,

        BankAccountStatus status,

        long version

) {

    /**
     * Maps the immutable application result into
     * the public API response contract.
     *
     * The version has already been incremented
     * through Hibernate's optimistic locking.
     *
     * Never serialize the managed BankAccount entity
     * directly into the HTTP response.
     */
    public static BankAccountMaintenanceResponse from(
            BankAccountMaintenanceResult result
    ) {

        Objects.requireNonNull(
                result,
                "Account maintenance result is required"
        );

        return new BankAccountMaintenanceResponse(

                result.id(),

                result.accountTypeId(),

                result.title(),

                result.lastFour(),

                result.purpose(),

                result.currency(),

                result.status(),

                result.version()
        );
    }
}