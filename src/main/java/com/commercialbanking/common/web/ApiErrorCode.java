package com.commercialbanking.common.web;

import org.springframework.http.HttpStatus;

/**
 * Standard application error codes shared by all banking modules.
 *
 * Each error code defines its HTTP status and a safe,
 * client-facing message.
 *
 * Architecture reference: Phase 5, Section 2.5.
 */
public enum ApiErrorCode {

    // Invalid request syntax, cursor or HTTP header.
    REQUEST_MALFORMED(
            HttpStatus.BAD_REQUEST,
            "The request is malformed."
    ),

    // Missing, invalid or expired authentication.
    AUTHENTICATION_REQUIRED(
            HttpStatus.UNAUTHORIZED,
            "Authentication is required."
    ),

    // Authenticated caller lacks the required authority.
    ACTION_FORBIDDEN(
            HttpStatus.FORBIDDEN,
            "You are not authorized to perform this action."
    ),

    // Return the same response for missing and foreign resources.
    // Never reveal whether another bank's resource exists.
    RESOURCE_NOT_FOUND(
            HttpStatus.NOT_FOUND,
            "The requested resource was not found."
    ),

    // Duplicate resources, invalid state transitions
    // and idempotency conflicts.
    STATE_CONFLICT(
            HttpStatus.CONFLICT,
            "The request conflicts with the current resource state."
    ),

    // The submitted resource version is no longer current.
    PRECONDITION_FAILED(
            HttpStatus.PRECONDITION_FAILED,
            "The resource has changed. Retrieve the latest version."
    ),

    // Request syntax is valid, but the supplied values
    // violate application validation requirements.
    VALIDATION_FAILED(
            HttpStatus.valueOf(422),
            "The request contains invalid or unsupported values."
    ),

    // A required If-Match precondition was not supplied.
    PRECONDITION_REQUIRED(
            HttpStatus.PRECONDITION_REQUIRED,
            "A required request precondition is missing."
    ),

    // Required external dependency is unavailable.
    // Preserve fail-closed security behavior.
    DEPENDENCY_UNAVAILABLE(
            HttpStatus.SERVICE_UNAVAILABLE,
            "A required service is temporarily unavailable."
    );

    private final HttpStatus status;

    private final String message;

    ApiErrorCode(
            HttpStatus status,
            String message
    ) {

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