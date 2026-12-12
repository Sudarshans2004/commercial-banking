package com.commercialbanking.bankingservice.application;

import com.commercialbanking.bankingservice.web.dto.BankServiceResponse;

import java.util.List;

/**
 * Internal result of bank service catalog pagination.
 *
 * The controller converts this result into the
 * existing shared ApiResponse.Paged envelope.
 */
public record BankServiceCatalogPage(

        List<BankServiceResponse> data,

        String nextCursor,

        int pageSize

) {

    public BankServiceCatalogPage {

        data = List.copyOf(data);
    }
}