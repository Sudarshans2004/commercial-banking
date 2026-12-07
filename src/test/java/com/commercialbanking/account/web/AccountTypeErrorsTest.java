package com.commercialbanking.account.web;

import com.commercialbanking.account.domain.AccountTypeFamily;

import com.commercialbanking.common.web.ApiErrorCode;
import com.commercialbanking.common.web.ApiErrorResponse;
import com.commercialbanking.common.web.CorrelationIdFilter;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;

import org.springframework.mock.web.MockHttpServletRequest;

import org.springframework.validation.BeanPropertyBindingResult;
import org.springframework.validation.FieldError;

import org.springframework.web.bind.MethodArgumentNotValidException;

import tools.jackson.databind.exc.InvalidFormatException;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * Verifies safe and consistent account product
 * error response construction.
 */
class AccountTypeErrorsTest {

    private static final String CORRELATION_ID =
            "c05a6a63-8b4f-4ce4-a1d6-39b94a9b0101";

    private AccountTypeErrors errors;

    private MockHttpServletRequest request;

    @BeforeEach
    void setUp() {

        errors = new AccountTypeErrors();

        request = new MockHttpServletRequest();

        // Simulate the request attribute normally
        // established by CorrelationIdFilter.
        request.setAttribute(
                CorrelationIdFilter.ATTRIBUTE_NAME,
                CORRELATION_ID
        );
    }

    @Test
    void mapsMalformedRequestTo400() {

        assertError(
                errors.handleMalformedRequest(request),
                400,
                ApiErrorCode.REQUEST_MALFORMED
        );
    }

    @Test
    void mapsUnauthorizedBankAdminTo403() {

        assertError(
                errors.handleForbidden(request),
                403,
                ApiErrorCode.ACTION_FORBIDDEN
        );
    }

    @Test
    void mapsMissingOrForeignProductTo404() {

        assertError(
                errors.handleNotFound(request),
                404,
                ApiErrorCode.RESOURCE_NOT_FOUND
        );
    }

    @Test
    void mapsBusinessConflictTo409() {

        assertError(
                errors.handleConflict(request),
                409,
                ApiErrorCode.STATE_CONFLICT
        );
    }

    @Test
    void mapsStaleVersionTo412() {

        assertError(
                errors.handleStaleVersion(request),
                412,
                ApiErrorCode.PRECONDITION_FAILED
        );
    }

    @Test
    void mapsInvalidCommandTo422() {

        assertError(
                errors.handleInvalidCommand(request),
                422,
                ApiErrorCode.VALIDATION_FAILED
        );
    }

    @Test
    void mapsMissingIfMatchTo428() {

        assertError(
                errors.handleMissingIfMatch(request),
                428,
                ApiErrorCode.PRECONDITION_REQUIRED
        );
    }

    /**
     * Validation responses must expose only permitted
     * field names and stable error codes.
     *
     * Duplicate validation errors should not produce
     * repeated field entries.
     */
    @Test
    void returnsSafeFieldValidationDetails() {

        var bindingResult =
                new BeanPropertyBindingResult(
                        new Object(),
                        "accountTypeRequest"
                );

        bindingResult.addError(
                new FieldError(
                        "accountTypeRequest",
                        "displayName",
                        "Internal validation message"
                )
        );

        bindingResult.addError(
                new FieldError(
                        "accountTypeRequest",
                        "displayName",
                        "Duplicate validation detail"
                )
        );

        bindingResult.addError(
                new FieldError(
                        "accountTypeRequest",
                        "internalProperty",
                        "Internal property message"
                )
        );

        MethodArgumentNotValidException exception =
                mock(MethodArgumentNotValidException.class);

        when(exception.getBindingResult())
                .thenReturn(bindingResult);

        var response =
                errors.handleValidationFailure(
                        exception,
                        request
                );

        assertError(
                response,
                422,
                ApiErrorCode.VALIDATION_FAILED
        );

        var fields = response.getBody()
                .error()
                .fieldErrors();

        assertEquals(
                List.of(
                        new ApiErrorResponse.FieldError(
                                "displayName",
                                "VALIDATION_FAILED"
                        ),
                        new ApiErrorResponse.FieldError(
                                "request",
                                "VALIDATION_FAILED"
                        )
                ),
                fields
        );
    }

    /**
     * An unsupported product family must return 422
     * rather than being treated as malformed JSON.
     */
    @Test
    void mapsUnsupportedProductFamilyTo422() {

        InvalidFormatException cause =
                mock(InvalidFormatException.class);

        // Use doReturn to avoid Mockito's generic wildcard
        // capture issue with the Class<?> return type.
        doReturn(AccountTypeFamily.class)
                .when(cause)
                .getTargetType();

        HttpMessageNotReadableException exception =
                mock(HttpMessageNotReadableException.class);

        when(exception.getCause())
                .thenReturn(cause);

        var response =
                errors.handleUnreadableBody(
                        exception,
                        request
                );

        assertError(
                response,
                422,
                ApiErrorCode.VALIDATION_FAILED
        );

        assertEquals(
                List.of(
                        new ApiErrorResponse.FieldError(
                                "family",
                                "VALIDATION_FAILED"
                        )
                ),
                response.getBody()
                        .error()
                        .fieldErrors()
        );
    }
    @Test
    void mapsMalformedJsonTo400() {

        HttpMessageNotReadableException exception =
                mock(HttpMessageNotReadableException.class);

        var response =
                errors.handleUnreadableBody(
                        exception,
                        request
                );

        assertError(
                response,
                400,
                ApiErrorCode.REQUEST_MALFORMED
        );

        assertTrue(
                response.getBody()
                        .error()
                        .fieldErrors()
                        .isEmpty()
        );
    }

    /**
     * If no request correlation attribute is available,
     * the fallback must populate the request, header
     * and response body consistently.
     */
    @Test
    void generatesConsistentFallbackCorrelationId() {

        request.removeAttribute(
                CorrelationIdFilter.ATTRIBUTE_NAME
        );

        var response =
                errors.handleConflict(request);

        String correlationId =
                response.getBody()
                        .error()
                        .correlationId();

        assertDoesNotThrow(
                () -> UUID.fromString(correlationId)
        );

        assertEquals(
                correlationId,
                response.getHeaders().getFirst(
                        CorrelationIdFilter.HEADER_NAME
                )
        );

        assertEquals(
                correlationId,
                request.getAttribute(
                        CorrelationIdFilter.ATTRIBUTE_NAME
                )
        );
    }

    /**
     * Common assertions for every standard error response.
     */
    private void assertError(
            ResponseEntity<ApiErrorResponse> response,
            int expectedStatus,
            ApiErrorCode expectedCode
    ) {

        assertEquals(
                expectedStatus,
                response.getStatusCode().value()
        );

        assertNotNull(response.getBody());

        var error = response.getBody().error();

        assertEquals(
                expectedCode.name(),
                error.code()
        );

        assertEquals(
                expectedCode.getMessage(),
                error.message()
        );

        assertEquals(
                CORRELATION_ID,
                error.correlationId()
        );

        assertEquals(
                CORRELATION_ID,
                response.getHeaders().getFirst(
                        CorrelationIdFilter.HEADER_NAME
                )
        );

        assertEquals(
                "no-store",
                response.getHeaders().getFirst(
                        HttpHeaders.CACHE_CONTROL
                )
        );
    }
}