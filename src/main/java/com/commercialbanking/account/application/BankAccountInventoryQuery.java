package com.commercialbanking.account.application;

import com.commercialbanking.account.domain.BankAccountPurpose;
import com.commercialbanking.account.domain.BankAccountStatus;

import java.util.UUID;

/**
 * Validated query parameters for the Bank Admin
 * source account inventory.
 *
 * Architecture:
 * A04 - Account inventory.
 * Section 2.3 - Pagination conventions.
 *
 * Bank scope is deliberately excluded from this query.
 * It must be resolved from the authenticated administrator
 * rather than supplied by the client.
 */
public record BankAccountInventoryQuery(

        BankAccountStatus status,

        BankAccountPurpose purpose,

        UUID accountTypeId,

        String search,

        Integer pageSize,

        String cursor

) {

    public static final int DEFAULT_PAGE_SIZE = 25;

    public static final int MAX_PAGE_SIZE = 100;

    public static final int MAX_SEARCH_LENGTH = 100;

    private static final int MAX_CURSOR_LENGTH = 128;

    /**
     * Normalizes and validates the query during construction.
     *
     * Every successfully constructed query therefore contains
     * a valid page size and normalized search value.
     */
    public BankAccountInventoryQuery {

        pageSize = validatePageSize(pageSize);

        search = normalizeSearch(search);

        cursor = validateCursor(cursor);
    }

    /**
     * Applies the architecture's default and maximum
     * page-size requirements.
     *
     * Invalid sizes are rejected rather than silently
     * reduced to the maximum.
     */
    private static int validatePageSize(
            Integer pageSize
    ) {

        if (pageSize == null) {
            return DEFAULT_PAGE_SIZE;
        }

        if (pageSize < 1
                || pageSize > MAX_PAGE_SIZE) {

            throw new InvalidBankAccountQueryException(
                    "Page size must be between 1 and 100"
            );
        }

        return pageSize;
    }

    /**
     * Normalizes optional inventory search text.
     *
     * Search is restricted to permitted display fields
     * by the repository query.
     *
     * Case is preserved here. The repository performs
     * case-insensitive title matching.
     */
    private static String normalizeSearch(
            String search
    ) {

        if (search == null) {
            return null;
        }

        // Reject control characters rather than allowing
        // them into database search expressions.
        if (search.codePoints()
                .anyMatch(Character::isISOControl)) {

            throw new InvalidBankAccountQueryException(
                    "Search contains invalid characters"
            );
        }

        String normalized = search.strip();

        // An empty search is equivalent to no filter.
        if (normalized.isEmpty()) {
            return null;
        }

        if (normalized.length() > MAX_SEARCH_LENGTH) {

            throw new InvalidBankAccountQueryException(
                    "Search must not exceed 100 characters"
            );
        }

        return normalized;
    }

    /**
     * Performs basic cursor input validation.
     *
     * Full decoding and scope validation are performed
     * by BankAccountCursor after authorization.
     */
    private static String validateCursor(
            String cursor
    ) {

        // No cursor means the first page.
        if (cursor == null) {
            return null;
        }

        // Do not silently convert a malformed cursor
        // into a first-page request.
        if (cursor.isBlank()
                || cursor.length() > MAX_CURSOR_LENGTH) {

            throw new InvalidBankAccountQueryException(
                    "Invalid account inventory cursor"
            );
        }

        return cursor;
    }
}