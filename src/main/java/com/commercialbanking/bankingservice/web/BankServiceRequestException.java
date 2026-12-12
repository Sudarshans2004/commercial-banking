package com.commercialbanking.bankingservice.web;

import com.commercialbanking.common.web.ApiErrorCode;

/**
 * Represents a rejected service catalog HTTP request.
 *
 * Distinguishes malformed request metadata from
 * semantically invalid business input.
 *
 * Uses existing standardized API error codes.
 */
public class BankServiceRequestException
        extends RuntimeException {

    private final ApiErrorCode errorCode;

    private BankServiceRequestException(
            ApiErrorCode errorCode,
            Throwable cause
    ) {

        super(errorCode.name(), cause);

        this.errorCode = errorCode;
    }

    /**
     * Invalid or missing HTTP request metadata.
     */
    public static BankServiceRequestException malformed() {

        return new BankServiceRequestException(
                ApiErrorCode.REQUEST_MALFORMED,
                null
        );
    }

    /**
     * Valid request syntax but unsupported business values.
     */
    public static BankServiceRequestException validation(
            Throwable cause
    ) {

        return new BankServiceRequestException(
                ApiErrorCode.VALIDATION_FAILED,
                cause
        );
    }

    public ApiErrorCode getErrorCode() {

        return errorCode;
    }
}