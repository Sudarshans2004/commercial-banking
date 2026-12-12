package com.commercialbanking.bankingservice.web;

import com.commercialbanking.bank.application.UnauthorizedBankAdminException;

import com.commercialbanking.bankingservice.application.CompanyServiceNoChangeException;
import com.commercialbanking.bankingservice.domain.policy.CompanyServicePolicyException;
import com.commercialbanking.bankingservice.web.dto.CompanyServiceMutationRequest;

import com.commercialbanking.common.idempotency.IdempotencyConflictException;

import com.commercialbanking.common.web.ApiErrorCode;
import com.commercialbanking.common.web.ApiErrorResponse;
import com.commercialbanking.common.web.CorrelationIdFilter;
import com.commercialbanking.common.web.ResourceVersionHeaders.InvalidIfMatchException;
import com.commercialbanking.common.web.ResourceVersionHeaders.MissingIfMatchException;

import jakarta.persistence.OptimisticLockException;
import jakarta.servlet.http.HttpServletRequest;

import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.OptimisticLockingFailureException;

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
 * Standardized errors for company service mutations.
 *
 * Scoped exclusively to the mutation controller.
 *
 * Existing listing, account and bank-service error
 * handlers remain unchanged.
 */
@RestControllerAdvice(
        assignableTypes = CompanyServiceMutationController.class
)
public class CompanyServiceMutationErrors {

    /**
     * Classified request-body and header validation errors.
     */
    @ExceptionHandler(
            CompanyServiceMutationRequest.InvalidRequest.class
    )
    public ResponseEntity<ApiErrorResponse> invalidRequest(
            CompanyServiceMutationRequest.InvalidRequest failure,
            HttpServletRequest request
    ) {

        return error(
                failure.getErrorCode(),
                request
        );
    }

    /**
     * Invalid JSON, identifiers or conditional headers.
     */
    @ExceptionHandler({
            HttpMessageNotReadableException.class,
            MethodArgumentTypeMismatchException.class,
            InvalidIfMatchException.class
    })
    public ResponseEntity<ApiErrorResponse> malformed(
            HttpServletRequest request
    ) {

        return error(
                ApiErrorCode.REQUEST_MALFORMED,
                request
        );
    }

    /**
     * Missing mandatory optimistic version.
     */
    @ExceptionHandler(MissingIfMatchException.class)
    public ResponseEntity<ApiErrorResponse> missingVersion(
            HttpServletRequest request
    ) {

        return error(
                ApiErrorCode.PRECONDITION_REQUIRED,
                request
        );
    }

    /**
     * Prevent concurrent or stale updates from
     * overwriting committed lifecycle decisions.
     */
    @ExceptionHandler({
            OptimisticLockException.class,
            OptimisticLockingFailureException.class
    })
    public ResponseEntity<ApiErrorResponse> staleVersion(
            HttpServletRequest request
    ) {

        return error(
                ApiErrorCode.PRECONDITION_FAILED,
                request
        );
    }

    /**
     * Map classified business failures without
     * revealing foreign-tenant resource existence.
     */
    @ExceptionHandler(CompanyServicePolicyException.class)
    public ResponseEntity<ApiErrorResponse> policyFailure(
            CompanyServicePolicyException failure,
            HttpServletRequest request
    ) {

        ApiErrorCode code = switch (failure.getReason()) {

            case RESOURCE_NOT_FOUND ->
                    ApiErrorCode.RESOURCE_NOT_FOUND;

            case INVALID_COMPANY_STATUS,
                 INACTIVE_BANK_SERVICE,
                 DUPLICATE_PROVISIONING ->
                    ApiErrorCode.STATE_CONFLICT;

            case UNSUPPORTED_SERVICE_SCOPE ->
                    ApiErrorCode.VALIDATION_FAILED;
        };

        return error(code, request);
    }

    /**
     * An unchanged status is not another successful
     * lifecycle mutation.
     */
    @ExceptionHandler(CompanyServiceNoChangeException.class)
    public ResponseEntity<ApiErrorResponse> unchanged(
            HttpServletRequest request
    ) {

        return error(
                ApiErrorCode.VALIDATION_FAILED,
                request
        );
    }

    /**
     * Reject conflicting reuse of a production
     * command receipt key.
     */
    @ExceptionHandler(IdempotencyConflictException.class)
    public ResponseEntity<ApiErrorResponse> idempotencyConflict(
            HttpServletRequest request
    ) {

        return error(
                ApiErrorCode.STATE_CONFLICT,
                request
        );
    }

    /**
     * Authenticated identity without current
     * local administrator authority.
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
     * Fail closed when required infrastructure
     * cannot safely process the command.
     */
    @ExceptionHandler({
            AuthenticationServiceException.class,
            DataAccessResourceFailureException.class,
            CannotCreateTransactionException.class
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
     * Return only the standardized safe error contract.
     *
     * Never expose SQL, stack traces, raw identity data
     * or internal exception messages.
     */
    private ResponseEntity<ApiErrorResponse> error(
            ApiErrorCode code,
            HttpServletRequest request
    ) {

        Object existing = request.getAttribute(
                CorrelationIdFilter.ATTRIBUTE_NAME
        );

        String correlationId;

        if (existing instanceof String value
                && !value.isBlank()) {

            correlationId = value;

        } else {

            correlationId = UUID.randomUUID().toString();

            request.setAttribute(
                    CorrelationIdFilter.ATTRIBUTE_NAME,
                    correlationId
            );
        }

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
}