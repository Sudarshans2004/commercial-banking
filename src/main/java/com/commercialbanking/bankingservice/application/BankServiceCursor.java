package com.commercialbanking.bankingservice.application;

import com.commercialbanking.bankingservice.domain.BankServiceCode;
import com.commercialbanking.bankingservice.domain.BankServiceStatus;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.UUID;

/**
 * Opaque continuation cursor for bank service listing.
 *
 * Bound to the authorized bank, status filter
 * and last returned service code.
 *
 * A cursor is not an authorization credential.
 * Bank scope must always be resolved independently.
 */
final class BankServiceCursor {

    private static final String FORMAT = "BSC1";

    private static final String NO_FILTER = "ALL";

    private static final int MAX_CURSOR_LENGTH = 256;

    private BankServiceCursor() {
    }

    /**
     * Encodes the last returned service's stable code.
     */
    static String encode(
            UUID bankId,
            BankServiceStatus status,
            BankServiceCode serviceCode
    ) {

        String filter = status == null
                ? NO_FILTER
                : status.name();

        String value = FORMAT
                + "|" + bankId
                + "|" + filter
                + "|" + serviceCode.name();

        return Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString(
                        value.getBytes(
                                StandardCharsets.UTF_8
                        )
                );
    }

    /**
     * Validates a continuation cursor against the
     * current authenticated bank and requested filter.
     */
    static BankServiceCode decode(
            String cursor,
            UUID authorizedBankId,
            BankServiceStatus requestedStatus
    ) {

        // No cursor represents the first page.
        if (cursor == null) {

            return null;
        }

        if (cursor.isBlank()
                || cursor.length() > MAX_CURSOR_LENGTH) {

            throw invalidCursor();
        }

        try {

            byte[] decoded =
                    Base64.getUrlDecoder().decode(cursor);

            String value = new String(
                    decoded,
                    StandardCharsets.UTF_8
            );

            String[] parts = value.split("\\|", -1);

            if (parts.length != 4
                    || !FORMAT.equals(parts[0])) {

                throw invalidCursor();
            }

            UUID cursorBankId =
                    UUID.fromString(parts[1]);

            if (!authorizedBankId.equals(cursorBankId)) {

                throw invalidCursor();
            }

            String expectedFilter =
                    requestedStatus == null
                            ? NO_FILTER
                            : requestedStatus.name();

            if (!expectedFilter.equals(parts[2])) {

                throw invalidCursor();
            }

            BankServiceCode serviceCode =
                    BankServiceCode.valueOf(parts[3]);

            // Require the canonical cursor representation.
            // Reject alternate encodings and malformed values.
            if (!encode(
                    authorizedBankId,
                    requestedStatus,
                    serviceCode
            ).equals(cursor)) {

                throw invalidCursor();
            }

            return serviceCode;

        } catch (IllegalArgumentException exception) {

            throw invalidCursor();
        }
    }

    private static InvalidBankServiceQueryException
    invalidCursor() {

        return new InvalidBankServiceQueryException(
                "Invalid bank service pagination cursor"
        );
    }
}