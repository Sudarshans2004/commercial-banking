package com.commercialbanking.account.application;

import com.commercialbanking.account.domain.AccountTypeStatus;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Objects;
import java.util.UUID;

/**
 * Encodes and validates account product catalog continuation cursors.
 *
 * Includes the cursor format version, bank scope, status filter
 * and last returned product code.
 *
 * Cursor contents are untrusted and must never be used as
 * proof of identity or authorization.
 */
final class AccountTypeCursor {

    private static final String FORMAT_VERSION = "v1";
    private static final int MAX_CURSOR_LENGTH = 512;
    private static final int MAX_PRODUCT_CODE_LENGTH = 32;

    /**
     * Prevents instantiation of this stateless utility class.
     */
    private AccountTypeCursor() {
    }

    /**
     * Encodes the continuation position of an account product page.
     *
     * @param bankId authenticated bank scope
     * @param status current status filter, or null for all statuses
     * @param lastProductCode final returned product code
     * @return URL-safe continuation cursor
     */
    static String encode(
            UUID bankId,
            AccountTypeStatus status,
            String lastProductCode
    ) {

        Objects.requireNonNull(bankId, "Bank ID is required");
        validateProductCode(lastProductCode);

        // Preserve the original bank and filter context.
        String payload = String.join(
                "\n",
                FORMAT_VERSION,
                bankId.toString(),
                filterValue(status),
                lastProductCode
        );

        return Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString(
                        payload.getBytes(StandardCharsets.UTF_8)
                );
    }

    /**
     * Decodes a cursor and verifies its compatibility with
     * the authenticated bank and requested status filter.
     *
     * @param cursor continuation cursor supplied by the client
     * @param bankId authenticated bank scope
     * @param status requested status filter
     * @return last product code from the previous page
     */
    static String decode(
            String cursor,
            UUID bankId,
            AccountTypeStatus status
    ) {

        if (cursor == null
                || cursor.isBlank()
                || cursor.length() > MAX_CURSOR_LENGTH) {

            throw invalidCursor();
        }

        final String payload;

        try {
            byte[] decoded = Base64.getUrlDecoder().decode(cursor);

            payload = new String(
                    decoded,
                    StandardCharsets.UTF_8
            );

        } catch (IllegalArgumentException exception) {

            // Do not expose the original cursor or decoder error.
            throw invalidCursor();
        }

        // Limit splitting to four fields so the final field
        // contains the complete product code.
        String[] parts = payload.split("\n", 4);

        if (parts.length != 4
                || !FORMAT_VERSION.equals(parts[0])
                || !bankId.toString().equals(parts[1])
                || !filterValue(status).equals(parts[2])) {

            throw invalidCursor();
        }

        validateProductCode(parts[3]);

        // Reject malformed UTF-8 and noncanonical encodings.
        if (!encode(bankId, status, parts[3]).equals(cursor)) {
            throw invalidCursor();
        }

        return parts[3];
    }

    /**
     * Converts an optional status filter into its cursor value.
     *
     * @param status requested lifecycle status
     * @return stable filter representation
     */
    private static String filterValue(AccountTypeStatus status) {
        return status == null ? "ALL" : status.name();
    }

    /**
     * Validates a cursor position against the product-code
     * constraints of the account_type domain.
     *
     * @param productCode continuation position
     */
    private static void validateProductCode(String productCode) {

        if (productCode == null
                || productCode.isBlank()
                || productCode.indexOf('\0') >= 0
                || !productCode.equals(productCode.strip())
                || productCode.codePointCount(
                0, productCode.length()
        ) > MAX_PRODUCT_CODE_LENGTH) {

            throw invalidCursor();
        }
    }

    /**
     * Creates a consistent and safe cursor validation exception.
     *
     * @return invalid query exception
     */
    private static InvalidAccountTypeQueryException invalidCursor() {

        return new InvalidAccountTypeQueryException(
                "Invalid account product pagination cursor"
        );
    }
}