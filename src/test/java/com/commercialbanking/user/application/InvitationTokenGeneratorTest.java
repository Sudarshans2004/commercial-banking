package com.commercialbanking.user.application;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class InvitationTokenGeneratorTest {

    @Test
    void generatedTokenHasExpectedLength() {

        String token = InvitationTokenGenerator.generate();

        // 32 random bytes produce 43 unpadded
        // Base64 URL-safe characters.
        assertEquals(43, token.length());
    }

    @Test
    void generatedTokenContainsOnlyUrlSafeCharacters() {

        String token = InvitationTokenGenerator.generate();

        // Enrollment credentials must not contain
        // whitespace, padding or unsafe Base64 characters.
        assertTrue(
                token.matches("[A-Za-z0-9_-]{43}")
        );
    }

    @Test
    void generatedTokenContains32RandomBytes() {

        String token = InvitationTokenGenerator.generate();

        byte[] decoded =
                Base64.getUrlDecoder().decode(token);

        // Verify the underlying credential size.
        assertEquals(32, decoded.length);
    }

    @Test
    void repeatedGenerationProducesDistinctTokens() {

        Set<String> tokens = new HashSet<>();

        // Basic regression check against accidental
        // token reuse or constant token generation.
        for (int index = 0; index < 1000; index++) {

            String token =
                    InvitationTokenGenerator.generate();

            assertTrue(
                    tokens.add(token),
                    "Duplicate invitation credential generated"
            );
        }
    }

    @Test
    void digestContainsExactly32Bytes() {

        String token = InvitationTokenGenerator.generate();

        byte[] digest =
                InvitationTokenGenerator.digest(token);

        // Matches the PostgreSQL SHA-256 digest constraint.
        assertEquals(32, digest.length);
    }

    @Test
    void sameTokenAlwaysProducesSameDigest() {

        String token = InvitationTokenGenerator.generate();

        byte[] firstDigest =
                InvitationTokenGenerator.digest(token);

        byte[] secondDigest =
                InvitationTokenGenerator.digest(token);

        // Redemption will later depend on deterministic hashing.
        assertArrayEquals(firstDigest, secondDigest);
    }

    @Test
    void differentTokensProduceDifferentDigests() {

        String firstToken =
                InvitationTokenGenerator.generate();

        String secondToken =
                InvitationTokenGenerator.generate();

        byte[] firstDigest =
                InvitationTokenGenerator.digest(firstToken);

        byte[] secondDigest =
                InvitationTokenGenerator.digest(secondToken);

        assertFalse(
                Arrays.equals(firstDigest, secondDigest)
        );
    }

    @Test
    void digestMatchesKnownSha256Value() {

        // Fixed synthetic test credential.
        // This is not a real enrollment credential.
        String token = "A".repeat(43);

        byte[] digest =
                InvitationTokenGenerator.digest(token);

        String actual =
                HexFormat.of().formatHex(digest);

        // Independently calculated SHA-256 test vector.
        String expected =
                "0f007385b6f9d4b7eeb2748605afe1a9"
                        + "84a0a3bfa3f014d09e2a784ce9e5cd1a";

        assertEquals(expected, actual);
    }

    @Test
    void nullTokenIsRejected() {

        assertThrows(
                IllegalArgumentException.class,
                () -> InvitationTokenGenerator.digest(null)
        );
    }

    @Test
    void blankTokenIsRejected() {

        assertThrows(
                IllegalArgumentException.class,
                () -> InvitationTokenGenerator.digest(" ")
        );
    }

    @Test
    void shortTokenIsRejected() {

        assertThrows(
                IllegalArgumentException.class,
                () -> InvitationTokenGenerator.digest("short-token")
        );
    }

    @Test
    void oversizedTokenIsRejected() {

        assertThrows(
                IllegalArgumentException.class,
                () -> InvitationTokenGenerator.digest(
                        "A".repeat(44)
                )
        );
    }

    @Test
    void tokenContainingInvalidCharactersIsRejected() {

        String invalidToken =
                "A".repeat(42) + "+";

        assertThrows(
                IllegalArgumentException.class,
                () -> InvitationTokenGenerator.digest(invalidToken)
        );
    }

    @Test
    void tokenContainingPaddingIsRejected() {

        String invalidToken =
                "A".repeat(42) + "=";

        assertThrows(
                IllegalArgumentException.class,
                () -> InvitationTokenGenerator.digest(invalidToken)
        );
    }

    @Test
    void validationExceptionDoesNotExposeCredential() {

        String invalidToken =
                "synthetic-invalid-credential";

        IllegalArgumentException exception = assertThrows(
                IllegalArgumentException.class,
                () -> InvitationTokenGenerator.digest(invalidToken)
        );

        // Invalid credentials must not appear in error messages.
        assertFalse(
                exception.getMessage().contains(invalidToken)
        );
    }
}