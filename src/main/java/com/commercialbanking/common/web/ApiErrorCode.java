
package com.commercialbanking.common.web;

import org.springframework.http.HttpStatus;

public enum ApiErrorCode {
    REQUEST_MALFORMED(
            HttpStatus.BAD_REQUEST,
            "The request is malformed."
    ),

    AUTHENTICATION_REQUIRED(
            HttpStatus.UNAUTHORIZED,
            "Authentication is required."
    ),

    ACTION_FORBIDDEN(
            HttpStatus.FORBIDDEN,
            "You are not authorized to perform this action."
    ),

    DEPENDENCY_UNAVAILABLE(
            HttpStatus.SERVICE_UNAVAILABLE,
            "A required service is temporarily unavailable."
    );

    private final HttpStatus status;
    private final String message;

    ApiErrorCode(HttpStatus status, String message) {
        this.status = status;
        this.message = message;
    }

    public HttpStatus getStatus() {
        return status;
    }

    public String getMessage() {
        return message;
    }
}
