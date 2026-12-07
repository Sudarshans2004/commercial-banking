package com.commercialbanking.account.web.dto;

import com.commercialbanking.account.domain.AccountTypeStatus;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * Request DTO for partial maintenance of an existing
 * bank-owned account product.
 *
 * Supports product-label correction and lifecycle
 * maintenance without changing product identity,
 * bank ownership or immutable product code.
 *
 * The expected version is supplied separately through
 * the HTTP If-Match header.
 *
 * Related requirements: FR-002, BR-002 and AT-002.
 */
public record AccountTypeUpdateRequest(

        // Null means the existing product name is retained.
        @Size(max = 90, message = "Display name must not exceed 90 characters")
        @Pattern(
                regexp = "(?s).*[^\\p{javaWhitespace}].*",
                message = "Display name must not be blank"
        )
        String displayName,

        // Requested lifecycle status, when supplied.
        // The domain policy validates permitted transitions.
        AccountTypeStatus status,

        // Business justification for the requested change.
        @NotBlank(message = "Reason is required")
        @Size(max = 240, message = "Reason must not exceed 240 characters")
        String reason

) {

    /**
     * Verifies that at least one maintainable product
     * attribute has been supplied.
     *
     * Prevents empty maintenance requests containing
     * only an audit reason.
     *
     * @return true when at least one change is requested
     */
    @AssertTrue(message = "At least one product change is required")
    public boolean isChangePresent() {
        return displayName != null || status != null;
    }
}