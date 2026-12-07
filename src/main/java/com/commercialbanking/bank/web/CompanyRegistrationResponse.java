package com.commercialbanking.bank.web;

import java.time.Instant;
import java.util.UUID;

/**
 * Response DTO for company registration (FR-003).
 * Returns server-generated UUID, PENDING digital status, and all submitted details.
 *
 * Business Context:
 * - Company starts as PENDING (digital_status) - cannot access portal yet
 * - Relationship is APPROVED (relationship_status) - bank has verified KYC
 * - ActivatedAt is null until FR-011 (Company Activation)
 * - Version/epoch start at 1 for optimistic locking
 */
public record CompanyRegistrationResponse(

        // Server-generated identity
        UUID id,

        // Customer reference (bank's internal ID)
        String customerRef,

        // Legal entity details (echoed back)
        String legalName,
        String dbaName,
        String taxIdRef,
        CompanyRegistrationRequest.CompanyEntityType entityType,

        // Authorized representative (from KYC)
        String representativeRef,

        // Primary contact
        String contactName,
        String contactEmail,
        String contactPhone,

        // Addresses
        BusinessAddressResponse businessAddress,
        MailingAddressResponse mailingAddress,

        // Status fields (key business indicators)
        String relationshipStatus,    // APPROVED
        String digitalStatus,         // PENDING

        // Audit fields
        Instant createdAt,
        Instant updatedAt,
        Long version,
        Long epoch
) {

    /**
     * Business address response.
     */
    public record BusinessAddressResponse(
            UUID id,
            String street1,
            String street2,
            String city,
            String stateCode,
            String postalCode,
            String countryCode
    ) {}

    /**
     * Mailing address response (optional).
     */
    public record MailingAddressResponse(
            UUID id,
            String street1,
            String street2,
            String city,
            String stateCode,
            String postalCode,
            String countryCode
    ) {}
}