package com.commercialbanking.security.session.infrastructure.redis;

import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class RedisSessionFieldsTest {

    @Test
    void definesExpectedSessionHashSchema() {

        // Storage field names must remain consistent
        // with the versioned Redis schema and Lua scripts.
        Set<String> expectedFields = Set.of(
                "record_kind",
                "issuer",
                "subject",
                "session_id",
                "status",
                "started_at_ms",
                "last_activity_at_ms",
                "idle_expires_at_ms",
                "absolute_expires_at_ms",
                "retention_expires_at_ms",
                "idle_timeout_ms",
                "absolute_timeout_ms",
                "terminal_retention_ms",
                "registration_event_id",
                "generation"
        );

        assertEquals(
                expectedFields,
                RedisSessionFields.REQUIRED_SESSION_FIELDS
        );
    }

    @Test
    void definesExpectedRevocationMarkerSchema() {

        Set<String> expectedFields = Set.of(
                "record_kind",
                "issuer",
                "session_id",
                "status",
                "retention_expires_at_ms"
        );

        assertEquals(
                expectedFields,
                RedisSessionFields
                        .REQUIRED_REVOCATION_MARKER_FIELDS
        );
    }

    @Test
    void distinguishesSessionsFromRevocationMarkers() {

        // A revocation marker must never be interpreted
        // as a registered authenticated session.
        assertAll(
                () -> assertEquals(
                        "SESSION",
                        RedisSessionFields.KIND_SESSION
                ),
                () -> assertEquals(
                        "REVOCATION_MARKER",
                        RedisSessionFields
                                .KIND_REVOCATION_MARKER
                ),
                () -> assertNotEquals(
                        RedisSessionFields.KIND_SESSION,
                        RedisSessionFields
                                .KIND_REVOCATION_MARKER
                )
        );
    }

    @Test
    void markerDoesNotRequireUnavailableAuthenticationData() {

        // Administrative termination events may not
        // contain the terminated user's subject or
        // original authentication information.
        Set<String> markerFields =
                RedisSessionFields
                        .REQUIRED_REVOCATION_MARKER_FIELDS;

        assertAll(
                () -> assertFalse(
                        markerFields.contains(
                                RedisSessionFields.SUBJECT
                        )
                ),
                () -> assertFalse(
                        markerFields.contains(
                                RedisSessionFields.STARTED_AT_MS
                        )
                ),
                () -> assertFalse(
                        markerFields.contains(
                                RedisSessionFields
                                        .REGISTRATION_EVENT_ID
                        )
                ),
                () -> assertFalse(
                        markerFields.contains(
                                RedisSessionFields.GENERATION
                        )
                )
        );
    }

    @Test
    void requiredFieldCollectionsAreImmutable() {

        // Runtime code must not be able to remove
        // mandatory fields from the storage contract.
        assertAll(
                () -> assertThrows(
                        UnsupportedOperationException.class,
                        () -> RedisSessionFields
                                .REQUIRED_SESSION_FIELDS
                                .remove(RedisSessionFields.STATUS)
                ),
                () -> assertThrows(
                        UnsupportedOperationException.class,
                        () -> RedisSessionFields
                                .REQUIRED_REVOCATION_MARKER_FIELDS
                                .clear()
                )
        );
    }
}