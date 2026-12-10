package com.commercialbanking.account.application;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.Objects;
import java.util.UUID;

/**
 * Encodes and decodes continuation cursors for
 * bank account inventory pagination.
 *
 * Architecture Section 2.3 requires an opaque cursor
 * and deterministic ordering.
 *
 * The cursor carries a continuation position and a
 * fingerprint of the associated inventory query.
 *
 * IMPORTANT:
 * A cursor is not proof of authorization.
 * Every request must independently resolve the
 * authenticated administrator's bank scope.
 */
public final class BankAccountCursor {

    private static final byte FORMAT_VERSION = 1;

    private static final int UUID_LENGTH = 16;

    private static final int FINGERPRINT_LENGTH = 32;

    private static final int CURSOR_LENGTH =
            1 + UUID_LENGTH + FINGERPRINT_LENGTH;

    private static final int ENCODED_LENGTH = 66;

    private static final Base64.Encoder ENCODER =
            Base64.getUrlEncoder().withoutPadding();

    private static final Base64.Decoder DECODER =
            Base64.getUrlDecoder();

    private BankAccountCursor() {
    }

    /**
     * Creates the continuation cursor for the last account
     * included in the current response.
     *
     * Do not pass the additional lookahead record as
     * the continuation position.
     */
    public static String encode(
            UUID authorizedBankId,
            BankAccountInventoryQuery query,
            UUID lastAccountId
    ) {

        Objects.requireNonNull(
                authorizedBankId,
                "Authorized bank scope is required"
        );

        Objects.requireNonNull(
                query,
                "Inventory query is required"
        );

        Objects.requireNonNull(
                lastAccountId,
                "Continuation position is required"
        );

        byte[] fingerprint = fingerprint(
                authorizedBankId,
                query,
                lastAccountId
        );

        ByteBuffer buffer =
                ByteBuffer.allocate(CURSOR_LENGTH);

        // Format version permits future cursor evolution.
        buffer.put(FORMAT_VERSION);

        // UUID occupies exactly sixteen bytes.
        buffer.putLong(
                lastAccountId.getMostSignificantBits()
        );

        buffer.putLong(
                lastAccountId.getLeastSignificantBits()
        );

        buffer.put(fingerprint);

        return ENCODER.encodeToString(buffer.array());
    }

    /**
     * Decodes the cursor and validates its association
     * with the current authorized bank and query.
     *
     * Returns null for a first-page request.
     *
     * Malformed or mismatched cursors are rejected.
     */
    public static UUID decode(
            UUID authorizedBankId,
            BankAccountInventoryQuery query
    ) {

        Objects.requireNonNull(
                authorizedBankId,
                "Authorized bank scope is required"
        );

        Objects.requireNonNull(
                query,
                "Inventory query is required"
        );

        String cursor = query.cursor();

        if (cursor == null) {
            return null;
        }

        // Reject unexpected lengths before decoding.
        if (cursor.length() != ENCODED_LENGTH) {

            throw invalidCursor();
        }

        byte[] decoded;

        try {

            decoded = DECODER.decode(cursor);

        } catch (IllegalArgumentException exception) {

            // Return a safe error without echoing the token.
            throw invalidCursor();
        }

        if (decoded.length != CURSOR_LENGTH) {

            throw invalidCursor();
        }

        // Require canonical URL-safe Base64 encoding.
        if (!ENCODER.encodeToString(decoded)
                .equals(cursor)) {

            throw invalidCursor();
        }

        ByteBuffer buffer = ByteBuffer.wrap(decoded);

        if (buffer.get() != FORMAT_VERSION) {

            throw invalidCursor();
        }

        UUID lastAccountId = new UUID(
                buffer.getLong(),
                buffer.getLong()
        );

        byte[] suppliedFingerprint =
                new byte[FINGERPRINT_LENGTH];

        buffer.get(suppliedFingerprint);

        byte[] expectedFingerprint = fingerprint(
                authorizedBankId,
                query,
                lastAccountId
        );

        // A cursor from another bank, filter combination
        // or page size cannot be reused unchanged.
        if (!MessageDigest.isEqual(
                suppliedFingerprint,
                expectedFingerprint
        )) {

            throw invalidCursor();
        }

        return lastAccountId;
    }

    /**
     * Calculates a deterministic fingerprint for the
     * bank-scoped inventory query and continuation position.
     *
     * The cursor itself is excluded because each page has
     * a different cursor but retains the same filters.
     *
     * Search text is not embedded directly in the token.
     *
     * This is an unkeyed fingerprint, not a signature.
     * It must never replace authorization or bank filtering.
     */
    private static byte[] fingerprint(
            UUID bankId,
            BankAccountInventoryQuery query,
            UUID lastAccountId
    ) {

        String canonical = String.join(
                "\n",

                "BANK_ACCOUNT_INVENTORY_V1",

                bankId.toString(),

                lastAccountId.toString(),

                Objects.toString(query.status(), ""),

                Objects.toString(query.purpose(), ""),

                Objects.toString(query.accountTypeId(), ""),

                query.pageSize().toString(),

                Objects.toString(query.search(), "")
        );

        try {

            MessageDigest digest =
                    MessageDigest.getInstance("SHA-256");

            return digest.digest(
                    canonical.getBytes(
                            StandardCharsets.UTF_8
                    )
            );

        } catch (NoSuchAlgorithmException exception) {

            // SHA-256 is required by the Java platform.
            // Do not silently fall back to weaker validation.
            throw new IllegalStateException(
                    "Inventory cursor fingerprint unavailable",
                    exception
            );
        }
    }

    /**
     * Provides a consistent and non-sensitive validation error.
     */
    private static InvalidBankAccountQueryException
    invalidCursor() {

        return new InvalidBankAccountQueryException(
                "Invalid account inventory cursor"
        );
    }
}