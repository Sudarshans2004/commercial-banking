package com.commercialbanking.bankingservice.web.dto;

import com.commercialbanking.bankingservice.application.ProductServiceCompatibilityCommand;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.annotation.JsonDeserialize;

/**
 * External request for product-service compatibility.
 *
 * FR-009: Compatibility management.
 * FR-036: Tenant isolation.
 * FR-038: Mandatory audit justification.
 *
 * The dedicated deserializer rejects duplicate and
 * unknown properties before constructing this DTO.
 */
@JsonDeserialize(
        using = ProductServiceCompatibilityRequestDeserializer.class
)
public record ProductServiceCompatibilityRequest(

        JsonNode supported,

        JsonNode reason

) {

    /**
     * Converts the parsed JSON values into a validated
     * application command without implicit type coercion.
     */
    public ProductServiceCompatibilityCommand toCommand() {

        // Missing supported must never default to false.
        // Doing so could cause unintended withdrawal.
        if (supported == null
                || !supported.isBoolean()) {

            throw new IllegalArgumentException(
                    "Supported must be a JSON boolean"
            );
        }

        // The audit justification must be a JSON string.
        if (reason == null
                || !reason.isTextual()) {

            throw new IllegalArgumentException(
                    "Compatibility reason must be a JSON string"
            );
        }

        // Reuse existing business validation.
        return new ProductServiceCompatibilityCommand(

                supported.asBoolean(),

                reason.asText()
        );
    }
}