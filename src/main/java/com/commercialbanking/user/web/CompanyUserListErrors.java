package com.commercialbanking.user.web;

import com.commercialbanking.user.application.CompanyUserListException;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.dao.DataAccessException;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
// Custom business exception introduced in D2.2.
import com.commercialbanking.user.application.MemberCommandException;

// Handles database constraint violations, such as duplicate usernames.
import org.springframework.dao.DataIntegrityViolationException;

// Handles malformed JSON or request body deserialization failures.
import org.springframework.http.converter.HttpMessageNotReadableException;
import com.commercialbanking.common.web.CorrelationIdFilter;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;

import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import org.springframework.transaction.TransactionException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Centralized exception handling for company user administration.
 *
 * Supports user listing, creation, detail retrieval
 * and contact profile maintenance.
 *
 * Restricted to company user administration controllers
 * to avoid interfering with other modules' error handling.
 *
 * All supported business failures use a consistent
 * error response structure and request correlation ID.
 */
@RestControllerAdvice(assignableTypes = {
        CompanyUserListController.class,
        CompanyUserMemberController.class,
        ProfileController.class,
        InvitationController.class

})
public class CompanyUserListErrors {
    private static final Logger log =
            LoggerFactory.getLogger(
                    CompanyUserListErrors.class
            );
    /**
     * Converts D2.2 business exceptions into standardized
     * HTTP error responses.
     *
     * The application service determines the error status,
     * code and safe message according to the failed business rule.
     */
    @ExceptionHandler(MemberCommandException.class)
    ResponseEntity<Failure> memberError(
            MemberCommandException exception,
            HttpServletRequest request) {

        // Reuse the existing error response builder so D2.1
        // and D2.2 follow the same response structure.
        return error(
                exception.getStatus(),
                exception.getCode(),
                exception.getMessage(),
                request
        );
    }
    @ExceptionHandler(CompanyUserListException.class)
    ResponseEntity<Failure> listError(CompanyUserListException exception, HttpServletRequest request) {
        return error(exception.getStatus(), exception.getCode(), exception.getMessage(), request);
    }

    /**
     * Handles authentication failures occurring inside
     * company user administration operations.
     *
     * Preserve the authentication behavior established
     * by the shared SecurityAuthenticationEntryPoint.
     */
    @ExceptionHandler(AuthenticationException.class)
    ResponseEntity<Failure> unauthenticated(
            AuthenticationException exception,
            HttpServletRequest request) {

        // An unavailable authentication dependency does
        // not necessarily mean the user's token is invalid.
        if (exception instanceof AuthenticationServiceException) {

            return error(
                    503,
                    "DEPENDENCY_UNAVAILABLE",
                    "A required service is temporarily unavailable.",
                    request
            );
        }

        // Preserve the shared malformed bearer request response.
        if (exception instanceof OAuth2AuthenticationException oauth
                && "invalid_request".equals(
                oauth.getError().getErrorCode())) {

            return error(
                    400,
                    "REQUEST_MALFORMED",
                    "The request is malformed.",
                    request,
                    "Bearer error=\"invalid_request\""
            );
        }

        // Distinguish an invalid or inactive token from
        // a request that has no authenticated identity.
        String challenge =
                exception instanceof InvalidBearerTokenException
                        ? "Bearer error=\"invalid_token\""
                        : "Bearer";

        return error(
                401,
                "AUTHENTICATION_REQUIRED",
                "Authentication is required.",
                request,
                challenge
        );
    }

    @ExceptionHandler(AccessDeniedException.class)
    ResponseEntity<Failure> forbidden(HttpServletRequest request) {
        return error(403, "ACTION_FORBIDDEN", "This action is forbidden.", request);
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    ResponseEntity<Failure> malformed(HttpServletRequest request) {
        return error(400, "REQUEST_MALFORMED", "Invalid list parameters or cursor.", request);
    }

    @ExceptionHandler(DataAccessException.class)
    ResponseEntity<Failure> unavailable(HttpServletRequest request) {
        return error(503, "DEPENDENCY_UNAVAILABLE", "Member information is unavailable.", request);
    }
    /**
     * Handles invalid JSON and request body conversion failures.
     *
     * This includes malformed JSON and unsupported request
     * fields rejected during DTO deserialization.
     */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<Failure> invalidBody(
            HttpServletRequest request) {

        // Return a safe, generic message instead of exposing
        // internal Jackson parsing errors to the client.
        return error(
                400,
                "REQUEST_MALFORMED",
                "Invalid request body.",
                request
        );
    }
    /**
     * Handles database integrity violations raised during
     * company user administration.
     *
     * Only the known username uniqueness violation is
     * exposed as a business conflict. Unexpected database
     * integrity failures receive a generic safe response.
     */
    @ExceptionHandler(DataIntegrityViolationException.class)
    ResponseEntity<Failure> integrity(
            DataIntegrityViolationException exception,
            HttpServletRequest request) {

        // Spring may wrap Hibernate and PostgreSQL exceptions.
        // Traverse the cause chain to locate the actual
        // database constraint violation.
        for (Throwable cause = exception;
             cause != null;
             cause = cause.getCause()) {

            // Identify the specific Hibernate constraint exception
            // and verify the database constraint by its exact name.
            // Classify the failure as a username conflict only when
            // PostgreSQL reports a unique constraint violation AND
            // the violated constraint is the known username index.
            if (cause instanceof
                    org.hibernate.exception.ConstraintViolationException violation

                    && "23505".equals(violation.getSQLState())

                    && "uq_company_user_username_ci"
                    .equals(violation.getConstraintName())) {

                // The username already exists within this company.
                // Return a business conflict rather than exposing
                // internal SQL or PostgreSQL error details.
                return error(
                        409,
                        "STATE_CONFLICT",
                        "Username is already in use in this company.",
                        request
                );
            }
        }

        // Unknown integrity violations must not be incorrectly
        // reported as duplicate username conflicts.
        // Return a safe dependency error.
        return error(
                503,
                "DEPENDENCY_UNAVAILABLE",
                "Member administration is unavailable.",
                request
        );
    }

    /**
     * Builds a standard company administration error
     * without an authentication challenge.
     */
    private ResponseEntity<Failure> error(
            int status,
            String code,
            String message,
            HttpServletRequest request) {

        return error(
                status,
                code,
                message,
                request,
                null
        );
    }
    /**
     * Handles failures in transaction creation, execution
     * or completion without exposing infrastructure details.
     */
    @ExceptionHandler(TransactionException.class)
    ResponseEntity<Failure> transactionUnavailable(
            HttpServletRequest request) {

        // Correlation ID is available through the shared
        // request tracing infrastructure.
        log.error(
                "Company user administration encountered "
                        + "a transaction infrastructure failure"
        );

        return error(
                503,
                "DEPENDENCY_UNAVAILABLE",
                "Member administration is unavailable.",
                request
        );
    }


    /**
     * Builds a consistent error response with optional
     * authentication challenge and explicit cache protection.
     */
    private ResponseEntity<Failure> error(
            int status,
            String code,
            String message,
            HttpServletRequest request,
            String authenticationChallenge) {

        // Reuse the correlation ID established by
        // the shared infrastructure.
        String correlationId =
                CompanyUserListController.correlationId(request);

        var response = ResponseEntity.status(status)

                // Banking error responses should not be cached.
                .cacheControl(CacheControl.noStore())

                // Maintain traceability in both HTTP headers
                // and the JSON error response.
                .header(
                        CorrelationIdFilter.HEADER_NAME,
                        correlationId
                );

        // Include a bearer challenge only when appropriate.
        if (authenticationChallenge != null) {

            response.header(
                    HttpHeaders.WWW_AUTHENTICATE,
                    authenticationChallenge
            );
        }

        // Return only the standardized safe error information.
        return response.body(
                new Failure(
                        new Detail(
                                code,
                                message,
                                correlationId
                        )
                )
        );
    }

    public record Failure(Detail error) {}
    public record Detail(String code, String message, String correlationId) {}
}
