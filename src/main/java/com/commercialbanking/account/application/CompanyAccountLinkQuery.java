package com.commercialbanking.account.application;

import com.commercialbanking.account.domain.CompanyAccountLinkStatus;

import java.util.UUID;

/**
 * Validated query for Bank Admin company account
 * link listing.
 *
 * Contains only client-controlled selection parameters.
 *
 * Bank scope is deliberately excluded because it must
 * be resolved from the authenticated administrator.
 *
 * Related requirements:
 * FR-005, FR-026, FR-036 and NFR-005.
 */
public record CompanyAccountLinkQuery(

        UUID companyId,

        CompanyAccountLinkStatus status,

        int pageSize,

        String cursor

) {

    public static final int DEFAULT_PAGE_SIZE = 25;

    public static final int MAX_PAGE_SIZE = 100;

    /*
     * The cursor contains a version byte, UUID and
     * SHA-256 fingerprint encoded using Base64 URL
     * encoding without padding.
     */
    public static final int CURSOR_LENGTH = 66;

    public CompanyAccountLinkQuery {

        if (companyId == null) {

            throw new InvalidCompanyAccountLinkQueryException(
                    "Company identifier is required"
            );
        }

        if (pageSize < 1 || pageSize > MAX_PAGE_SIZE) {

            throw new InvalidCompanyAccountLinkQueryException(
                    "Page size must be between 1 and 100"
            );
        }

        /*
         * Reject malformed cursor input before
         * attempting Base64 decoding.
         *
         * Scope verification occurs later, after
         * administrator and company authorization.
         */
        if (cursor != null
                && (cursor.length() != CURSOR_LENGTH
                || !cursor.matches("[A-Za-z0-9_-]+"))) {

            throw new InvalidCompanyAccountLinkQueryException(
                    "Invalid continuation cursor"
            );
        }
    }

    /**
     * Converts external query parameters into a
     * validated application query.
     *
     * An omitted status includes both current
     * and historical digital account associations.
     */
    public static CompanyAccountLinkQuery from(

            UUID companyId,

            String status,

            Integer pageSize,

            String cursor

    ) {

        CompanyAccountLinkStatus parsedStatus = null;

        if (status != null) {

            try {

                parsedStatus =
                        CompanyAccountLinkStatus.valueOf(status);

            } catch (IllegalArgumentException exception) {

                throw new InvalidCompanyAccountLinkQueryException(
                        "Invalid company account link status"
                );
            }
        }

        int resolvedPageSize = pageSize == null

                ? DEFAULT_PAGE_SIZE

                : pageSize;

        return new CompanyAccountLinkQuery(

                companyId,

                parsedStatus,

                resolvedPageSize,

                cursor
        );
    }
}