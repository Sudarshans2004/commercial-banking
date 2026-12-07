package com.commercialbanking.common.idempotency;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/**
 * Shared SHA-256 digest utility for retry-safe commands.
 *
 * Generates binary idempotency-key and canonical request
 * digests without retaining raw keys or request payloads.
 *
 * Related requirements: FR-041 and BR-041.
 */
public final class CommandDigests {

    private static final int MAX_KEY_LENGTH = 128;

    /**
     * Prevents instantiation of this stateless utility.
     */
    private CommandDigests() {
    }

    /**
     * Generates a SHA-256 digest of the supplied idempotency key.
     *
     * The key is case-sensitive and is never silently trimmed
     * or normalized.
     *
     * @param key client-supplied idempotency key
     * @return 32-byte SHA-256 digest
     */
    public static byte[] keyDigest(String key) {

        // Accept visible ASCII characters within the proposed
        // length limit. Reject whitespace and control characters.
        if (key == null
                || key.isEmpty()
                || key.length() > MAX_KEY_LENGTH
                || key.chars().anyMatch(
                ch -> ch < 33 || ch > 126
        )) {

            throw new IllegalArgumentException(
                    "Invalid idempotency key"
            );
        }

        return sha256().digest(
                key.getBytes(StandardCharsets.UTF_8)
        );
    }

    /**
     * Generates a deterministic digest from a versioned
     * canonical command representation.
     *
     * Fields must be provided in a stable, documented order.
     * Length prefixes prevent ambiguous field concatenation.
     *
     * @param schema command type and encoding version
     * @param fields ordered canonical command fields
     * @return 32-byte SHA-256 digest
     */
    public static byte[] bodyDigest(
            String schema,
            String... fields
    ) {

        if (schema == null
                || schema.isBlank()
                || fields == null) {

            throw new IllegalArgumentException(
                    "Invalid canonical command"
            );
        }

        MessageDigest digest = sha256();

        // Bind the digest to its command type and format version.
        appendField(digest, schema);

        // Include the number of fields in the representation.
        digest.update(
                ByteBuffer.allocate(Integer.BYTES)
                        .putInt(fields.length)
                        .array()
        );

        // Process fields in their defined canonical order.
        for (String field : fields) {
            appendField(digest, field);
        }

        return digest.digest();
    }

    /**
     * Adds a length-prefixed UTF-8 field to the digest.
     *
     * Rejects malformed Unicode rather than silently replacing
     * invalid characters during UTF-8 conversion.
     *
     * @param digest active digest computation
     * @param value canonical field value
     */
    private static void appendField(
            MessageDigest digest,
            String value
    ) {

        if (value == null
                || value.indexOf('\0') >= 0
                || !StandardCharsets.UTF_8
                .newEncoder().canEncode(value)) {

            throw new IllegalArgumentException(
                    "Invalid canonical field"
            );
        }

        byte[] bytes = value.getBytes(
                StandardCharsets.UTF_8
        );

        // Include the byte length before the field contents.
        digest.update(
                ByteBuffer.allocate(Integer.BYTES)
                        .putInt(bytes.length)
                        .array()
        );

        digest.update(bytes);
    }

    /**
     * Creates an independent SHA-256 digest computation.
     *
     * A new instance is used for every operation because
     * MessageDigest instances are not thread-safe.
     *
     * @return SHA-256 message digest
     */
    private static MessageDigest sha256() {

        try {

            return MessageDigest.getInstance("SHA-256");

        } catch (NoSuchAlgorithmException exception) {

            throw new IllegalStateException(
                    "SHA-256 unavailable",
                    exception
            );
        }
    }
}