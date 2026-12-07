package com.commercialbanking.account.web.dto;

import com.commercialbanking.account.domain.AccountTypeFamily;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Request DTO for creating a bank-owned account product.
 *
 * Validates mandatory product information against the
 * approved account_type database column constraints.
 *
 * Bank ownership, creator identity, product status and
 * initial version are controlled by the backend.
 *
 * Related requirements: FR-002 and BR-002.
 */
public record AccountTypeCreateRequest(

        // Stable product identifier unique within the bank.
        @NotBlank(message = "Product code is required")
        @Size(max = 32, message = "Product code must not exceed 32 characters")
        String productCode,

        // Supported deposit product classification.
        @NotNull(message = "Product family is required")
        AccountTypeFamily family,

        // Human-readable product label.
        @NotBlank(message = "Display name is required")
        @Size(max = 90, message = "Display name must not exceed 90 characters")
        String displayName,

        // Explicitly requires the product's interest attribute.
        @NotNull(message = "Interest-bearing attribute is required")
        Boolean interestBearing,

        // Business justification for the catalog creation audit.
        @NotBlank(message = "Reason is required")
        @Size(max = 240, message = "Reason must not exceed 240 characters")
        String reason

) {
}