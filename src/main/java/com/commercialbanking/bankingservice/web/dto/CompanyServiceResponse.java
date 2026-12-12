package com.commercialbanking.bankingservice.web.dto;

import com.commercialbanking.bankingservice.domain.BankServiceCode;
import com.commercialbanking.bankingservice.domain.BankServiceScope;
import com.commercialbanking.bankingservice.domain.BankServiceStatus;
import com.commercialbanking.bankingservice.domain.CompanyServiceStatus;

import java.time.Instant;
import java.util.UUID;

/**
 * Administrative view of one company service association.
 *
 * Stored company provisioning status and bank catalog
 * status are deliberately exposed separately.
 *
 * This response is not an effective user authorization
 * decision.
 */
public record CompanyServiceResponse(

        UUID id,

        UUID companyId,

        UUID serviceId,

        BankServiceCode serviceCode,

        String displayName,

        BankServiceScope scope,

        CompanyServiceStatus status,

        BankServiceStatus bankServiceStatus,

        Instant createdAt,

        Instant updatedAt,

        Long version,

        long epoch

) {
}