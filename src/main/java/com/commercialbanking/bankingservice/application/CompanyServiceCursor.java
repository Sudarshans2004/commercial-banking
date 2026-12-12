package com.commercialbanking.bankingservice.application;

import com.commercialbanking.bankingservice.domain.CompanyServiceStatus;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Objects;
import java.util.UUID;

/**
 * Versioned continuation cursor for company service listing.
 *
 * The cursor is bound to:
 *
 * - Authorized bank.
 * - Requested company.
 * - Requested lifecycle filter.
 * - Last returned provisioning identifier.
 *
 * A cursor is not an authorization credential.
 * Every request must independently verify ownership.
 */
public final class CompanyServiceCursor {

    private static final String FORMAT = "CSC1";

    private static final int MAX_CURSOR_LENGTH = 256;

    private CompanyServiceCursor() {
    }

    public static String encode(
            UUID bankId,
            UUID companyId,
            CompanyServiceStatus status,
            UUID lastId
    ) {

        Objects.requireNonNull(bankId);
        Objects.requireNonNull(companyId);
        Objects.requireNonNull(lastId);

        String payload = String.join(
                "|",
                FORMAT,
                bankId.toString(),
                companyId.toString(),
                statusKey(status),
                lastId.toString()
        );

        return Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString(
                        payload.getBytes(
                                StandardCharsets.UTF_8
                        )
                );
    }

    /**
     * Validates the continuation cursor against the
     * currently authorized request scope.
     */
    public static UUID decode(
            String cursor,
            UUID bankId,
            UUID companyId,
            CompanyServiceStatus status
    ) {

        Objects.requireNonNull(bankId);
        Objects.requireNonNull(companyId);

        // No cursor means the first page.
        if (cursor == null) {
            return null;
        }

        if (cursor.isBlank()
                || cursor.length() > MAX_CURSOR_LENGTH) {

            throw invalidCursor();
        }

        try {

            String decoded = new String(
                    Base64.getUrlDecoder().decode(cursor),
                    StandardCharsets.UTF_8
            );

            String[] parts = decoded.split("\\|", -1);

            if (parts.length != 5
                    || !FORMAT.equals(parts[0])
                    || !bankId.toString().equals(parts[1])
                    || !companyId.toString().equals(parts[2])
                    || !statusKey(status).equals(parts[3])) {

                throw invalidCursor();
            }

            UUID lastId = UUID.fromString(parts[4]);

            /*
             * Require the canonical encoding.
             *
             * Reject alternate UUID representations,
             * unexpected padding and malformed payloads.
             */
            if (!encode(
                    bankId,
                    companyId,
                    status,
                    lastId
            ).equals(cursor)) {

                throw invalidCursor();
            }

            return lastId;

        } catch (IllegalArgumentException failure) {

            throw invalidCursor();
        }
    }

    private static String statusKey(
            CompanyServiceStatus status
    ) {

        return status == null
                ? "ALL"
                : status.name();
    }

    private static CompanyServiceQueryException invalidCursor() {

        return new CompanyServiceQueryException(
                "Invalid company service cursor"
        );
    }
}