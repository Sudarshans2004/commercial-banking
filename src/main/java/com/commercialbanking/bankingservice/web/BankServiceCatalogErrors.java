package com.commercialbanking.bankingservice.web;

import com.commercialbanking.bank.application.UnauthorizedBankAdminException;

import com.commercialbanking.bankingservice.application.BankServiceCatalogUnavailableException;
import com.commercialbanking.bankingservice.application.InvalidBankServiceQueryException;
import com.commercialbanking.bankingservice.application.DuplicateBankServiceException;

import com.commercialbanking.common.idempotency.IdempotencyConflictException;
import com.commercialbanking.bankingservice.application.BankServiceNotFoundException;

import com.commercialbanking.bankingservice.domain.policy.BankServiceTransitionException;
import com.commercialbanking.bankingservice.domain.policy.BankServiceNoChangeException;

import com.commercialbanking.common.web.ResourceVersionHeaders;

import jakarta.persistence.OptimisticLockException;

import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.converter.HttpMessageNotReadableException;
import com.commercialbanking.common.web.ApiErrorCode;
import com.commercialbanking.common.web.ApiErrorResponse;
import com.commercialbanking.common.web.CorrelationIdFilter;

import jakarta.servlet.http.HttpServletRequest;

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
 * Standardized exception handling for the bank
 * service catalog controller.
 *
 * Scoped to this controller to avoid interfering
 * with Bank, Account or Company Administration APIs.
 */
@RestControllerAdvice(
        assignableTypes = BankServiceCatalogController.class
)
public class BankServiceCatalogErrors {

    /**
     * Handles invalid filters, page sizes,
     * cursor values and parameter conversion failures.
     */
    @ExceptionHandler({
            InvalidBankServiceQueryException.class,
            MethodArgumentTypeMismatchException.class,
            HttpMessageNotReadableException.class,
            ResourceVersionHeaders.InvalidIfMatchException.class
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
     * Authentication succeeded, but the caller does not
     * possess the required local Bank Admin authority.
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
     * Fail closed when catalog data or required
     * infrastructure cannot be accessed safely.
     */
    @ExceptionHandler({
            BankServiceCatalogUnavailableException.class,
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
     * Builds the shared API error envelope.
     *
     * Never expose raw exception messages, SQL statements,
     * database constraint details or identity-provider data.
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

        // Reuse the identifier validated or generated
        // by the existing shared correlation filter.
        if (existing instanceof String value
                && !value.isBlank()) {

            return value;
        }

        // Defensive fallback if an error occurs without
        // a correlation identifier already being available.
        String correlationId =
                UUID.randomUUID().toString();

        request.setAttribute(
                CorrelationIdFilter.ATTRIBUTE_NAME,
                correlationId
        );

        return correlationId;
    }
    /**
     * Translates malformed HTTP metadata and semantic
     * service creation validation failures.
     */
    @ExceptionHandler(BankServiceRequestException.class)
    public ResponseEntity<ApiErrorResponse> invalidCreationRequest(

            BankServiceRequestException exception,

            HttpServletRequest request

    ) {

        return error(
                exception.getErrorCode(),
                request
        );
    }
    /**
     * Handles duplicate service definitions and
     * idempotency key conflicts.
     *
     * Never expose raw database constraint details,
     * key digests or retained receipt contents.
     */
    @ExceptionHandler({
            DuplicateBankServiceException.class,
            IdempotencyConflictException.class,
            BankServiceTransitionException.class
    })
    public ResponseEntity<ApiErrorResponse> creationConflict(
            HttpServletRequest request
    ) {

        return error(
                ApiErrorCode.STATE_CONFLICT,
                request
        );
    }
    /**
     * Maintenance requires an explicit resource version.
     *
     * A missing If-Match header must return HTTP 428
     * rather than permitting an unconditional update.
     */
    @ExceptionHandler(
            ResourceVersionHeaders.MissingIfMatchException.class
    )
    public ResponseEntity<ApiErrorResponse> missingPrecondition(
            HttpServletRequest request
    ) {

        return error(
                ApiErrorCode.PRECONDITION_REQUIRED,
                request
        );
    }
    /**
     * Handles explicit version precondition failures
     * and optimistic locking failures from persistence.
     *
     * Both represent a resource that can no longer
     * be safely modified using the submitted version.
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
     * Missing and foreign-bank services deliberately
     * produce the same safe response.
     *
     * Never disclose another bank's resource existence.
     */
    @ExceptionHandler(BankServiceNotFoundException.class)
    public ResponseEntity<ApiErrorResponse> serviceNotFound(
            HttpServletRequest request
    ) {

        return error(
                ApiErrorCode.RESOURCE_NOT_FOUND,
                request
        );
    }
    /**
     * Rejects maintenance commands that do not
     * change any permitted service attributes.
     */
    @ExceptionHandler(BankServiceNoChangeException.class)
    public ResponseEntity<ApiErrorResponse> unchangedMaintenance(
            HttpServletRequest request
    ) {

        return error(
                ApiErrorCode.VALIDATION_FAILED,
                request
        );
    }
}