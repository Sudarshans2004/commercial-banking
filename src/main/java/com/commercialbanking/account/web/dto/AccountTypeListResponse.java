package com.commercialbanking.account.web.dto;

import java.util.List;
import java.util.Objects;

/**
 * Paginated response DTO for the bank-owned account
 * product catalog.
 *
 * Contains authorized product records and opaque
 * continuation cursor information.
 *
 * The application service must apply authenticated bank
 * scope and status filters before selecting page records.
 *
 * Related requirements: FR-002 and shared API
 * pagination conventions.
 */
public record AccountTypeListResponse(

        List<AccountTypeResponse> data,
        PageMetadata page

) {

    /**
     * Creates an immutable snapshot of the returned
     * account product page.
     *
     * Prevents subsequent modification of the supplied
     * collection from changing the response.
     */
    public AccountTypeListResponse {

        data = List.copyOf(
                Objects.requireNonNull(data, "Product data is required")
        );

        Objects.requireNonNull(
                page, "Page metadata is required");

        if (data.size() > page.pageSize()) {
            throw new IllegalArgumentException(
                    "Returned records exceed the requested page size"
            );
        }
    }

    /**
     * Pagination metadata associated with the catalog page.
     *
     * A null nextCursor indicates that no further page
     * is available for the current query.
     */
    public record PageMetadata(

            String nextCursor,
            int pageSize

    ) {

        /**
         * Validates the response page size against
         * the SRS pagination limits.
         */
        public PageMetadata {

            if (pageSize < 1 || pageSize > 100) {
                throw new IllegalArgumentException(
                        "Page size must be between 1 and 100"
                );
            }
        }
    }
}