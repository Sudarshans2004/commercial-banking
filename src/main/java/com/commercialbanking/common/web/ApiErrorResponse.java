package com.commercialbanking.common.web;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;
import java.util.Objects;

/**
 * Standard error response envelope shared by banking APIs.
 *
 * Preserves the existing security error contract and adds
 * optional field-level validation details.
 *
 * Never include raw exception messages, database errors,
 * tokens, passwords or sensitive banking information.
 */
public record ApiErrorResponse(
        ErrorDetail error
) {

    /**
     * Describes the public error returned to an API client.
     */
    public record ErrorDetail(

            String code,

            String message,

            String correlationId,

            // Preserve the existing JSON response structure
            // when no field-level validation errors exist.
            @JsonInclude(JsonInclude.Include.NON_EMPTY)
            List<FieldError> fieldErrors
    ) {

        public ErrorDetail {

            // Existing security responses omit fieldErrors
            // when no field-level validation errors exist.
            //
            // During JSON deserialization, Jackson supplies null
            // for the missing field.
            //
            // Normalize null to an immutable empty list while
            // preserving any supplied validation details.

            fieldErrors = fieldErrors == null
                    ? List.of()
                    : List.copyOf(fieldErrors);
        }
        /**
         * Backward-compatible constructor for existing
         * security components and tests.
         */
        public ErrorDetail(
                String code,
                String message,
                String correlationId
        ) {

            this(
                    code,
                    message,
                    correlationId,
                    List.of()
            );
        }
    }

    /**
     * Safe field-level validation information.
     *
     * Contains only a permitted field name and a stable
     * error code, never the rejected field value.
     */
    public record FieldError(
            String field,
            String code
    ) {

        public FieldError {

            if (field == null || field.isBlank()) {

                throw new IllegalArgumentException(
                        "Field name is required"
                );
            }

            if (code == null || code.isBlank()) {

                throw new IllegalArgumentException(
                        "Field error code is required"
                );
            }
        }
    }

    /**
     * Preserves Developer 2's existing response factory.
     *
     * Security handlers can continue calling this method
     * without any changes.
     */
    public static ApiErrorResponse of(
            ApiErrorCode errorCode,
            String correlationId
    ) {

        return of(
                errorCode,
                correlationId,
                List.of()
        );
    }

    /**
     * Creates a standard error response with optional
     * field-level validation details.
     */
    public static ApiErrorResponse of(
            ApiErrorCode errorCode,
            String correlationId,
            List<FieldError> fieldErrors
    ) {

        Objects.requireNonNull(
                errorCode,
                "Error code is required"
        );

        if (correlationId == null
                || correlationId.isBlank()) {

            throw new IllegalArgumentException(
                    "Correlation ID is required"
            );
        }

        return new ApiErrorResponse(

                new ErrorDetail(

                        errorCode.name(),

                        // Always use the approved safe message
                        // instead of exception.getMessage().
                        errorCode.getMessage(),

                        correlationId,

                        fieldErrors
                )
        );
    }
}