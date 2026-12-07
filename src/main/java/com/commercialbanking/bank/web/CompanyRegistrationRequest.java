package com.commercialbanking.bank.web;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * Request DTO for company registration by Bank Admin.
 * Validates US business address and contact requirements per SRS FR-003.
 *
 * Business Rules Enforced:
 * - customerRef: Bank's internal customer ID (unique per bank)
 * - legalName: Legal entity name (required)
 * - entityType: LLC, CORPORATION, PARTNERSHIP, SOLE_PROPRIETOR
 * - representativeRef: Authorized representative from bank's KYC records
 * - Business address: Required, US-only, validated format
 * - Mailing address: Optional, same validation
 * - Contact phone: E.164 format (+1XXXXXXXXXX)
 */
public record CompanyRegistrationRequest(

        // Customer identification (bank's internal reference)
        @NotBlank @Size(max = 80) String customerRef,

        // Legal entity details
        @NotBlank @Size(max = 160) String legalName,
        @Size(max = 160) String dbaName,
        @Size(max = 80) String taxIdRef,

        @NotNull CompanyEntityType entityType,

        // Authorized representative (from bank's KYC records)
        @NotBlank @Size(max = 80) String representativeRef,

        // Primary contact
        @NotBlank @Size(max = 100) String contactName,
        @NotBlank @Email @Size(max = 254) String contactEmail,
        @Pattern(regexp = "^\\+[1-9][0-9]{1,14}$") String contactPhone,

        // Business address (required per SRS)
        @NotNull BusinessAddressRequest businessAddress,

        // Optional mailing address
        MailingAddressRequest mailingAddress
) {

    /**
     * Business address - required for registration.
     * Must be a valid US address per database constraints.
     */
    public record BusinessAddressRequest(
            @NotBlank @Size(max = 120) String street1,
            @Size(max = 100) String street2,
            @NotBlank @Size(max = 80) String city,
            @NotBlank @Size(min = 2, max = 2) String stateCode,
            @NotBlank @Pattern(regexp = "^[0-9]{5}(-[0-9]{4})?$") String postalCode,
            @NotBlank @Size(min = 2, max = 2) String countryCode  // Must be "US"
    ) {}

    /**
     * Mailing address - optional, separate from business address.
     */
    public record MailingAddressRequest(
            @NotBlank @Size(max = 120) String street1,
            @Size(max = 100) String street2,
            @NotBlank @Size(max = 80) String city,
            @NotBlank @Size(min = 2, max = 2) String stateCode,
            @NotBlank @Pattern(regexp = "^[0-9]{5}(-[0-9]{4})?$") String postalCode,
            @NotBlank @Size(min = 2, max = 2) String countryCode
    ) {}

    /**
     * Company entity types per US commercial banking.
     * Maps to database CHECK constraint: entity_type IN ('LLC', 'CORPORATION', 'PARTNERSHIP', 'SOLE_PROPRIETOR')
     */
    public enum CompanyEntityType {
        LLC, CORPORATION, PARTNERSHIP, SOLE_PROPRIETOR
    }
}