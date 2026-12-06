package com.commercialbanking.security.session.infrastructure.redis;

import com.commercialbanking.security.session.domain.SessionIdentity;

import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Objects;

/**
 * Generates deterministic Redis keys for banking sessions.
 *
 * Raw issuer and session identifiers are not included
 * directly in Redis key names.
 */
public final class RedisSessionKeyFactory {

    private static final String SESSION_PREFIX =
            "banking:session:v1:";

    private static final String HASH_ALGORITHM =
            "SHA-256";

    // Bound identifier sizes to prevent unnecessarily
    // expensive encoding and hashing operations.
    private static final int MAX_ISSUER_BYTES = 2048;

    private static final int MAX_SESSION_ID_BYTES = 512;

    /**
     * Generates a key for an authenticated session identity.
     *
     * Subject ownership must be checked separately
     * against the stored session record.
     */
    public String sessionKey(SessionIdentity identity) {

        Objects.requireNonNull(identity, "identity");

        return sessionKey(
                identity.issuer(),
                identity.sessionId()
        );
    }

    /**
     * Generates the same key for trusted provider events,
     * including administrator-initiated session termination.
     */
    public String sessionKey(
            String issuer,
            String sessionId
    ) {

        String issuerHash = hash(
                issuer,
                "issuer",
                MAX_ISSUER_BYTES
        );

        String sessionIdHash = hash(
                sessionId,
                "sessionId",
                MAX_SESSION_ID_BYTES
        );

        // Hashing components separately avoids ambiguity
        // caused by delimiters inside raw identifiers.
        return SESSION_PREFIX
                + issuerHash
                + ":"
                + sessionIdHash;
    }

    private static String hash(
            String value,
            String fieldName,
            int maxBytes
    ) {

        if (value == null || value.isBlank()) {

            throw new IllegalArgumentException(
                    fieldName + " must not be blank"
            );
        }

        // Reject obviously oversized inputs before encoding.
        if (value.length() > maxBytes) {

            throw new IllegalArgumentException(
                    fieldName + " exceeds maximum length"
            );
        }

        try {

            // Strict UTF-8 encoding prevents malformed Unicode
            // from being silently replaced during hashing.
            var encoded = StandardCharsets.UTF_8
                    .newEncoder()
                    .encode(CharBuffer.wrap(value));

            if (encoded.remaining() > maxBytes) {

                throw new IllegalArgumentException(
                        fieldName + " exceeds maximum length"
                );
            }

            // MessageDigest is mutable and not thread-safe.
            // Create a separate instance for each invocation.
            MessageDigest digest =
                    MessageDigest.getInstance(HASH_ALGORITHM);

            digest.update(encoded);

            return HexFormat.of().formatHex(
                    digest.digest()
            );

        } catch (CharacterCodingException exception) {

            throw new IllegalArgumentException(
                    fieldName + " contains invalid Unicode",
                    exception
            );

        } catch (NoSuchAlgorithmException exception) {

            // SHA-256 is a required Java security algorithm.
            // Its absence indicates an unusable runtime.
            throw new IllegalStateException(
                    "Required session key algorithm unavailable",
                    exception
            );
        }
    }
}