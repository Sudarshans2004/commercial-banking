package com.commercialbanking.bankingservice.web;

import com.commercialbanking.bank.application.UnauthorizedBankAdminException;

import com.commercialbanking.bankingservice.domain.policy.ProductServicePolicyException;
import com.commercialbanking.bankingservice.domain.policy.ProductServicePreconditionFailedException;

import com.commercialbanking.common.web.ApiErrorCode;
import com.commercialbanking.common.web.ApiErrorResponse;
import com.commercialbanking.common.web.CorrelationIdFilter;

import com.commercialbanking.common.web.ResourceVersionHeaders.InvalidIfMatchException;
import com.commercialbanking.common.web.ResourceVersionHeaders.MissingIfMatchException;

import jakarta.persistence.OptimisticLockException;
import jakarta.servlet.http.HttpServletRequest;

import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.dao.QueryTimeoutException;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.core.AuthenticationException;

import org.springframework.transaction.CannotCreateTransactionException;

import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import java.util.UUID;

/**
 * Standardized HTTP exception handling for bank-owned
 * product-service compatibility management.
 *
 * Requirements:
 * FR-009 - Compatibility management.
 * FR-036 - Tenant isolation.
 * FR-037 - Concurrent update protection.
 * FR-040 - Secure authentication and session handling.
 *
 * Scoped to the compatibility controller so that
 * existing Bank and Company Administration error
 * handling remains unaffected.
 */
@RestControllerAdvice(
        assignableTypes =
                ProductServiceCompatibilityController.class
)
public class ProductServiceCompatibilityErrors {

    /**
     * Reject malformed UUIDs, JSON bodies and
     * unsupported conditional HTTP headers.
     */
    @ExceptionHandler({
            MethodArgumentTypeMismatchException.class,
            HttpMessageNotReadableException.class,
            InvalidIfMatchException.class
    })
    public ResponseEntity<ApiErrorResponse> malformedRequest(
            HttpServletRequest request
    ) {

        return error(
                ApiErrorCode.REQUEST_MALFORMED,
                request
        );
    }

    /**
     * Handles explicitly classified HTTP request
     * validation failures from the compatibility controller.
     */
    @ExceptionHandler(BankServiceRequestException.class)
    public ResponseEntity<ApiErrorResponse> requestRejected(

            BankServiceRequestException exception,

            HttpServletRequest request

    ) {

        return error(
                exception.getErrorCode(),
                request
        );
    }

    /**
     * Authentication succeeded, but the caller does
     * not possess current Bank Admin authority.
     */
    @ExceptionHandler({
            UnauthorizedBankAdminException.class,
            AccessDeniedException.class
    })
    public ResponseEntity<ApiErrorResponse> forbidden(
            HttpServletRequest request
    ) {

        return error(
                ApiErrorCode.ACTION_FORBIDDEN,
                request
        );
    }

    /**
     * Handles authentication failures arising
     * during application-level identity validation.
     */
    @ExceptionHandler(AuthenticationException.class)
    public ResponseEntity<ApiErrorResponse> unauthenticated(
            HttpServletRequest request
    ) {

        return error(
                ApiErrorCode.AUTHENTICATION_REQUIRED,
                request
        );
    }

    /**
     * Converts compatibility parent-policy failures
     * into the approved HTTP error classifications.
     *
     * Missing and foreign-bank resources deliberately
     * receive the same response.
     */
    @ExceptionHandler(ProductServicePolicyException.class)
    public ResponseEntity<ApiErrorResponse> parentRejected(

            ProductServicePolicyException exception,

            HttpServletRequest request

    ) {

        ApiErrorCode code = switch (exception.getReason()) {

            case RESOURCE_NOT_FOUND ->
                    ApiErrorCode.RESOURCE_NOT_FOUND;

            case INACTIVE_PARENT ->
                    ApiErrorCode.STATE_CONFLICT;

            case UNSUPPORTED_SCOPE ->
                    ApiErrorCode.VALIDATION_FAILED;
        };

        return error(
                code,
                request
        );
    }

    /**
     * Handles failed conditional mutation requests
     * and concurrent persistence-version conflicts.
     *
     * Never disclose the current resource version
     * through an unauthorized error response.
     */
    @ExceptionHandler({
            ProductServicePreconditionFailedException.class,
            OptimisticLockException.class,
            OptimisticLockingFailureException.class
    })
    public ResponseEntity<ApiErrorResponse> preconditionFailed(
            HttpServletRequest request
    ) {

        return error(
                ApiErrorCode.PRECONDITION_FAILED,
                request
        );
    }

    /**
     * Neither a valid creation precondition nor an
     * update precondition was supplied.
     */
    @ExceptionHandler(MissingIfMatchException.class)
    public ResponseEntity<ApiErrorResponse> preconditionRequired(
            HttpServletRequest request
    ) {

        return error(
                ApiErrorCode.PRECONDITION_REQUIRED,
                request
        );
    }

    /**
     * Required database or authentication infrastructure
     * could not safely complete the operation.
     *
     * Fail closed without exposing SQL statements,
     * connection details or identity-provider data.
     */
    @ExceptionHandler({
            AuthenticationServiceException.class,
            DataAccessResourceFailureException.class,
            CannotCreateTransactionException.class,
            CannotAcquireLockException.class,
            QueryTimeoutException.class
    })
    public ResponseEntity<ApiErrorResponse> unavailable(
            HttpServletRequest request
    ) {

        return error(
                ApiErrorCode.DEPENDENCY_UNAVAILABLE,
                request
        );
    }

    /**
     * Builds the existing standardized error envelope.
     *
     * Exception messages are deliberately excluded
     * because they may contain internal implementation
     * details or protected resource information.
     */
    private ResponseEntity<ApiErrorResponse> error(

            ApiErrorCode code,

            HttpServletRequest request

    ) {

        String correlationId =
                resolveCorrelationId(request);

        return ResponseEntity

                .status(code.getStatus())

                .cacheControl(CacheControl.noStore())

                .header(
                        CorrelationIdFilter.HEADER_NAME,
                        correlationId
                )

                .body(
                        ApiErrorResponse.of(
                                code,
                                correlationId
                        )
                );
    }

    /**
     * Reuses the trusted correlation identifier
     * established by the existing shared filter.
     *
     * Generates a defensive fallback when no valid
     * correlation identifier is available.
     */
    private String resolveCorrelationId(
            HttpServletRequest request
    ) {

        Object existing = request.getAttribute(
                CorrelationIdFilter.ATTRIBUTE_NAME
        );

        if (existing instanceof String value
                && value.length() == 36) {

            try {

                UUID parsed = UUID.fromString(value);

                if (parsed.toString()
                        .equalsIgnoreCase(value)) {

                    return value;
                }

            } catch (IllegalArgumentException ignored) {

                // Invalid correlation metadata is
                // replaced with a server-generated UUID.
            }
        }

        String correlationId =
                UUID.randomUUID().toString();

        request.setAttribute(

                CorrelationIdFilter.ATTRIBUTE_NAME,

                correlationId
        );

        return correlationId;
    }
}