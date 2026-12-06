package com.commercialbanking.keycloak.events;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.*;

class AdminSessionPathParserTest {

    @Test
    void extractsUuidSessionIdentifier() {

        String sessionId =
                "123e4567-e89b-12d3-a456-426614174000";

        var result =
                AdminSessionPathParser.extractSessionId(
                        "sessions/" + sessionId
                );

        assertEquals(sessionId, result.orElseThrow());
    }

    @Test
    void extractsOpaqueSessionIdentifier() {

        String sessionId = "AbCd_123-xyz";

        var result =
                AdminSessionPathParser.extractSessionId(
                        "sessions/" + sessionId
                );

        // Preserve case and the exact original value.
        assertEquals(sessionId, result.orElseThrow());
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {
            " ",
            "sessions",
            "sessions/",
            "/sessions/abc",
            "Sessions/abc",
            "users/abc",
            "sessions/abc/def",
            "sessions/../abc",
            "sessions/abc?isOffline=true",
            "sessions/abc#fragment",
            "sessions/abc%2Fdef",
            "sessions/abc def",
            "sessions/abc ",
            "sessions/abc\n",
            "sessions/abc\\def"
    })
    void rejectsInvalidResourcePaths(String path) {

        // Malformed paths must never produce a
        // target session identifier.
        assertTrue(
                AdminSessionPathParser
                        .extractSessionId(path)
                        .isEmpty()
        );
    }

    @Test
    void acceptsMaximumIdentifierLength() {

        String sessionId = "a".repeat(512);

        assertEquals(
                sessionId,
                AdminSessionPathParser.extractSessionId(
                        "sessions/" + sessionId
                ).orElseThrow()
        );
    }

    @Test
    void rejectsOversizedIdentifier() {

        String sessionId = "a".repeat(513);

        assertTrue(
                AdminSessionPathParser.extractSessionId(
                        "sessions/" + sessionId
                ).isEmpty()
        );
    }
}