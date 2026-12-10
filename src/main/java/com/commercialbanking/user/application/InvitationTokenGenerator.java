package com.commercialbanking.user.application;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.regex.Pattern;

/**
 * Generates secure credentials for company user
 * enrollment invitations.
 *
 * Raw invitation credentials must never be persisted,
 * logged or included in administrative API responses.
 */
final class InvitationTokenGenerator {

    // 32 random bytes provide 256 bits of entropy.
    private static final int TOKEN_BYTES = 32;

    private static final SecureRandom SECURE_RANDOM =
            new SecureRandom();

    /**
     * A 32-byte value encoded using unpadded Base64 URL
     * encoding produces exactly 43 characters.
     */
    private static final Pattern TOKEN_PATTERN =
            Pattern.compile("[A-Za-z0-9_-]{43}");

    // Utility class: prevent unnecessary instantiation.
    private InvitationTokenGenerator() {
    }

    /**
     * Generates a new cryptographically secure invitation token.
     *
     * URL-safe encoding avoids characters such as '+' and '/',
     * making the credential suitable for an enrollment link.
     *
     * Each intentional issuance or replacement must generate
     * a new independent credential.
     */
    static String generate() {

        byte[] randomBytes = new byte[TOKEN_BYTES];

        try {

            SECURE_RANDOM.nextBytes(randomBytes);

            return Base64.getUrlEncoder()
                    .withoutPadding()
                    .encodeToString(randomBytes);

        } finally {

            // Reduce unnecessary retention of the original
            // random bytes after encoding.
            Arrays.fill(randomBytes, (byte) 0);
        }
    }

    /**
     * Generates the SHA-256 digest of an invitation credential.
     *
     * Only the resulting 32-byte digest may be persisted
     * in the invitation.token_digest database column.
     */
    static byte[] digest(String token) {

        // Reject malformed credentials before hashing.
        // Never include the supplied credential in an error message.
        if (token == null
                || !TOKEN_PATTERN.matcher(token).matches()) {

            throw new IllegalArgumentException(
                    "Invalid invitation credential format"
            );
        }

        byte[] tokenBytes =
                token.getBytes(StandardCharsets.US_ASCII);

        try {

            // MessageDigest instances are not thread-safe.
            // Create a separate instance for each operation.
            MessageDigest messageDigest =
                    MessageDigest.getInstance("SHA-256");

            return messageDigest.digest(tokenBytes);

        } catch (NoSuchAlgorithmException exception) {

            // SHA-256 is required by the Java platform.
            // If it is unavailable, fail instead of falling
            // back to a weaker hashing algorithm.
            throw new IllegalStateException(
                    "SHA-256 is unavailable",
                    exception
            );

        } finally {

            Arrays.fill(tokenBytes, (byte) 0);
        }
    }
}