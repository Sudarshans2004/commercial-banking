package com.commercialbanking.account.web;

import com.commercialbanking.account.application.AccountTypeNotFoundException;
import com.commercialbanking.account.application.DuplicateAccountTypeException;
import com.commercialbanking.account.application.InvalidAccountTypeCommandException;
import com.commercialbanking.account.application.InvalidAccountTypeQueryException;

import com.commercialbanking.account.domain.AccountTypeFamily;
import com.commercialbanking.account.domain.AccountTypeStatus;
import com.commercialbanking.account.domain.policy.AccountProductTransitionException;

import com.commercialbanking.bank.application.UnauthorizedBankAdminException;

import com.commercialbanking.common.idempotency.IdempotencyConflictException;

import com.commercialbanking.common.web.ApiErrorCode;
import com.commercialbanking.common.web.ApiErrorResponse;
import com.commercialbanking.common.web.CorrelationIdFilter;
import com.commercialbanking.common.web.ResourceVersionHeaders;

import jakarta.persistence.OptimisticLockException;
import jakarta.servlet.http.HttpServletRequest;

import org.springframework.dao.OptimisticLockingFailureException;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;

import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import tools.jackson.databind.exc.InvalidFormatException;

import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Centralized HTTP exception handling for the
 * Account Product Catalog APIs.
 *
 * Implements the standard error response conventions
 * defined in Architecture Phase 5, Section 2.5.
 *
 * Related requirements:
 * FR-002, FR-036, FR-037, FR-038 and FR-041.
 *
 * This advice is deliberately restricted to the
 * AccountTypeController so other modules retain
 * their existing exception handling contracts.
 */
@RestControllerAdvice(
        assignableTypes = AccountTypeController.class
)
public class AccountTypeErrors {

    /*
     * Only known public DTO fields may appear in validation
     * responses. Internal object paths and rejected values
     * must never be exposed.
     */
    private static final Set<String> PUBLIC_FIELDS =
            Set.of(
                    "productCode",
                    "family",
                    "displayName",
                    "interestBearing",
                    "status",
                    "reason"
            );

    /**
     * Handles malformed queries, invalid headers and
     * path/query parameter conversion failures.
     *
     * Examples:
     * - Invalid cursor
     * - Missing or invalid Idempotency-Key
     * - Malformed If-Match
     * - Invalid product UUID
     */
    @ExceptionHandler({
            InvalidAccountTypeQueryException.class,
            InvalidIdempotencyKeyException.class,
            ResourceVersionHeaders.InvalidIfMatchException.class,
            MethodArgumentTypeMismatchException.class
    })
    public ResponseEntity<ApiErrorResponse> handleMalformedRequest(
            HttpServletRequest request
    ) {

        return respond(
                ApiErrorCode.REQUEST_MALFORMED,
                request
        );
    }

    /**
     * The caller has authenticated successfully but
     * does not possess active local Bank Admin authority.
     */
    @ExceptionHandler(
            UnauthorizedBankAdminException.class
    )
    public ResponseEntity<ApiErrorResponse> handleForbidden(
            HttpServletRequest request
    ) {

        return respond(
                ApiErrorCode.ACTION_FORBIDDEN,
                request
        );
    }

    /**
     * Conceal whether a requested product exists
     * outside the authenticated administrator's bank.
     *
     * Missing and foreign-bank products receive the
     * same HTTP status, code and safe message.
     */
    @ExceptionHandler(
            AccountTypeNotFoundException.class
    )
    public ResponseEntity<ApiErrorResponse> handleNotFound(
            HttpServletRequest request
    ) {

        return respond(
                ApiErrorCode.RESOURCE_NOT_FOUND,
                request
        );
    }

    /**
     * Handles known business conflicts.
     *
     * Examples:
     * - Duplicate product code or display name
     * - Attempt to reactivate a retired product
     * - Reuse of an idempotency key with a different command
     */
    @ExceptionHandler({
            DuplicateAccountTypeException.class,
            AccountProductTransitionException.class,
            IdempotencyConflictException.class
    })
    public ResponseEntity<ApiErrorResponse> handleConflict(
            HttpServletRequest request
    ) {

        return respond(
                ApiErrorCode.STATE_CONFLICT,
                request
        );
    }

    /**
     * Handles stale If-Match versions and concurrent
     * updates detected during database persistence.
     *
     * Both explicit JPA optimistic locking errors and
     * Spring-translated optimistic locking errors map to 412.
     */
    @ExceptionHandler({
            OptimisticLockException.class,
            OptimisticLockingFailureException.class
    })
    public ResponseEntity<ApiErrorResponse> handleStaleVersion(
            HttpServletRequest request
    ) {

        return respond(
                ApiErrorCode.PRECONDITION_FAILED,
                request
        );
    }

    /**
     * An update request cannot proceed without
     * the required resource version precondition.
     */
    @ExceptionHandler(
            ResourceVersionHeaders.MissingIfMatchException.class
    )
    public ResponseEntity<ApiErrorResponse> handleMissingIfMatch(
            HttpServletRequest request
    ) {

        return respond(
                ApiErrorCode.PRECONDITION_REQUIRED,
                request
        );
    }

    /**
     * Handles known semantic validation errors raised
     * by the application command validation.
     *
     * Do not expose the original exception message.
     */
    @ExceptionHandler(
            InvalidAccountTypeCommandException.class
    )
    public ResponseEntity<ApiErrorResponse> handleInvalidCommand(
            HttpServletRequest request
    ) {

        return respond(
                ApiErrorCode.VALIDATION_FAILED,
                request
        );
    }

    /**
     * Handles Jakarta Bean Validation failures raised
     * when the controller validates a request DTO.
     *
     * Return only safe field names and stable error codes.
     * Never include rejected values or internal messages.
     */
    @ExceptionHandler(
            MethodArgumentNotValidException.class
    )
    public ResponseEntity<ApiErrorResponse> handleValidationFailure(
            MethodArgumentNotValidException exception,
            HttpServletRequest request
    ) {

        List<ApiErrorResponse.FieldError> fieldErrors =
                exception.getBindingResult()

                        .getAllErrors()

                        .stream()

                        .map(error -> {

                            if (error instanceof
                                    org.springframework.validation.FieldError
                                            fieldError) {

                                return safeFieldName(
                                        fieldError.getField()
                                );
                            }

                            // Object-level validation failures
                            // relate to the overall request.
                            return "request";
                        })

                        .distinct()

                        // Deterministic ordering keeps error
                        // responses consistent across requests.
                        .sorted(Comparator.naturalOrder())

                        .map(field ->
                                new ApiErrorResponse.FieldError(
                                        field,
                                        ApiErrorCode
                                                .VALIDATION_FAILED
                                                .name()
                                )
                        )

                        .toList();

        return respond(
                ApiErrorCode.VALIDATION_FAILED,
                request,
                fieldErrors
        );
    }

    /**
     * Distinguishes malformed JSON from unsupported
     * account product enum values.
     *
     * Malformed JSON returns 400.
     * Unsupported product families and statuses return 422.
     */
    @ExceptionHandler(
            HttpMessageNotReadableException.class
    )
    public ResponseEntity<ApiErrorResponse> handleUnreadableBody(
            HttpMessageNotReadableException exception,
            HttpServletRequest request
    ) {

        // Jackson rejects unknown enum values before
        // Jakarta Bean Validation can validate the DTO.
        Throwable cause = exception.getCause();

        if (cause instanceof InvalidFormatException invalidFormat) {

            Class<?> targetType =
                    invalidFormat.getTargetType();

            if (AccountTypeFamily.class.equals(targetType)) {

                return invalidEnumResponse(
                        "family",
                        request
                );
            }

            if (AccountTypeStatus.class.equals(targetType)) {

                return invalidEnumResponse(
                        "status",
                        request
                );
            }
        }

        // Syntax errors and other request-body conversion
        // failures are malformed requests.
        return respond(
                ApiErrorCode.REQUEST_MALFORMED,
                request
        );
    }

    /**
     * Produces safe validation details for unsupported
     * product enum values.
     */
    private ResponseEntity<ApiErrorResponse> invalidEnumResponse(
            String field,
            HttpServletRequest request
    ) {

        return respond(
                ApiErrorCode.VALIDATION_FAILED,
                request,
                List.of(
                        new ApiErrorResponse.FieldError(
                                field,
                                ApiErrorCode
                                        .VALIDATION_FAILED
                                        .name()
                        )
                )
        );
    }

    /**
     * Prevents internal Java property names from becoming
     * part of the public validation response.
     */
    private String safeFieldName(String field) {

        return PUBLIC_FIELDS.contains(field)
                ? field
                : "request";
    }

    /**
     * Creates a standard response without field details.
     */
    private ResponseEntity<ApiErrorResponse> respond(
            ApiErrorCode errorCode,
            HttpServletRequest request
    ) {

        return respond(
                errorCode,
                request,
                List.of()
        );
    }

    /**
     * Builds every error response using the existing
     * shared error DTO and correlation ID conventions.
     */
    private ResponseEntity<ApiErrorResponse> respond(
            ApiErrorCode errorCode,
            HttpServletRequest request,
            List<ApiErrorResponse.FieldError> fieldErrors
    ) {

        String correlationId =
                resolveCorrelationId(request);

        ApiErrorResponse response =
                ApiErrorResponse.of(
                        errorCode,
                        correlationId,
                        fieldErrors
                );

        return ResponseEntity

                .status(errorCode.getStatus())

                // Prevent banking error responses from
                // being stored by browsers or proxies.
                .cacheControl(CacheControl.noStore())

                // Preserve consistency between the
                // response header and response body.
                .header(
                        CorrelationIdFilter.HEADER_NAME,
                        correlationId
                )

                .body(response);
    }

    /**
     * Reuses the request correlation ID established
     * by the existing CorrelationIdFilter.
     *
     * The fallback matches the existing shared
     * ApiErrorResponseWriter behavior.
     */
    private String resolveCorrelationId(
            HttpServletRequest request
    ) {

        Object attribute = request.getAttribute(
                CorrelationIdFilter.ATTRIBUTE_NAME
        );

        if (attribute instanceof String correlationId
                && !correlationId.isBlank()) {

            return correlationId;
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