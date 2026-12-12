package com.commercialbanking.bankingservice.web;

import com.commercialbanking.bank.application.UnauthorizedBankAdminException;

import com.commercialbanking.bankingservice.application.CompanyServiceQueryException;
import com.commercialbanking.bankingservice.application.CompanyServiceListingUnavailableException;
import com.commercialbanking.bankingservice.domain.policy.CompanyServicePolicyException;

import com.commercialbanking.common.web.ApiErrorCode;
import com.commercialbanking.common.web.ApiErrorResponse;
import com.commercialbanking.common.web.CorrelationIdFilter;

import jakarta.servlet.http.HttpServletRequest;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.dao.DataAccessResourceFailureException;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.core.AuthenticationException;

import org.springframework.transaction.CannotCreateTransactionException;

import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import java.util.UUID;

/**
 * Standardized company service administration errors.
 *
 * Scoped to CompanyServiceController so existing
 * Bank, Account and Company APIs remain unaffected.
 */
@RestControllerAdvice(
        assignableTypes = CompanyServiceController.class
)
public class CompanyServiceErrors {

    private static final Logger LOGGER =
            LoggerFactory.getLogger(
                    CompanyServiceErrors.class
            );

    /**
     * Invalid UUIDs, lifecycle filters, pagination
     * parameters and continuation cursors.
     */
    @ExceptionHandler({
            CompanyServiceQueryException.class,
            MethodArgumentTypeMismatchException.class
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
     * The authenticated caller lacks current
     * local Bank Admin authority.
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
     * Missing and foreign-bank companies must
     * return indistinguishable responses.
     */
    @ExceptionHandler(CompanyServicePolicyException.class)
    public ResponseEntity<ApiErrorResponse> policyFailure(
            CompanyServicePolicyException failure,
            HttpServletRequest request
    ) {

        if (failure.getReason()
                == CompanyServicePolicyException
                .Reason.RESOURCE_NOT_FOUND) {

            return error(
                    ApiErrorCode.RESOURCE_NOT_FOUND,
                    request
            );
        }

        /*
         * The listing operation should not produce
         * mutation-related policy failures.
         *
         * Fail closed rather than return a misleading
         * resource-not-found response.
         */
        LOGGER.error(
                "Unexpected company service listing policy failure: {}",
                failure.getReason()
        );

        return error(
                ApiErrorCode.DEPENDENCY_UNAVAILABLE,
                request
        );
    }

    /**
     * Fail closed when required infrastructure or
     * persisted service configuration is unavailable.
     */
    @ExceptionHandler({
            CompanyServiceListingUnavailableException.class,
            AuthenticationServiceException.class,
            DataAccessResourceFailureException.class,
            CannotCreateTransactionException.class
    })
    public ResponseEntity<ApiErrorResponse> unavailable(
            HttpServletRequest request
    ) {

        String correlationId =
                resolveCorrelationId(request);

        /*
         * Record a diagnostic correlation identifier
         * without exposing tokens, SQL or banking data.
         */
        LOGGER.warn(
                "Company service listing unavailable; correlationId={}",
                correlationId
        );

        return error(
                ApiErrorCode.DEPENDENCY_UNAVAILABLE,
                request
        );
    }

    /**
     * Build the approved shared API error envelope.
     *
     * Never expose raw exception messages or
     * internal implementation details.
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

    private String resolveCorrelationId(
            HttpServletRequest request
    ) {

        Object existing = request.getAttribute(
                CorrelationIdFilter.ATTRIBUTE_NAME
        );

        if (existing instanceof String value
                && !value.isBlank()) {

            return value;
        }

        // Defensive fallback for requests without a correlation ID.
        String correlationId =
                UUID.randomUUID().toString();

        request.setAttribute(
                CorrelationIdFilter.ATTRIBUTE_NAME,
                correlationId
        );

        return correlationId;
    }
}