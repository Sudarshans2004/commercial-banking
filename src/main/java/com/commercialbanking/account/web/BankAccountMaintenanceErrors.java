package com.commercialbanking.account.web;

import com.commercialbanking.account.application.BankAccountLifecycleConflictException;
import com.commercialbanking.account.application.BankAccountNotFoundException;
import com.commercialbanking.account.application.InvalidBankAccountMaintenanceException;

import com.commercialbanking.bank.application.UnauthorizedBankAdminException;

import com.commercialbanking.common.web.ApiErrorCode;
import com.commercialbanking.common.web.ApiErrorResponseWriter;
import com.commercialbanking.common.web.ResourceVersionHeaders;

import jakarta.persistence.OptimisticLockException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import java.io.IOException;

/**
 * Centralized HTTP exception handling for source
 * bank account maintenance.
 *
 * Uses the shared API error contract instead of
 * exposing internal exception messages.
 *
 * Scoped exclusively to BankAccountMaintenanceController
 * to preserve other banking API error mappings.
 *
 * Related requirements:
 * FR-025 - Account lifecycle.
 * FR-036 - Tenant isolation.
 * FR-037 - Concurrent updates.
 * FR-038 - Audit integrity.
 *
 * Architecture: A04 and Section 2.5.
 */
@RestControllerAdvice(
        assignableTypes = BankAccountMaintenanceController.class
)
public class BankAccountMaintenanceErrors {

    private final ApiErrorResponseWriter responseWriter;

    public BankAccountMaintenanceErrors(
            ApiErrorResponseWriter responseWriter
    ) {

        this.responseWriter = responseWriter;
    }

    /**
     * HTTP 400:
     *
     * Reject malformed JSON, malformed version headers,
     * missing request bodies and invalid path identifiers.
     *
     * Never expose parser details or raw client input.
     */
    @ExceptionHandler({

            BankAccountMaintenanceController
                    .MalformedBodyException.class,

            ResourceVersionHeaders
                    .InvalidIfMatchException.class,

            HttpMessageNotReadableException.class,

            MethodArgumentTypeMismatchException.class

    })
    public void handleMalformedRequest(

            HttpServletRequest request,

            HttpServletResponse response

    ) throws IOException {

        responseWriter.write(
                request,
                response,
                ApiErrorCode.REQUEST_MALFORMED
        );
    }

    /**
     * HTTP 403:
     *
     * A valid Bank Staff token does not automatically
     * establish active local Bank Admin authority.
     */
    @ExceptionHandler(
            UnauthorizedBankAdminException.class
    )
    public void handleForbidden(

            HttpServletRequest request,

            HttpServletResponse response

    ) throws IOException {

        responseWriter.write(
                request,
                response,
                ApiErrorCode.ACTION_FORBIDDEN
        );
    }

    /**
     * HTTP 404:
     *
     * Unknown accounts and foreign-bank accounts
     * must produce equivalent public responses.
     *
     * This prevents unauthorized resource discovery.
     */
    @ExceptionHandler(
            BankAccountNotFoundException.class
    )
    public void handleAccountNotFound(

            HttpServletRequest request,

            HttpServletResponse response

    ) throws IOException {

        responseWriter.write(
                request,
                response,
                ApiErrorCode.RESOURCE_NOT_FOUND
        );
    }

    /**
     * HTTP 409:
     *
     * The requested lifecycle transition conflicts
     * with the current persisted account state.
     *
     * Example: attempting to restore a CLOSED account.
     */
    @ExceptionHandler(
            BankAccountLifecycleConflictException.class
    )
    public void handleLifecycleConflict(

            HttpServletRequest request,

            HttpServletResponse response

    ) throws IOException {

        responseWriter.write(
                request,
                response,
                ApiErrorCode.STATE_CONFLICT
        );
    }

    /**
     * HTTP 412:
     *
     * Handles both explicit version mismatch detection
     * and optimistic locking failures translated by Spring.
     *
     * The client must retrieve the latest resource version
     * before attempting another maintenance operation.
     */
    @ExceptionHandler({

            OptimisticLockException.class,

            OptimisticLockingFailureException.class

    })
    public void handleStaleVersion(

            HttpServletRequest request,

            HttpServletResponse response

    ) throws IOException {

        responseWriter.write(
                request,
                response,
                ApiErrorCode.PRECONDITION_FAILED
        );
    }

    /**
     * HTTP 422:
     *
     * JSON syntax is valid, but the requested values
     * violate the account maintenance contract.
     *
     * Examples:
     * - Invalid account purpose.
     * - Unsupported status.
     * - Missing maintenance reason.
     * - Combined metadata and lifecycle changes.
     * - Unchanged metadata.
     */
    @ExceptionHandler(
            InvalidBankAccountMaintenanceException.class
    )
    public void handleValidationFailure(

            HttpServletRequest request,

            HttpServletResponse response

    ) throws IOException {

        responseWriter.write(
                request,
                response,
                ApiErrorCode.VALIDATION_FAILED
        );
    }

    /**
     * HTTP 428:
     *
     * Every account mutation requires an explicit
     * resource version through the If-Match header.
     */
    @ExceptionHandler(
            ResourceVersionHeaders
                    .MissingIfMatchException.class
    )
    public void handleMissingPrecondition(

            HttpServletRequest request,

            HttpServletResponse response

    ) throws IOException {

        responseWriter.write(
                request,
                response,
                ApiErrorCode.PRECONDITION_REQUIRED
        );
    }

    /**
     * HTTP 503:
     *
     * Handles recognized database resource failures.
     *
     * Account mutation and mandatory success auditing
     * must fail together when persistence is unavailable.
     *
     * Do not expose database connection details,
     * SQL statements or internal exception messages.
     */
    @ExceptionHandler(
            DataAccessResourceFailureException.class
    )
    public void handleDependencyUnavailable(

            HttpServletRequest request,

            HttpServletResponse response

    ) throws IOException {

        responseWriter.write(
                request,
                response,
                ApiErrorCode.DEPENDENCY_UNAVAILABLE
        );
    }
}