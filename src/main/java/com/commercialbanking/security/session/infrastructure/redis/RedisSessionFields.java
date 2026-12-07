package com.commercialbanking.security.session.infrastructure.redis;

import java.util.Set;

/**
 * Defines the Redis hash schema for application-managed
 * banking sessions and revocation markers.
 *
 * Field names form a storage contract shared by the
 * Java Redis adapter and atomic Lua scripts.
 */
final class RedisSessionFields {

    // Distinguishes a registered session from a marker
    // created when revocation arrives before registration.
    static final String RECORD_KIND = "record_kind";

    static final String KIND_SESSION = "SESSION";

    static final String KIND_REVOCATION_MARKER =
            "REVOCATION_MARKER";

    // Session identity and ownership information.
    static final String ISSUER = "issuer";

    static final String SUBJECT = "subject";

    static final String SESSION_ID = "session_id";

    // Application-managed lifecycle state.
    static final String STATUS = "status";

    // All timestamps are represented as epoch milliseconds.
    static final String STARTED_AT_MS = "started_at_ms";

    static final String LAST_ACTIVITY_AT_MS =
            "last_activity_at_ms";

    static final String IDLE_EXPIRES_AT_MS =
            "idle_expires_at_ms";

    static final String ABSOLUTE_EXPIRES_AT_MS =
            "absolute_expires_at_ms";

    static final String RETENTION_EXPIRES_AT_MS =
            "retention_expires_at_ms";

    // Preserve the original timeout policy for each session.
    static final String IDLE_TIMEOUT_MS = "idle_timeout_ms";

    static final String ABSOLUTE_TIMEOUT_MS =
            "absolute_timeout_ms";

    static final String TERMINAL_RETENTION_MS =
            "terminal_retention_ms";

    // Registration and recovery fencing information.
    static final String REGISTRATION_EVENT_ID =
            "registration_event_id";

    static final String GENERATION = "generation";

    /**
     * Every registered session must contain these fields,
     * including sessions that have reached a terminal state.
     *
     * Missing required data must not be silently replaced
     * with defaults during security validation.
     */
    static final Set<String> REQUIRED_SESSION_FIELDS = Set.of(
            RECORD_KIND,
            ISSUER,
            SUBJECT,
            SESSION_ID,
            STATUS,
            STARTED_AT_MS,
            LAST_ACTIVITY_AT_MS,
            IDLE_EXPIRES_AT_MS,
            ABSOLUTE_EXPIRES_AT_MS,
            RETENTION_EXPIRES_AT_MS,
            IDLE_TIMEOUT_MS,
            ABSOLUTE_TIMEOUT_MS,
            TERMINAL_RETENTION_MS,
            REGISTRATION_EVENT_ID,
            GENERATION
    );

    /**
     * Revocation markers do not represent authenticated
     * sessions and therefore need fewer fields.
     *
     * Subject may be stored when verified and available.
     * A marker must never be treated as an active session.
     */
    static final Set<String> REQUIRED_REVOCATION_MARKER_FIELDS =
            Set.of(
                    RECORD_KIND,
                    ISSUER,
                    SESSION_ID,
                    STATUS,
                    RETENTION_EXPIRES_AT_MS
            );

    // Utility class: creating instances is unnecessary.
    private RedisSessionFields() {
    }
}