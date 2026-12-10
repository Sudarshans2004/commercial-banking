
package com.commercialbanking.account.web;

import com.commercialbanking.account.application.InvalidCompanyAccountLinkQueryException;

import com.commercialbanking.bank.application.CompanyNotFoundException;
import com.commercialbanking.bank.application.UnauthorizedBankAdminException;

import com.commercialbanking.common.web.ApiErrorCode;
import com.commercialbanking.common.web.ApiErrorResponseWriter;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.dao.DataAccessResourceFailureException;

import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import java.io.IOException;

/**
 * Standard exception mapping for company account
 * link listing.
 *
 * Scoped exclusively to the listing controller so
 * existing Bank Administration and account maintenance
 * exception handlers remain unaffected.
 *
 * Internal exception messages must never be returned
 * to external callers.
 *
 * Related requirements:
 * FR-036 and architecture Section 2.5.
 */
@RestControllerAdvice(
        assignableTypes = CompanyAccountLinkListController.class
)
public class CompanyAccountLinkListErrors {

    private final ApiErrorResponseWriter responseWriter;

    public CompanyAccountLinkListErrors(
            ApiErrorResponseWriter responseWriter
    ) {

        this.responseWriter = responseWriter;
    }

    /**
     * Maps malformed UUIDs, query parameters and
     * continuation cursors to the shared HTTP 400 response.
     */
    @ExceptionHandler({

            InvalidCompanyAccountLinkQueryException.class,

            MethodArgumentTypeMismatchException.class

    })
    public void malformedRequest(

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
     * A valid identity without current Bank Admin
     * authority must not access company account links.
     */
    @ExceptionHandler(
            UnauthorizedBankAdminException.class
    )
    public void forbidden(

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
     * Unknown and foreign-bank companies must produce
     * the same safe resource-not-found response.
     *
     * Do not expose the company identifier or original
     * exception message in the response.
     */
    @ExceptionHandler(
            CompanyNotFoundException.class
    )
    public void resourceNotFound(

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
     * A recognized database dependency failure must
     * not be represented as an empty successful page.
     *
     * Return a safe HTTP 503 response without exposing
     * SQL statements, credentials or connection details.
     */
    @ExceptionHandler(
            DataAccessResourceFailureException.class
    )
    public void dependencyUnavailable(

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
