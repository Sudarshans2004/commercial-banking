package com.commercialbanking.account.application;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

import java.util.Base64;
import java.util.Objects;
import java.util.UUID;

/**
 * Encodes and validates continuation cursors for
 * company account link listing.
 *
 * The cursor is bound to:
 * - Listing operation.
 * - Authorized bank.
 * - Requested company.
 * - Link status filter.
 * - Page size.
 * - Last returned link identifier.
 *
 * A cursor is a continuation mechanism, not an
 * authentication or authorization credential.
 *
 * Related requirements:
 * FR-036 and NFR-005.
 *
 * Architecture: Section 2.3 - Pagination.
 */
public final class CompanyAccountLinkCursor {

    private static final byte FORMAT_VERSION = 1;

    private static final int FINGERPRINT_LENGTH = 32;

    private static final int PAYLOAD_LENGTH =
            1 + 16 + FINGERPRINT_LENGTH;

    private static final String CURSOR_SCOPE =
            "company-account-links:v1";

    private static final Base64.Encoder ENCODER =
            Base64.getUrlEncoder().withoutPadding();

    private static final Base64.Decoder DECODER =
            Base64.getUrlDecoder();

    private CompanyAccountLinkCursor() {
    }

    /**
     * Creates the next-page cursor using the last
     * link actually returned to the caller.
     *
     * The additional look-ahead row must not be
     * used as the continuation position.
     */
    public static String encode(

            UUID bankId,

            CompanyAccountLinkQuery query,

            UUID lastLinkId

    ) {

        Objects.requireNonNull(bankId, "Bank scope is required");

        Objects.requireNonNull(query, "Listing query is required");

        Objects.requireNonNull(lastLinkId, "Link position is required");

        if (lastLinkId.equals(new UUID(0L, 0L))) {

            throw invalidCursor();
        }

        byte[] fingerprint = fingerprint(

                bankId,

                query,

                lastLinkId
        );

        ByteBuffer buffer =
                ByteBuffer.allocate(PAYLOAD_LENGTH);

        buffer.put(FORMAT_VERSION);

        buffer.putLong(lastLinkId.getMostSignificantBits());

        buffer.putLong(lastLinkId.getLeastSignificantBits());

        buffer.put(fingerprint);

        return ENCODER.encodeToString(buffer.array());
    }

    /**
     * Decodes the continuation position.
     *
     * Must be called only after resolving the
     * administrator's bank and verifying company access.
     *
     * A cursor generated for one company must not be
     * accepted unchanged for another company's listing.
     */
    public static UUID decode(

            UUID bankId,

            CompanyAccountLinkQuery query

    ) {

        Objects.requireNonNull(bankId, "Bank scope is required");

        Objects.requireNonNull(query, "Listing query is required");

        String cursor = query.cursor();

        // No cursor means the first page.
        if (cursor == null) {

            return null;
        }

        byte[] payload;

        try {

            payload = DECODER.decode(cursor);

        } catch (IllegalArgumentException exception) {

            throw invalidCursor();
        }

        /*
         * Require the exact expected binary length
         * and canonical Base64 URL representation.
         */
        if (payload.length != PAYLOAD_LENGTH
                || !ENCODER.encodeToString(payload).equals(cursor)) {

            throw invalidCursor();
        }

        ByteBuffer buffer = ByteBuffer.wrap(payload);

        if (buffer.get() != FORMAT_VERSION) {

            throw invalidCursor();
        }

        UUID lastLinkId = new UUID(

                buffer.getLong(),

                buffer.getLong()
        );

        if (lastLinkId.equals(new UUID(0L, 0L))) {

            throw invalidCursor();
        }

        byte[] suppliedFingerprint =
                new byte[FINGERPRINT_LENGTH];

        buffer.get(suppliedFingerprint);

        byte[] expectedFingerprint = fingerprint(

                bankId,

                query,

                lastLinkId
        );

        /*
         * Reject cursors whose continuation position
         * or associated query parameters have changed.
         */
        if (!MessageDigest.isEqual(

                suppliedFingerprint,

                expectedFingerprint

        )) {

            throw invalidCursor();
        }

        return lastLinkId;
    }

    /**
     * Produces a deterministic query fingerprint.
     *
     * All values have controlled representations.
     * The delimiter prevents ambiguous concatenation.
     *
     * This is not an HMAC or digital signature.
     * Authorization must always be enforced separately.
     */
    private static byte[] fingerprint(

            UUID bankId,

            CompanyAccountLinkQuery query,

            UUID lastLinkId

    ) {

        String status = query.status() == null

                ? "ALL"

                : query.status().name();

        String canonical = String.join(

                "|",

                CURSOR_SCOPE,

                bankId.toString(),

                query.companyId().toString(),

                status,

                Integer.toString(query.pageSize()),

                lastLinkId.toString()
        );

        try {

            MessageDigest digest =
                    MessageDigest.getInstance("SHA-256");

            return digest.digest(

                    canonical.getBytes(StandardCharsets.UTF_8)
            );

        } catch (NoSuchAlgorithmException exception) {

            // SHA-256 is required by the Java platform.
            throw new IllegalStateException(
                    "Required cursor digest unavailable",
                    exception
            );
        }
    }

    private static InvalidCompanyAccountLinkQueryException
    invalidCursor() {

        return new InvalidCompanyAccountLinkQueryException(
                "Invalid continuation cursor"
        );
    }
}