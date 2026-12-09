package com.commercialbanking.account.web;

import com.commercialbanking.account.application.BankAccountNotFoundException;
import com.commercialbanking.account.application.InvalidCompanyAccountLinkCommandException;

import com.commercialbanking.account.domain.policy.AccountLinkPolicyException;

import com.commercialbanking.bank.application.CompanyNotFoundException;
import com.commercialbanking.bank.application.UnauthorizedBankAdminException;

import com.commercialbanking.common.idempotency.IdempotencyConflictException;

import com.commercialbanking.common.web.ApiErrorCode;
import com.commercialbanking.common.web.ApiErrorResponseWriter;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.converter.HttpMessageNotReadableException;

import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import java.io.IOException;

/**
 * Safe, controller-specific error mapping.
 * Never exposes internal database or ownership information.
 */
@RestControllerAdvice(
        assignableTypes = CompanyAccountLinkCreationController.class
)
public class CompanyAccountLinkCreationErrors {

    private final ApiErrorResponseWriter writer;

    public CompanyAccountLinkCreationErrors(
            ApiErrorResponseWriter writer
    ) {
        this.writer = writer;
    }

    @ExceptionHandler({
            CompanyAccountLinkCreationController
                    .MalformedRequestException.class,
            MethodArgumentTypeMismatchException.class,
            HttpMessageNotReadableException.class
    })
    public void malformed(
            HttpServletRequest request,
            HttpServletResponse response
    ) throws IOException {

        writer.write(
                request, response,
                ApiErrorCode.REQUEST_MALFORMED
        );
    }

    @ExceptionHandler(InvalidCompanyAccountLinkCommandException.class)
    public void invalidCommand(
            HttpServletRequest request,
            HttpServletResponse response
    ) throws IOException {

        writer.write(
                request, response,
                ApiErrorCode.VALIDATION_FAILED
        );
    }

    @ExceptionHandler(UnauthorizedBankAdminException.class)
    public void forbidden(
            HttpServletRequest request,
            HttpServletResponse response
    ) throws IOException {

        writer.write(
                request, response,
                ApiErrorCode.ACTION_FORBIDDEN
        );
    }

    // Missing and foreign resources receive identical safe responses.
    @ExceptionHandler({
            CompanyNotFoundException.class,
            BankAccountNotFoundException.class
    })
    public void notFound(
            HttpServletRequest request,
            HttpServletResponse response
    ) throws IOException {

        writer.write(
                request, response,
                ApiErrorCode.RESOURCE_NOT_FOUND
        );
    }

    @ExceptionHandler(IdempotencyConflictException.class)
    public void idempotencyConflict(
            HttpServletRequest request,
            HttpServletResponse response
    ) throws IOException {

        writer.write(
                request, response,
                ApiErrorCode.STATE_CONFLICT
        );
    }

    @ExceptionHandler(AccountLinkPolicyException.class)
    public void policyFailure(
            AccountLinkPolicyException exception,
            HttpServletRequest request,
            HttpServletResponse response
    ) throws IOException {

        // Use controlled failure categories, not exception messages.
        ApiErrorCode code = switch (exception.getFailure()) {

            case RESOURCE_NOT_FOUND ->
                    ApiErrorCode.RESOURCE_NOT_FOUND;

            case COMPANY_NOT_LINKABLE,
                 ACCOUNT_NOT_ACTIVE,
                 PRODUCT_NOT_ACTIVE,
                 LIVE_LINK_EXISTS ->
                    ApiErrorCode.STATE_CONFLICT;
        };

        writer.write(request, response, code);
    }

    @ExceptionHandler(DataAccessResourceFailureException.class)
    public void dependencyUnavailable(
            HttpServletRequest request,
            HttpServletResponse response
    ) throws IOException {

        writer.write(
                request, response,
                ApiErrorCode.DEPENDENCY_UNAVAILABLE
        );
    }
}