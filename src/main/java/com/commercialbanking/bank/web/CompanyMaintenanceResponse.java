package com.commercialbanking.bank.web;

import java.time.Instant;
import java.util.UUID;

// Response returned after a company maintenance operation succeeds.
public record CompanyMaintenanceResponse(
        UUID id,
        String customerRef,
        String legalName,
        String dbaName,
        String taxIdRef,
        String entityType,
        String representativeRef,
        String contactName,
        String contactEmail,
        String contactPhone,

        // The company's required business address.
        BusinessAddressResponse businessAddress,

        // Null when the company has no separate mailing address.
        MailingAddressResponse mailingAddress,

        String relationshipStatus,
        String digitalStatus,
        Instant createdAt,
        Instant updatedAt,

        // Persisted version after flushing the update.
        // The client sends this with its next maintenance request.
        long version,

        // Current access invalidation epoch.
        long epoch
) {

    public record BusinessAddressResponse(
            UUID id,
            String street1,
            String street2,
            String city,
            String stateCode,
            String postalCode,
            String countryCode
    ) {
    }

    public record MailingAddressResponse(
            UUID id,
            String street1,
            String street2,
            String city,
            String stateCode,
            String postalCode,
            String countryCode
    ) {
    }
}