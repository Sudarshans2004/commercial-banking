package com.commercialbanking.bank.web;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.UUID;

/**
 * Request DTO for FR-004 Company Maintenance.
 *
 * <p>Contains editable company profile details and optional address updates.
 * DBA name, contact name, and contact email are required for this request.</p>
 *
 * <p>Omitting every field for an address retains its current values.
 * Supplying any address field requires a complete address, with street2
 * remaining optional. A supplied address ID is checked by the service
 * against the company's current address.</p>
 *
 * <p>The expected version is required to detect stale updates.
 * Company ownership and address ownership are verified by the service.</p>
 */
public record CompanyMaintenanceRequest(

        @NotBlank
        @Size(max = 160)
        String dbaName,

        @NotBlank
        @Size(max = 100)
        String contactName,

        @NotBlank
        @Size(max = 254)
        @Email
        String contactEmail,

        @Size(max = 20)
        @Pattern(
                regexp = "^\\+1\\d{10}$",
                message = "Phone must use US E.164 format, such as +12125550123"
        )
        String contactPhone,

        UUID businessAddressId,

        @Size(max = 120)
        String businessStreet1,

        @Size(max = 100)
        String businessStreet2,

        @Size(max = 80)
        String businessCity,

        @Pattern(
                regexp = CompanyMaintenanceRequest.US_STATE_PATTERN,
                message = "Business state must be a valid US state code or DC"
        )
        String businessStateCode,

        @Pattern(
                regexp = "^\\d{5}(-\\d{4})?$",
                message = "Business postal code must be ZIP or ZIP+4"
        )
        String businessPostalCode,

        UUID mailingAddressId,

        @Size(max = 120)
        String mailingStreet1,

        @Size(max = 100)
        String mailingStreet2,

        @Size(max = 80)
        String mailingCity,

        @Pattern(
                regexp = CompanyMaintenanceRequest.US_STATE_PATTERN,
                message = "Mailing state must be a valid US state code or DC"
        )
        String mailingStateCode,

        @Pattern(
                regexp = "^\\d{5}(-\\d{4})?$",
                message = "Mailing postal code must be ZIP or ZIP+4"
        )
        String mailingPostalCode,

        // A wrapper type distinguishes an omitted value from version zero.
        @NotNull(message = "Expected version is required")
        @Min(value = 0, message = "Expected version must be non-negative")
        Long expectedVersion
) {

    // Includes all 50 US states and the District of Columbia.
    private static final String US_STATE_PATTERN =
            "^(AL|AK|AZ|AR|CA|CO|CT|DE|FL|GA|HI|ID|IL|IN|IA|KS|KY|LA|"
                    + "ME|MD|MA|MI|MN|MS|MO|MT|NE|NV|NH|NJ|NM|NY|NC|ND|"
                    + "OH|OK|OR|PA|RI|SC|SD|TN|TX|UT|VT|VA|WA|WV|WI|WY|DC)$";

    /**
     * Detects whether any business address value was supplied.
     * An ID alone also counts as an attempted update.
     */
    public boolean hasBusinessAddressUpdate() {
        return businessAddressId != null
                || businessStreet1 != null
                || businessStreet2 != null
                || businessCity != null
                || businessStateCode != null
                || businessPostalCode != null;
    }

    /**
     * Detects whether any mailing address value was supplied.
     */
    public boolean hasMailingAddressUpdate() {
        return mailingAddressId != null
                || mailingStreet1 != null
                || mailingStreet2 != null
                || mailingCity != null
                || mailingStateCode != null
                || mailingPostalCode != null;
    }

    /**
     * Requires the essential business address fields when an update
     * is supplied. Field annotations separately check lengths and formats.
     */
    @JsonIgnore
    @AssertTrue(message =
            "Business address updates require street1, city, state code, and postal code")
    public boolean isBusinessAddressComplete() {
        return !hasBusinessAddressUpdate()
                || hasRequiredAddressFields(
                businessStreet1,
                businessCity,
                businessStateCode,
                businessPostalCode
        );
    }

    /**
     * Requires the essential mailing address fields when an update
     * is supplied.
     */
    @JsonIgnore
    @AssertTrue(message =
            "Mailing address updates require street1, city, state code, and postal code")
    public boolean isMailingAddressComplete() {
        return !hasMailingAddressUpdate()
                || hasRequiredAddressFields(
                mailingStreet1,
                mailingCity,
                mailingStateCode,
                mailingPostalCode
        );
    }

    private static boolean hasRequiredAddressFields(
            String street1,
            String city,
            String stateCode,
            String postalCode
    ) {
        return street1 != null && !street1.isBlank()
                && city != null && !city.isBlank()
                && stateCode != null && !stateCode.isBlank()
                && postalCode != null && !postalCode.isBlank();
    }
}