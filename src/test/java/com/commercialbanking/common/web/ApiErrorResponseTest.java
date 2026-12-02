
package com.commercialbanking.common.web;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import static org.junit.jupiter.api.Assertions.*;

class ApiErrorResponseTest {

    private static final String CORRELATION_ID =
            "8c531cbe-a916-4e65-a716-f9ca5a68e816";

    @Test
    void shouldCreateAuthenticationRequiredResponse() {

        ApiErrorResponse response = ApiErrorResponse.of(
                ApiErrorCode.AUTHENTICATION_REQUIRED,
                CORRELATION_ID
        );

        assertEquals(
                "AUTHENTICATION_REQUIRED",
                response.error().code()
        );

        assertEquals(
                "Authentication is required.",
                response.error().message()
        );

        assertEquals(
                CORRELATION_ID,
                response.error().correlationId()
        );

        assertEquals(
                HttpStatus.UNAUTHORIZED,
                ApiErrorCode.AUTHENTICATION_REQUIRED.getStatus()
        );
    }

    @Test
    void shouldCreateActionForbiddenResponse() {

        ApiErrorResponse response = ApiErrorResponse.of(
                ApiErrorCode.ACTION_FORBIDDEN,
                CORRELATION_ID
        );

        assertEquals(
                "ACTION_FORBIDDEN",
                response.error().code()
        );

        assertEquals(
                "You are not authorized to perform this action.",
                response.error().message()
        );

        assertEquals(
                CORRELATION_ID,
                response.error().correlationId()
        );

        assertEquals(
                HttpStatus.FORBIDDEN,
                ApiErrorCode.ACTION_FORBIDDEN.getStatus()
        );
    }

    @Test
    void shouldCreateDependencyUnavailableResponse() {

        ApiErrorResponse response = ApiErrorResponse.of(
                ApiErrorCode.DEPENDENCY_UNAVAILABLE,
                CORRELATION_ID
        );

        assertEquals(
                "DEPENDENCY_UNAVAILABLE",
                response.error().code()
        );

        assertEquals(
                "A required service is temporarily unavailable.",
                response.error().message()
        );

        assertEquals(
                CORRELATION_ID,
                response.error().correlationId()
        );

        assertEquals(
                HttpStatus.SERVICE_UNAVAILABLE,
                ApiErrorCode.DEPENDENCY_UNAVAILABLE.getStatus()
        );
    }

    @Test
    void shouldRejectNullErrorCode() {

        assertThrows(
                NullPointerException.class,
                () -> ApiErrorResponse.of(null, CORRELATION_ID)
        );
    }

    @Test
    void shouldRejectNullCorrelationId() {

        assertThrows(
                IllegalArgumentException.class,
                () -> ApiErrorResponse.of(
                        ApiErrorCode.AUTHENTICATION_REQUIRED,
                        null
                )
        );
    }

    @Test
    void shouldRejectBlankCorrelationId() {

        assertThrows(
                IllegalArgumentException.class,
                () -> ApiErrorResponse.of(
                        ApiErrorCode.AUTHENTICATION_REQUIRED,
                        " "
                )
        );
    }
}
