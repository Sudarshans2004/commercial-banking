package com.commercialbanking.common.idempotency;

import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Arrays;
import java.util.HexFormat;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for deterministic SHA-256 command digests.
 *
 * Verifies digest correctness, input validation and
 * unambiguous canonical field encoding.
 */
class CommandDigestsTest {

    private static final Logger log =
            LoggerFactory.getLogger(CommandDigestsTest.class);

    /**
     * Verifies SHA-256 against a known reference digest.
     */
    @Test
    void generatesCorrectSha256Digest() {

        byte[] digest = CommandDigests.keyDigest("abc");

        assertEquals(32, digest.length);

        assertEquals(
                "ba7816bf8f01cfea414140de5dae2223"
                        + "b00361a396177a9cb410ff61f20015ad",
                HexFormat.of().formatHex(digest)
        );

        log.info("SHA-256 reference digest verified");
    }

    /**
     * Verifies deterministic and case-sensitive key hashing.
     */
    @Test
    void generatesDeterministicKeyDigest() {

        assertArrayEquals(
                CommandDigests.keyDigest("test-key"),
                CommandDigests.keyDigest("test-key")
        );

        assertFalse(Arrays.equals(
                CommandDigests.keyDigest("test-key"),
                CommandDigests.keyDigest("TEST-KEY")
        ));

        log.info("Deterministic key hashing verified");
    }

    /**
     * Verifies rejection of missing, oversized or malformed keys.
     */
    @Test
    void rejectsInvalidIdempotencyKeys() {

        for (String key : new String[]{
                null,
                "",
                " ",
                " key",
                "key ",
                "key\nvalue",
                "x".repeat(129)
        }) {

            assertThrows(
                    IllegalArgumentException.class,
                    () -> CommandDigests.keyDigest(key)
            );
        }

        assertEquals(
                32,
                CommandDigests.keyDigest("x".repeat(128)).length
        );

        log.info("Idempotency key validation verified");
    }

    /**
     * Verifies that different field boundaries cannot
     * produce identical canonical concatenation.
     */
    @Test
    void distinguishesCanonicalFieldBoundaries() {

        byte[] first = CommandDigests.bodyDigest(
                "test.v1", "AB", "C"
        );

        byte[] second = CommandDigests.bodyDigest(
                "test.v1", "A", "BC"
        );

        assertFalse(Arrays.equals(first, second));

        log.info("Canonical field boundary protection verified");
    }

    /**
     * Verifies that command format versions are included
     * in the canonical representation.
     */
    @Test
    void distinguishesCommandSchemaVersions() {

        assertFalse(Arrays.equals(
                CommandDigests.bodyDigest("test.v1", "value"),
                CommandDigests.bodyDigest("test.v2", "value")
        ));

        log.info("Command schema version binding verified");
    }

    /**
     * Verifies rejection of malformed canonical text.
     */
    @Test
    void rejectsInvalidCanonicalFields() {

        assertThrows(
                IllegalArgumentException.class,
                () -> CommandDigests.bodyDigest(
                        "test.v1", (String) null
                )
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> CommandDigests.bodyDigest(
                        "test.v1", "invalid\0text"
                )
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> CommandDigests.bodyDigest(
                        "test.v1", "\uD800"
                )
        );

        log.info("Invalid canonical fields correctly rejected");
    }
}