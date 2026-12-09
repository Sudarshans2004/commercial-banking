package com.commercialbanking.account.web;

import com.commercialbanking.account.application.CompanyAccountLinkLifecycleConflictException;
import com.commercialbanking.account.application.CompanyAccountLinkNotFoundException;
import com.commercialbanking.account.application.InvalidCompanyAccountLinkCommandException;

import com.commercialbanking.bank.application.CompanyNotFoundException;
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
 * Controller-specific withdrawal error mapping.
 *
 * Never expose internal exception messages or foreign
 * company and account information.
 */
@RestControllerAdvice(
        assignableTypes = CompanyAccountLinkWithdrawalController.class
)
public class CompanyAccountLinkWithdrawalErrors {

    private final ApiErrorResponseWriter writer;

    public CompanyAccountLinkWithdrawalErrors(
            ApiErrorResponseWriter writer
    ) {
        this.writer = writer;
    }

    @ExceptionHandler({
            CompanyAccountLinkWithdrawalController
                    .MalformedRequestException.class,

            ResourceVersionHeaders.InvalidIfMatchException.class,

            HttpMessageNotReadableException.class,

            MethodArgumentTypeMismatchException.class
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

    @ExceptionHandler(
            ResourceVersionHeaders.MissingIfMatchException.class
    )
    public void missingPrecondition(
            HttpServletRequest request,
            HttpServletResponse response
    ) throws IOException {

        writer.write(
                request, response,
                ApiErrorCode.PRECONDITION_REQUIRED
        );
    }

    @ExceptionHandler({
            OptimisticLockException.class,
            OptimisticLockingFailureException.class
    })
    public void staleVersion(
            HttpServletRequest request,
            HttpServletResponse response
    ) throws IOException {

        writer.write(
                request, response,
                ApiErrorCode.PRECONDITION_FAILED
        );
    }

    @ExceptionHandler(
            InvalidCompanyAccountLinkCommandException.class
    )
    public void invalidCommand(
            HttpServletRequest request,
            HttpServletResponse response
    ) throws IOException {

        writer.write(
                request, response,
                ApiErrorCode.VALIDATION_FAILED
        );
    }

    @ExceptionHandler(
            UnauthorizedBankAdminException.class
    )
    public void forbidden(
            HttpServletRequest request,
            HttpServletResponse response
    ) throws IOException {

        writer.write(
                request, response,
                ApiErrorCode.ACTION_FORBIDDEN
        );
    }

    @ExceptionHandler({
            CompanyNotFoundException.class,
            CompanyAccountLinkNotFoundException.class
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

    @ExceptionHandler(
            CompanyAccountLinkLifecycleConflictException.class
    )
    public void lifecycleConflict(
            HttpServletRequest request,
            HttpServletResponse response
    ) throws IOException {

        writer.write(
                request, response,
                ApiErrorCode.STATE_CONFLICT
        );
    }

    @ExceptionHandler(
            DataAccessResourceFailureException.class
    )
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