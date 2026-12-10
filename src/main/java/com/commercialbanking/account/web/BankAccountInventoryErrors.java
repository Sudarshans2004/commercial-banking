package com.commercialbanking.account.web;

import com.commercialbanking.account.application.InvalidBankAccountQueryException;
import com.commercialbanking.bank.application.UnauthorizedBankAdminException;
import com.commercialbanking.common.web.ApiErrorCode;
import com.commercialbanking.common.web.ApiErrorResponseWriter;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import java.io.IOException;

/**
 * Translates account inventory failures into the existing
 * shared API error contract.
 *
 * Architecture:
 * Section 2.5 - Standard error response.
 * A04 - Account inventory.
 *
 * Requirements:
 * FR-036 - Tenant isolation.
 * FR-040 - Authentication and session security.
 *
 * This advice is restricted to BankAccountInventoryController.
 * It must not change exception handling for existing Bank,
 * Account Product or Company Management endpoints.
 */
@RestControllerAdvice(
        assignableTypes = BankAccountInventoryController.class
)
@Order(Ordered.HIGHEST_PRECEDENCE)
public class BankAccountInventoryErrors {

    private final ApiErrorResponseWriter responseWriter;

    public BankAccountInventoryErrors(
            ApiErrorResponseWriter responseWriter
    ) {

        this.responseWriter = responseWriter;
    }

    /**
     * Handles malformed inventory query parameters.
     *
     * Examples:
     * - Unsupported account status or purpose.
     * - Malformed account product UUID.
     * - Invalid page size.
     * - Malformed or mismatched continuation cursor.
     *
     * Never expose submitted cursor values, search text
     * or raw exception messages in the response.
     */
    @ExceptionHandler({
            InvalidBankAccountQueryException.class,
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
     * Handles authenticated callers who lack local
     * Bank Admin authority.
     *
     * Authentication by the external identity provider
     * does not independently establish banking authority.
     *
     * Return a generic forbidden response without
     * exposing administrator or bank information.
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
     * Handles recognized persistence infrastructure failures.
     *
     * Never convert database unavailability into a successful
     * empty inventory response.
     *
     * Fail closed and return the approved safe error message.
     * SQL statements, database credentials and exception
     * details must not appear in the HTTP response.
     */
    @ExceptionHandler({
            DataAccessResourceFailureException.class,
            CannotCreateTransactionException.class
    })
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