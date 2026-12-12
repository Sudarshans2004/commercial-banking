package com.commercialbanking.bankingservice.application;

import com.commercialbanking.bankingservice.web.dto.CompanyServiceResponse;

import java.util.List;
import java.util.Objects;

/**
 * Immutable company service listing result.
 */
public record CompanyServicePage(

        List<CompanyServiceResponse> data,

        String nextCursor,

        int pageSize

) {

    public CompanyServicePage {

        data = List.copyOf(
                Objects.requireNonNull(data)
        );

        if (pageSize < 1
                || pageSize > 100
                || data.size() > pageSize) {

            throw new IllegalArgumentException(
                    "Invalid company service page"
            );
        }
    }
}