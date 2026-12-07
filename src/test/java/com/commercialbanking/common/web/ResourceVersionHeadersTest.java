package com.commercialbanking.common.web;

import com.commercialbanking.common.web
        .ResourceVersionHeaders.MissingIfMatchException;

import com.commercialbanking.common.web
        .ResourceVersionHeaders.InvalidIfMatchException;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for shared HTTP version preconditions.
 *
 * Ensures malformed or ambiguous version headers cannot
 * bypass explicit optimistic concurrency requirements.
 */
class ResourceVersionHeadersTest {

    @Test
    void parsesSingleStrongVersion() {

        assertEquals(
                1L,
                ResourceVersionHeaders.parseIfMatch(
                        List.of("\"1\"")
                )
        );
    }

    @Test
    void acceptsOptionalHeaderWhitespace() {

        assertEquals(
                42L,
                ResourceVersionHeaders.parseIfMatch(
                        List.of(" \t\"42\"\t ")
                )
        );
    }

    @Test
    void rejectsMissingIfMatchHeader() {

        assertThrows(
                MissingIfMatchException.class,
                () -> ResourceVersionHeaders.parseIfMatch(null)
        );

        assertThrows(
                MissingIfMatchException.class,
                () -> ResourceVersionHeaders.parseIfMatch(
                        List.of()
                )
        );
    }

    @Test
    void rejectsMalformedHeaders() {

        // Quoted numeric versions are the supported
        // application-level precondition format.
        for (String value : List.of("", "1", "\"abc\"")) {

            assertThrows(
                    InvalidIfMatchException.class,
                    () -> ResourceVersionHeaders.parseIfMatch(
                            List.of(value)
                    )
            );
        }
    }

    @Test
    void rejectsWeakAndWildcardPreconditions() {

        // Neither form identifies one exact persisted
        // version under the current API convention.
        for (String value : List.of("W/\"1\"", "*")) {

            assertThrows(
                    InvalidIfMatchException.class,
                    () -> ResourceVersionHeaders.parseIfMatch(
                            List.of(value)
                    )
            );
        }
    }

    @Test
    void rejectsMultipleVersionPreconditions() {

        assertThrows(
                InvalidIfMatchException.class,
                () -> ResourceVersionHeaders.parseIfMatch(
                        List.of("\"1\"", "\"2\"")
                )
        );

        assertThrows(
                InvalidIfMatchException.class,
                () -> ResourceVersionHeaders.parseIfMatch(
                        List.of("\"1\", \"2\"")
                )
        );
    }

    @Test
    void rejectsInvalidAndOverflowingVersions() {

        for (String value : List.of(
                "\"0\"",
                "\"-1\"",
                "\"01\"",
                "\"9223372036854775808\""
        )) {

            assertThrows(
                    InvalidIfMatchException.class,
                    () -> ResourceVersionHeaders.parseIfMatch(
                            List.of(value)
                    )
            );
        }
    }

    @Test
    void acceptsMaximumSupportedVersion() {

        assertEquals(
                Long.MAX_VALUE,
                ResourceVersionHeaders.parseIfMatch(
                        List.of("\"9223372036854775807\"")
                )
        );
    }

    @Test
    void formatsStrongResponseETag() {

        assertEquals(
                "\"2\"",
                ResourceVersionHeaders.formatETag(2L)
        );
    }

    @Test
    void rejectsInvalidPersistedVersion() {

        assertThrows(
                IllegalArgumentException.class,
                () -> ResourceVersionHeaders.formatETag(0L)
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> ResourceVersionHeaders.formatETag(-1L)
        );
    }
}