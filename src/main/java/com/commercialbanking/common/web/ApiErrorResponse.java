
package com.commercialbanking.common.web;

import java.util.Objects;

public record ApiErrorResponse(ErrorDetail error) {

    public record ErrorDetail(
            String code,
            String message,
            String correlationId
    ) {
    }

    public static ApiErrorResponse of(
            ApiErrorCode errorCode,
            String correlationId) {

        Objects.requireNonNull(errorCode, "Error code is required");

        if (correlationId == null || correlationId.isBlank()) {
            throw new IllegalArgumentException(
                    "Correlation ID is required"
            );
        }

        return new ApiErrorResponse(
                new ErrorDetail(
                        errorCode.name(),
                        errorCode.getMessage(),
                        correlationId
                )
        );
    }
}
