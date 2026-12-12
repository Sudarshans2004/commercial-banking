package com.commercialbanking.bankingservice.web.dto;

import com.commercialbanking.bankingservice.application.BankServiceCreateCommand;
import com.commercialbanking.bankingservice.domain.BankServiceCode;
import com.commercialbanking.bankingservice.domain.BankServiceScope;

import java.util.List;

/**
 * Incoming HTTP request for creating a bank-owned service.
 *
 * Requirements: FR-007, BR-007 and A05.
 *
 * Bank ownership, administrator identity, lifecycle status
 * and resource identifiers are controlled by the server.
 */
public record BankServiceCreateRequest(

        String serviceCode,

        String displayName,

        String scope,

        List<String> permissions,

        String reason

) {

    /**
     * Converts the incoming request into the existing
     * validated and canonical application command.
     *
     * Unsupported service codes and scopes are rejected
     * as semantic validation failures.
     */
    public BankServiceCreateCommand toCommand() {

        if (serviceCode == null || scope == null) {

            throw new IllegalArgumentException(
                    "Service code and scope are required"
            );
        }

        return new BankServiceCreateCommand(
                BankServiceCode.valueOf(serviceCode),
                displayName,
                BankServiceScope.valueOf(scope),
                permissions,
                reason
        );
    }
}