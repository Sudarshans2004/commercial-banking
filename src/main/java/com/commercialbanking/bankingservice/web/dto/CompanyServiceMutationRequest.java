package com.commercialbanking.bankingservice.web.dto;

import com.commercialbanking.bankingservice.application.CompanyServiceMaintenanceCommand;
import com.commercialbanking.bankingservice.application.CompanyServiceProvisioningCommand;
import com.commercialbanking.bankingservice.domain.CompanyServiceStatus;
import com.commercialbanking.common.web.ApiErrorCode;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.UUID;

/**
 * Strict HTTP request validation for company service
 * creation and lifecycle maintenance.
 *
 * Rejects duplicate properties, unknown fields and
 * implicit JSON type conversion.
 */
public final class CompanyServiceMutationRequest {

    private CompanyServiceMutationRequest() {
    }

    /**
     * Converts an initial provisioning request into
     * the existing validated application command.
     */
    public static CompanyServiceProvisioningCommand creation(
            ObjectMapper mapper,
            String body
    ) {

        JsonNode root = parse(mapper, body, "serviceId");

        String serviceId = requiredText(root, "serviceId");
        String reason = requiredText(root, "reason");

        try {

            UUID id = UUID.fromString(serviceId);

            // Reject noncanonical shortened UUID representations.
            if (!id.toString().equalsIgnoreCase(serviceId)) {
                throw new IllegalArgumentException(
                        "Invalid service identifier"
                );
            }

            return new CompanyServiceProvisioningCommand(
                    id,
                    reason
            );

        } catch (IllegalArgumentException failure) {

            throw InvalidRequest.validation();
        }
    }

    /**
     * Converts a lifecycle request into the existing
     * validated maintenance command.
     *
     * The resource version is supplied separately
     * through the If-Match header.
     */
    public static CompanyServiceMaintenanceCommand maintenance(
            ObjectMapper mapper,
            String body
    ) {

        JsonNode root = parse(mapper, body, "status");

        String status = requiredText(root, "status");
        String reason = requiredText(root, "reason");

        try {

            return new CompanyServiceMaintenanceCommand(
                    CompanyServiceStatus.valueOf(status),
                    reason
            );

        } catch (IllegalArgumentException failure) {

            throw InvalidRequest.validation();
        }
    }

    /**
     * Strict parsing is applied only to these endpoints.
     *
     * Do not change the global Jackson configuration,
     * because that could affect other modules.
     */
    private static JsonNode parse(
            ObjectMapper mapper,
            String body,
            String operationField
    ) {

        if (body == null || body.isBlank()) {
            throw InvalidRequest.malformed();
        }

        JsonNode root;

        try {

            root = mapper.readerFor(JsonNode.class)
                    .with(
                            DeserializationFeature
                                    .FAIL_ON_READING_DUP_TREE_KEY
                    )
                    .with(
                            DeserializationFeature
                                    .FAIL_ON_TRAILING_TOKENS
                    )
                    .readValue(body);

        } catch (JacksonException failure) {

            throw InvalidRequest.malformed();
        }

        if (root == null || !root.isObject()) {
            throw InvalidRequest.malformed();
        }

        /*
         * Only the operation-specific field and reason
         * are accepted.
         *
         * Reject externally supplied bankId, companyId,
         * version, epoch and audit attributes.
         */
        int allowedFields =
                (root.has(operationField) ? 1 : 0)
                        + (root.has("reason") ? 1 : 0);

        if (root.size() != allowedFields) {
            throw InvalidRequest.malformed();
        }

        return root;
    }

    /**
     * Require explicit JSON strings without coercing
     * numbers, booleans, arrays or null values.
     */
    private static String requiredText(
            JsonNode root,
            String field
    ) {

        JsonNode value = root.get(field);

        if (value == null || !value.isTextual()) {
            throw InvalidRequest.validation();
        }

        return value.asText();
    }

    /**
     * Classified request validation failure.
     *
     * Raw parsing exceptions are never returned
     * to external clients.
     */
    public static final class InvalidRequest
            extends RuntimeException {

        private final ApiErrorCode errorCode;

        private InvalidRequest(ApiErrorCode errorCode) {

            super(errorCode.name());

            this.errorCode = errorCode;
        }

        public static InvalidRequest malformed() {

            return new InvalidRequest(
                    ApiErrorCode.REQUEST_MALFORMED
            );
        }

        public static InvalidRequest validation() {

            return new InvalidRequest(
                    ApiErrorCode.VALIDATION_FAILED
            );
        }

        public ApiErrorCode getErrorCode() {
            return errorCode;
        }
    }
}