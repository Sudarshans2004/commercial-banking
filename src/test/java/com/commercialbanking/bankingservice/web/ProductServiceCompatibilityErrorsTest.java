package com.commercialbanking.bankingservice.web;

import com.commercialbanking.bankingservice.domain.policy.ProductServicePolicyException;
import com.commercialbanking.bankingservice.domain.policy.ProductServicePolicyException.Reason;

import com.commercialbanking.common.web.ApiErrorCode;
import com.commercialbanking.common.web.ApiErrorResponse;
import com.commercialbanking.common.web.CorrelationIdFilter;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Verifies compatibility error classification
 * and the existing safe API response contract.
 *
 * Actual Spring MVC exception resolution and
 * security filters are tested separately.
 */
class ProductServiceCompatibilityErrorsTest {

    private static final String CORRELATION_ID =
            UUID.randomUUID().toString();

    private final ProductServiceCompatibilityErrors errors =
            new ProductServiceCompatibilityErrors();

    private final MockHttpServletRequest request =
            new MockHttpServletRequest();

    @BeforeEach
    void setUp() {

        request.setAttribute(

                CorrelationIdFilter.ATTRIBUTE_NAME,

                CORRELATION_ID
        );
    }

    /**
     * Reusable assertions for the standardized error
     * envelope, status and correlation information.
     */
    private void assertError(

            ApiErrorCode expected,

            ResponseEntity<ApiErrorResponse> response

    ) {

        assertEquals(

                expected.getStatus(),

                response.getStatusCode()
        );

        assertEquals(

                "no-store",

                response.getHeaders().getCacheControl()
        );

        assertEquals(

                CORRELATION_ID,

                response.getHeaders().getFirst(
                        CorrelationIdFilter.HEADER_NAME
                )
        );

        assertNotNull(response.getBody());

        var detail = response.getBody().error();

        assertEquals(

                expected.name(),

                detail.code()
        );

        assertEquals(

                expected.getMessage(),

                detail.message()
        );

        assertEquals(

                CORRELATION_ID,

                detail.correlationId()
        );
    }

    /**
     * Every parent-policy rejection must produce
     * the approved safe HTTP error classification.
     */
    @ParameterizedTest
    @EnumSource(Reason.class)
    void shouldMapParentPolicyFailures(
            Reason reason
    ) {

        ApiErrorCode expected = switch (reason) {

            case RESOURCE_NOT_FOUND ->
                    ApiErrorCode.RESOURCE_NOT_FOUND;

            case INACTIVE_PARENT ->
                    ApiErrorCode.STATE_CONFLICT;

            case UNSUPPORTED_SCOPE ->
                    ApiErrorCode.VALIDATION_FAILED;
        };

        assertError(

                expected,

                errors.parentRejected(

                        new ProductServicePolicyException(
                                reason
                        ),

                        request
                )
        );
    }

    @Test
    void shouldMapMalformedRequest() {

        assertError(

                ApiErrorCode.REQUEST_MALFORMED,

                errors.malformedRequest(request)
        );
    }

    @Test
    void shouldMapMalformedRequestException() {

        assertError(

                ApiErrorCode.REQUEST_MALFORMED,

                errors.requestRejected(

                        BankServiceRequestException
                                .malformed(),

                        request
                )
        );
    }

    /**
     * Internal validation exception details must
     * never appear in the public response.
     */
    @Test
    void shouldReturnSafeValidationError() {

        var failure =
                BankServiceRequestException.validation(

                        new IllegalArgumentException(
                                "Internal validation details"
                        )
                );

        var response =
                errors.requestRejected(
                        failure,
                        request
                );

        assertError(

                ApiErrorCode.VALIDATION_FAILED,

                response
        );

        assertFalse(

                response.getBody()
                        .error()
                        .message()
                        .contains("Internal validation details")
        );
    }

    @Test
    void shouldMapUnauthorizedAdministrator() {

        assertError(

                ApiErrorCode.ACTION_FORBIDDEN,

                errors.forbidden(request)
        );
    }

    @Test
    void shouldMapAuthenticationFailure() {

        assertError(

                ApiErrorCode.AUTHENTICATION_REQUIRED,

                errors.unauthenticated(request)
        );
    }

    /**
     * Failed persisted-state preconditions
     * must return HTTP 412.
     */
    @Test
    void shouldMapFailedPrecondition() {

        assertError(

                ApiErrorCode.PRECONDITION_FAILED,

                errors.preconditionFailed(request)
        );
    }

    /**
     * Missing conditional mutation headers
     * must return HTTP 428.
     */
    @Test
    void shouldMapMissingPrecondition() {

        assertError(

                ApiErrorCode.PRECONDITION_REQUIRED,

                errors.preconditionRequired(request)
        );
    }

    @Test
    void shouldMapDependencyFailure() {

        assertError(

                ApiErrorCode.DEPENDENCY_UNAVAILABLE,

                errors.unavailable(request)
        );
    }

    /**
     * Even without a previously established
     * correlation ID, the error response must
     * contain a consistent server-generated UUID.
     */
    @Test
    void shouldGenerateMissingCorrelationId() {

        request.removeAttribute(
                CorrelationIdFilter.ATTRIBUTE_NAME
        );

        var response =
                errors.malformedRequest(request);

        assertNotNull(response.getBody());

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
}