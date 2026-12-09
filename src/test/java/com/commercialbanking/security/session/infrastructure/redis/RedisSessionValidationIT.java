package com.commercialbanking.security.session.infrastructure.redis;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.data.redis.autoconfigure.DataRedisAutoConfiguration;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;

class RedisSessionValidationIT {

    private static final String ISSUER =
            "http://localhost:8180/realms/company";

    private static final String SUBJECT = "user-101";

    private static final String SESSION_ID = "session-001";

    private static final long IDLE_TIMEOUT = 900000L;

    private static final long ABSOLUTE_TIMEOUT = 28800000L;

    private static final long RETENTION = 3600000L;

    private static final RedisScript<String> VALIDATE_SCRIPT =
            RedisSessionScriptExecutor.loadScript(
                    "redis/session/validate.lua"
            );

    private static final RedisScript<String> REVOKE_SCRIPT =
            RedisSessionScriptExecutor.loadScript(
                    "redis/session/revoke.lua"
            );

    private static final RedisScript<String> REGISTER_SCRIPT =
            RedisSessionScriptExecutor.loadScript(
                    "redis/session/register.lua"
            );

    private static final RedisScript<String> TIME_SCRIPT =
            new DefaultRedisScript<>(
                    """
                    local t = redis.call('TIME')
                    return string.format(
                        '%.0f',
                        tonumber(t[1]) * 1000
                        + math.floor(tonumber(t[2]) / 1000)
                    )
                    """,
                    String.class
            );

    private static final RedisScript<String> EXPIRY_SCRIPT =
            new DefaultRedisScript<>(
                    """
                    return string.format(
                        '%.0f',
                        redis.call('PEXPIRETIME', KEYS[1])
                    )
                    """,
                    String.class
            );

    private static final RedisScript<String> SET_EXPIRY_SCRIPT =
            new DefaultRedisScript<>(
                    """
                    return tostring(
                        redis.call(
                            'PEXPIREAT',
                            KEYS[1],
                            ARGV[1]
                        )
                    )
                    """,
                    String.class
            );

    private final ApplicationContextRunner contextRunner =
            new ApplicationContextRunner()
                    .withPropertyValues(
                            // Use isolated test configuration.
                            "spring.profiles.active=test",
                            "spring.config.location=classpath:/application.properties",

                            // Use the configured Redis test connection.
                            "spring.data.redis.host=${REDIS_TEST_HOST:127.0.0.1}",

                            // Reuse the local Redis server by default.
                            // CI can override the test port when necessary.
                            "spring.data.redis.port=${REDIS_TEST_PORT:6379}",
                            "spring.data.redis.password=${REDIS_TEST_PASSWORD}",

                            // Prevent session validation tests from modifying
                            // development banking sessions.
                            "spring.data.redis.database=1"
                    )
                    .withInitializer(
                            new ConfigDataApplicationContextInitializer()
                    )
                    .withConfiguration(
                            AutoConfigurations.of(
                                    DataRedisAutoConfiguration.class
                            )
                    );

    @Test
    void validatesActiveSessionWithoutChangingActivity() {

        withRedis(fixture -> {

            fixture.registerFreshSession();

            Map<Object, Object> originalFields =
                    fixture.fields();

            long originalExpiry = fixture.expiry();

            assertThat(fixture.validate())
                    .isEqualTo("ACTIVE");

            // Validation must not touch activity,
            // deadlines or any other stored field.
            assertThat(fixture.fields())
                    .isEqualTo(originalFields);

            assertThat(fixture.expiry())
                    .isEqualTo(originalExpiry);
        });
    }

    @Test
    void missingSessionIsNeverCreated() {

        withRedis(fixture -> {

            assertThat(fixture.validate())
                    .isEqualTo("NOT_FOUND");

            assertThat(
                    fixture.redis().hasKey(fixture.sessionKey())
            ).isFalse();
        });
    }

    @Test
    void rejectsIncorrectSessionIdentity() {

        withRedis(fixture -> {

            fixture.registerFreshSession();

            Map<Object, Object> originalFields =
                    fixture.fields();

            assertThat(
                    fixture.validate(
                            ISSUER,
                            SESSION_ID,
                            "different-user"
                    )
            ).isEqualTo("IDENTITY_MISMATCH");

            assertThat(
                    fixture.validate(
                            "different-issuer",
                            SESSION_ID,
                            SUBJECT
                    )
            ).isEqualTo("IDENTITY_MISMATCH");

            assertThat(
                    fixture.validate(
                            ISSUER,
                            "different-session",
                            SUBJECT
                    )
            ).isEqualTo("IDENTITY_MISMATCH");

            // Unauthorized attempts must not modify state.
            assertThat(fixture.fields())
                    .isEqualTo(originalFields);
        });
    }

    @Test
    void marksIdleExpiredSessionWithoutChangingDeadlines() {

        withRedis(fixture -> {

            long startedAt =
                    fixture.now() - IDLE_TIMEOUT - 1000;

            // Create a structurally valid historical session
            // whose idle deadline has already passed.
            fixture.seedSession(
                    startedAt,
                    startedAt,
                    "ACTIVE"
            );

            Map<Object, Object> originalFields =
                    fixture.fields();

            long originalExpiry = fixture.expiry();

            assertThat(fixture.validate())
                    .isEqualTo("IDLE_EXPIRED");

            assertThat(fixture.fields())
                    .containsEntry(
                            "status",
                            "IDLE_EXPIRED"
                    )
                    .containsEntry(
                            "last_activity_at_ms",
                            originalFields.get(
                                    "last_activity_at_ms"
                            )
                    )
                    .containsEntry(
                            "idle_expires_at_ms",
                            originalFields.get(
                                    "idle_expires_at_ms"
                            )
                    );

            assertThat(fixture.expiry())
                    .isEqualTo(originalExpiry);
        });
    }

    @Test
    void absoluteExpirationTakesPrecedence() {

        withRedis(fixture -> {

            long startedAt =
                    fixture.now() - ABSOLUTE_TIMEOUT - 1000;

            long lastActivityAt =
                    startedAt + ABSOLUTE_TIMEOUT - 60000;

            // Both deadlines have passed, but the record
            // still exists within its retention period.
            fixture.seedSession(
                    startedAt,
                    lastActivityAt,
                    "ACTIVE"
            );

            assertThat(fixture.validate())
                    .isEqualTo("ABSOLUTE_EXPIRED");

            assertThat(fixture.fields())
                    .containsEntry(
                            "status",
                            "ABSOLUTE_EXPIRED"
                    );
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "REVOKED",
            "IDLE_EXPIRED",
            "ABSOLUTE_EXPIRED"
    })
    void preservesTerminalSessionStates(String status) {

        withRedis(fixture -> {

            fixture.registerFreshSession();

            fixture.redis().opsForHash().put(
                    fixture.sessionKey(),
                    "status",
                    status
            );

            Map<Object, Object> originalFields =
                    fixture.fields();

            assertThat(fixture.validate())
                    .isEqualTo(status);

            assertThat(fixture.fields())
                    .isEqualTo(originalFields);
        });
    }

    @Test
    void rejectsObsoleteRecoveryGeneration() {

        withRedis(fixture -> {

            fixture.registerFreshSession();

            fixture.redis().opsForValue().set(
                    fixture.gateKey(),
                    "2",
                    Duration.ofMinutes(5)
            );

            Map<Object, Object> originalFields =
                    fixture.fields();

            assertThat(fixture.validate())
                    .isEqualTo("REVOKED");

            // Generation invalidation must not rewrite
            // or reactivate the existing session.
            assertThat(fixture.fields())
                    .isEqualTo(originalFields);
        });
    }

    @Test
    void failsClosedWhenRecoveryGateIsUnavailable() {

        withRedis(fixture -> {

            fixture.registerFreshSession();

            fixture.redis().delete(
                    fixture.gateKey()
            );

            assertThat(fixture.validate())
                    .isEqualTo("UNAVAILABLE");

            fixture.redis().opsForValue().set(
                    fixture.gateKey(),
                    "invalid-generation",
                    Duration.ofMinutes(5)
            );

            assertThat(fixture.validate())
                    .isEqualTo("UNAVAILABLE");
        });
    }

    @Test
    void rejectsMissingMandatorySessionField() {

        withRedis(fixture -> {

            fixture.registerFreshSession();

            fixture.redis().opsForHash().delete(
                    fixture.sessionKey(),
                    "idle_timeout_ms"
            );

            assertThat(fixture.validate())
                    .isEqualTo("INVALID_STATE");
        });
    }

    @Test
    void rejectsInconsistentStoredDeadline() {

        withRedis(fixture -> {

            fixture.registerFreshSession();

            fixture.redis().opsForHash().put(
                    fixture.sessionKey(),
                    "idle_expires_at_ms",
                    Long.toString(
                            fixture.now() + 3600000
                    )
            );

            // A corrupted deadline must not extend
            // the session's permitted inactivity period.
            assertThat(fixture.validate())
                    .isEqualTo("INVALID_STATE");
        });
    }

    @Test
    void rejectsRecordWithoutPhysicalExpiration() {

        withRedis(fixture -> {

            fixture.registerFreshSession();

            fixture.redis().persist(
                    fixture.sessionKey()
            );

            assertThat(fixture.validate())
                    .isEqualTo("INVALID_STATE");
        });
    }

    @Test
    void revocationMarkerBlocksAccess() {

        withRedis(fixture -> {

            long expiresAt = fixture.now() + 300000;

            fixture.redis().opsForHash().putAll(
                    fixture.sessionKey(),
                    Map.of(
                            "record_kind", "REVOCATION_MARKER",
                            "issuer", ISSUER,
                            "session_id", SESSION_ID,
                            "status", "REVOKED",
                            "retention_expires_at_ms",
                            Long.toString(expiresAt)
                    )
            );

            fixture.setExpiry(expiresAt);

            assertThat(fixture.validate())
                    .isEqualTo("REVOKED");
        });
    }

    @Test
    void rejectsClockRollback() {

        withRedis(fixture -> {

            long futureStart = fixture.now() + 60000;

            fixture.seedSession(
                    futureStart,
                    futureStart,
                    "ACTIVE"
            );

            // A future activity timestamp represents
            // inconsistent storage-side time.
            assertThat(fixture.validate())
                    .isEqualTo("INVALID_STATE");
        });
    }

    @Test
    void rejectsUnexpectedRedisRecordType() {

        withRedis(fixture -> {

            fixture.redis().opsForValue().set(
                    fixture.sessionKey(),
                    "unexpected-value",
                    Duration.ofMinutes(5)
            );

            assertThat(fixture.validate())
                    .isEqualTo("INVALID_STATE");
        });
    }
    @Test
    void qualifyingActivityExtendsIdleDeadline() {

        withRedis(fixture -> {

            long startedAt =
                    fixture.now() - 600000;

            // Session started ten minutes ago.
            fixture.seedSession(
                    startedAt,
                    startedAt,
                    "ACTIVE"
            );

            Map<Object, Object> originalFields =
                    fixture.fields();

            long originalExpiry = fixture.expiry();

            long beforeActivity = fixture.now();

            assertThat(fixture.recordActivity())
                    .isEqualTo("ACTIVE");

            long afterActivity = fixture.now();

            Map<Object, Object> updatedFields =
                    fixture.fields();

            long lastActivityAt = Long.parseLong(
                    updatedFields.get(
                            "last_activity_at_ms"
                    ).toString()
            );

            long idleExpiresAt = Long.parseLong(
                    updatedFields.get(
                            "idle_expires_at_ms"
                    ).toString()
            );

            // Activity must use Redis execution time,
            // not the original authentication timestamp.
            assertThat(lastActivityAt)
                    .isBetween(beforeActivity, afterActivity)
                    .isGreaterThan(startedAt);

            assertThat(idleExpiresAt)
                    .isEqualTo(lastActivityAt + IDLE_TIMEOUT);

            // Every other field must remain unchanged.
            Map<Object, Object> expectedFields =
                    new java.util.HashMap<>(originalFields);

            expectedFields.put(
                    "last_activity_at_ms",
                    Long.toString(lastActivityAt)
            );

            expectedFields.put(
                    "idle_expires_at_ms",
                    Long.toString(idleExpiresAt)
            );

            assertThat(updatedFields)
                    .isEqualTo(expectedFields);

            assertThat(fixture.expiry())
                    .isEqualTo(originalExpiry);

            // The updated session must remain consistent
            // with the separate validation script.
            assertThat(fixture.validate())
                    .isEqualTo("ACTIVE");
        });
    }
    @Test
    void activityCannotExtendAbsoluteDeadline() {

        withRedis(fixture -> {

            long now = fixture.now();

            // Only two minutes remain before the
            // session reaches its absolute deadline.
            long startedAt =
                    now - ABSOLUTE_TIMEOUT + 120000;

            long lastActivityAt =
                    now - 60000;

            fixture.seedSession(
                    startedAt,
                    lastActivityAt,
                    "ACTIVE"
            );

            long absoluteExpiresAt =
                    startedAt + ABSOLUTE_TIMEOUT;

            long originalExpiry = fixture.expiry();

            assertThat(fixture.recordActivity())
                    .isEqualTo("ACTIVE");

            assertThat(fixture.fields())
                    .containsEntry(
                            "idle_expires_at_ms",
                            Long.toString(absoluteExpiresAt)
                    )
                    .containsEntry(
                            "absolute_expires_at_ms",
                            Long.toString(absoluteExpiresAt)
                    );

            assertThat(fixture.expiry())
                    .isEqualTo(originalExpiry);
        });
    }
    @Test
    void activityCannotReviveIdleExpiredSession() {

        withRedis(fixture -> {

            long startedAt =
                    fixture.now() - IDLE_TIMEOUT - 1000;

            fixture.seedSession(
                    startedAt,
                    startedAt,
                    "ACTIVE"
            );

            Map<Object, Object> originalFields =
                    fixture.fields();

            long originalExpiry = fixture.expiry();

            assertThat(fixture.recordActivity())
                    .isEqualTo("IDLE_EXPIRED");

            // Expiration may update status, but must not
            // extend the inactivity deadline.
            Map<Object, Object> expectedFields =
                    new java.util.HashMap<>(originalFields);

            expectedFields.put(
                    "status",
                    "IDLE_EXPIRED"
            );

            assertThat(fixture.fields())
                    .isEqualTo(expectedFields);

            assertThat(fixture.expiry())
                    .isEqualTo(originalExpiry);
        });
    }
    @Test
    void activityCannotReviveAbsoluteExpiredSession() {

        withRedis(fixture -> {

            long startedAt =
                    fixture.now() - ABSOLUTE_TIMEOUT - 1000;

            long lastActivityAt =
                    startedAt + ABSOLUTE_TIMEOUT - 60000;

            fixture.seedSession(
                    startedAt,
                    lastActivityAt,
                    "ACTIVE"
            );

            Map<Object, Object> originalFields =
                    fixture.fields();

            assertThat(fixture.recordActivity())
                    .isEqualTo("ABSOLUTE_EXPIRED");

            Map<Object, Object> expectedFields =
                    new java.util.HashMap<>(originalFields);

            expectedFields.put(
                    "status",
                    "ABSOLUTE_EXPIRED"
            );

            assertThat(fixture.fields())
                    .isEqualTo(expectedFields);
        });
    }
    @ParameterizedTest
    @ValueSource(strings = {
            "REVOKED",
            "IDLE_EXPIRED",
            "ABSOLUTE_EXPIRED"
    })
    void activityCannotChangeTerminalSession(String status) {

        withRedis(fixture -> {

            fixture.registerFreshSession();

            // Simulate a previously terminated session.
            fixture.redis().opsForHash().put(
                    fixture.sessionKey(),
                    "status",
                    status
            );

            Map<Object, Object> originalFields =
                    fixture.fields();

            long originalExpiry = fixture.expiry();

            assertThat(fixture.recordActivity())
                    .isEqualTo(status);

            assertThat(fixture.fields())
                    .isEqualTo(originalFields);

            assertThat(fixture.expiry())
                    .isEqualTo(originalExpiry);
        });
    }
    @Test
    void activityDoesNotCreateMissingSession() {

        withRedis(fixture -> {

            assertThat(fixture.recordActivity())
                    .isEqualTo("NOT_FOUND");

            assertThat(
                    fixture.redis().hasKey(
                            fixture.sessionKey()
                    )
            ).isFalse();
        });
    }
    @Test
    void activityRejectsIncorrectSessionOwner() {

        withRedis(fixture -> {

            fixture.registerFreshSession();

            Map<Object, Object> originalFields =
                    fixture.fields();

            assertThat(
                    fixture.recordActivity(
                            ISSUER,
                            SESSION_ID,
                            "different-user"
                    )
            ).isEqualTo("IDENTITY_MISMATCH");

            // An unauthorized request must not keep
            // another user's session alive.
            assertThat(fixture.fields())
                    .isEqualTo(originalFields);
        });
    }
    @Test
    void activityRejectsObsoleteRecoveryGeneration() {

        withRedis(fixture -> {

            fixture.registerFreshSession();

            fixture.redis().opsForValue().set(
                    fixture.gateKey(),
                    "2",
                    Duration.ofMinutes(5)
            );

            Map<Object, Object> originalFields =
                    fixture.fields();

            assertThat(fixture.recordActivity())
                    .isEqualTo("REVOKED");

            assertThat(fixture.fields())
                    .isEqualTo(originalFields);
        });
    }
    @Test
    void activityFailsClosedWhenRecoveryGateIsUnavailable() {

        withRedis(fixture -> {

            fixture.registerFreshSession();

            fixture.redis().delete(
                    fixture.gateKey()
            );

            Map<Object, Object> originalFields =
                    fixture.fields();

            assertThat(fixture.recordActivity())
                    .isEqualTo("UNAVAILABLE");

            assertThat(fixture.fields())
                    .isEqualTo(originalFields);
        });
    }
    @Test
    void activityRejectsCorruptedSessionData() {

        withRedis(fixture -> {

            fixture.registerFreshSession();

            fixture.redis().opsForHash().delete(
                    fixture.sessionKey(),
                    "idle_timeout_ms"
            );

            Map<Object, Object> originalFields =
                    fixture.fields();

            // Activity must not repair an invalid session
            // by silently introducing default timeout values.
            assertThat(fixture.recordActivity())
                    .isEqualTo("INVALID_STATE");

            assertThat(fixture.fields())
                    .isEqualTo(originalFields);
        });
    }
    @Test
    void activityCannotReplaceRevocationMarker() {

        withRedis(fixture -> {

            long expiresAt =
                    fixture.now() + 300000;

            fixture.redis().opsForHash().putAll(
                    fixture.sessionKey(),
                    Map.of(
                            "record_kind", "REVOCATION_MARKER",
                            "issuer", ISSUER,
                            "session_id", SESSION_ID,
                            "status", "REVOKED",
                            "retention_expires_at_ms",
                            Long.toString(expiresAt)
                    )
            );

            fixture.setExpiry(expiresAt);

            Map<Object, Object> originalFields =
                    fixture.fields();

            assertThat(fixture.recordActivity())
                    .isEqualTo("REVOKED");

            assertThat(fixture.fields())
                    .isEqualTo(originalFields);

            assertThat(fixture.expiry())
                    .isEqualTo(expiresAt);
        });
    }
    @Test
    void userLogoutRevokesActiveSession() {

        withRedis(fixture -> {

            fixture.registerFreshSession();

            Map<Object, Object> originalFields =
                    fixture.fields();

            long originalExpiry = fixture.expiry();

            assertThat(fixture.revoke())
                    .isEqualTo("REVOKED");

            Map<Object, Object> expectedFields =
                    new java.util.HashMap<>(originalFields);

            expectedFields.put("status", "REVOKED");

            // Logout must change only the lifecycle status.
            assertThat(fixture.fields())
                    .isEqualTo(expectedFields);

            assertThat(fixture.expiry())
                    .isEqualTo(originalExpiry);

            // Neither validation nor activity may revive it.
            assertThat(fixture.validate())
                    .isEqualTo("REVOKED");

            assertThat(fixture.recordActivity())
                    .isEqualTo("REVOKED");
        });
    }
    @Test
    void providerCanRevokeRegisteredSession() {

        withRedis(fixture -> {

            fixture.registerFreshSession();

            long originalExpiry = fixture.expiry();

            // Trusted provider termination does not require
            // the terminated user's subject.
            assertThat(fixture.revokeFromProvider())
                    .isEqualTo("REVOKED");

            assertThat(fixture.fields())
                    .containsEntry("status", "REVOKED")
                    .containsEntry("subject", SUBJECT);

            assertThat(fixture.expiry())
                    .isEqualTo(originalExpiry);

            assertThat(fixture.validate())
                    .isEqualTo("REVOKED");
        });
    }
    @Test
    void rejectsRevocationByIncorrectSessionOwner() {

        withRedis(fixture -> {

            fixture.registerFreshSession();

            Map<Object, Object> originalFields =
                    fixture.fields();

            assertThat(
                    fixture.revokeAsUser("different-user")
            ).isEqualTo("IDENTITY_MISMATCH");

            // Unauthorized logout must not modify
            // another user's session.
            assertThat(fixture.fields())
                    .isEqualTo(originalFields);

            assertThat(fixture.validate())
                    .isEqualTo("ACTIVE");
        });
    }
    @ParameterizedTest
    @ValueSource(strings = {
            "REVOKED",
            "IDLE_EXPIRED",
            "ABSOLUTE_EXPIRED"
    })
    void revocationPreservesExistingTerminalState(
            String status
    ) {

        withRedis(fixture -> {

            fixture.registerFreshSession();

            fixture.redis().opsForHash().put(
                    fixture.sessionKey(),
                    "status",
                    status
            );

            Map<Object, Object> originalFields =
                    fixture.fields();

            long originalExpiry = fixture.expiry();

            assertThat(fixture.revoke())
                    .isEqualTo("ALREADY_TERMINAL");

            assertThat(fixture.revokeFromProvider())
                    .isEqualTo("ALREADY_TERMINAL");

            // Duplicate logout must preserve the original
            // terminal state and retention deadline.
            assertThat(fixture.fields())
                    .isEqualTo(originalFields);

            assertThat(fixture.expiry())
                    .isEqualTo(originalExpiry);
        });
    }
    @Test
    void providerRevocationCreatesBlockingMarker() {

        withRedis(fixture -> {

            long authenticatedAt = fixture.now();

            assertThat(fixture.revokeFromProvider())
                    .isEqualTo("REVOKED");

            Map<Object, Object> marker =
                    fixture.fields();

            assertThat(marker)
                    .hasSize(5)
                    .containsEntry(
                            "record_kind",
                            "REVOCATION_MARKER"
                    )
                    .containsEntry("issuer", ISSUER)
                    .containsEntry("session_id", SESSION_ID)
                    .containsEntry("status", "REVOKED")
                    .doesNotContainKey("subject");

            long retentionExpiresAt = Long.parseLong(
                    marker.get(
                            "retention_expires_at_ms"
                    ).toString()
            );

            assertThat(fixture.expiry())
                    .isEqualTo(retentionExpiresAt);

            // A delayed registration must not replace
            // the revocation marker.
            assertThat(
                    fixture.attemptRegistration(
                            authenticatedAt
                    )
            ).isEqualTo("REJECTED");

            assertThat(fixture.validate())
                    .isEqualTo("REVOKED");

            assertThat(fixture.recordActivity())
                    .isEqualTo("REVOKED");

            assertThat(fixture.fields())
                    .isEqualTo(marker);
        });
    }
    @Test
    void userRevocationCreatesMarkerWithVerifiedOwner() {

        withRedis(fixture -> {

            long authenticatedAt = fixture.now();

            assertThat(fixture.revoke())
                    .isEqualTo("REVOKED");

            assertThat(fixture.fields())
                    .hasSize(6)
                    .containsEntry(
                            "record_kind",
                            "REVOCATION_MARKER"
                    )
                    .containsEntry("subject", SUBJECT)
                    .containsEntry("status", "REVOKED");

            assertThat(
                    fixture.attemptRegistration(
                            authenticatedAt
                    )
            ).isEqualTo("REJECTED");

            assertThat(
                    fixture.revokeAsUser("different-user")
            ).isEqualTo("IDENTITY_MISMATCH");

            assertThat(fixture.revoke())
                    .isEqualTo("ALREADY_TERMINAL");
        });
    }
    @Test
    void duplicateProviderRevocationPreservesMarker() {

        withRedis(fixture -> {

            assertThat(fixture.revokeFromProvider())
                    .isEqualTo("REVOKED");

            Map<Object, Object> originalMarker =
                    fixture.fields();

            long originalExpiry = fixture.expiry();

            assertThat(fixture.revokeFromProvider())
                    .isEqualTo("ALREADY_TERMINAL");

            // The marker does not contain an owner,
            // so USER mode cannot establish ownership.
            assertThat(fixture.revoke())
                    .isEqualTo("IDENTITY_MISMATCH");

            assertThat(fixture.fields())
                    .isEqualTo(originalMarker);

            assertThat(fixture.expiry())
                    .isEqualTo(originalExpiry);
        });
    }
    @Test
    void revocationFailsClosedWithoutRecoveryGate() {

        withRedis(fixture -> {

            fixture.registerFreshSession();

            Map<Object, Object> originalFields =
                    fixture.fields();

            fixture.redis().delete(fixture.gateKey());

            // An unavailable recovery gate prevents
            // the operation from reporting successful logout.
            assertThat(fixture.revoke())
                    .isEqualTo("UNAVAILABLE");

            assertThat(fixture.revokeFromProvider())
                    .isEqualTo("UNAVAILABLE");

            assertThat(fixture.fields())
                    .isEqualTo(originalFields);

            assertThat(fixture.validate())
                    .isEqualTo("UNAVAILABLE");
        });
    }
    @Test
    void canRevokeSessionFromObsoleteGeneration() {

        withRedis(fixture -> {

            fixture.registerFreshSession();

            fixture.redis().opsForValue().set(
                    fixture.gateKey(),
                    "2",
                    Duration.ofMinutes(5)
            );

            // Revoking an obsolete session must not
            // migrate it into the current generation.
            assertThat(fixture.revokeFromProvider())
                    .isEqualTo("REVOKED");

            assertThat(fixture.fields())
                    .containsEntry("status", "REVOKED")
                    .containsEntry("generation", "1");
        });
    }
    @Test
    void revocationRejectsMissingPhysicalExpiration() {

        withRedis(fixture -> {

            fixture.registerFreshSession();

            fixture.redis().persist(
                    fixture.sessionKey()
            );

            Map<Object, Object> originalFields =
                    fixture.fields();

            assertThat(fixture.revoke())
                    .isEqualTo("UNAVAILABLE");

            assertThat(fixture.fields())
                    .isEqualTo(originalFields);

            // Invalid stored state must not permit access.
            assertThat(fixture.validate())
                    .isEqualTo("INVALID_STATE");
        });
    }
    @Test
    void concurrentActivityAndRevocationCannotReactivateSession() {

        withRedis(fixture -> {

            fixture.registerFreshSession();

            long originalExpiry = fixture.expiry();

            // Java 21 supports automatic ExecutorService cleanup.
            try (var pool = Executors.newFixedThreadPool(2)) {

                CompletableFuture<Void> start =
                        new CompletableFuture<>();

                CompletableFuture<String> activity =
                        CompletableFuture.supplyAsync(
                                () -> {
                                    start.join();
                                    return fixture.recordActivity();
                                },
                                pool
                        );

                CompletableFuture<String> revocation =
                        CompletableFuture.supplyAsync(
                                () -> {
                                    start.join();
                                    return fixture.revoke();
                                },
                                pool
                        );

                // Release both operations concurrently.
                start.complete(null);

                String activityResult = activity
                        .orTimeout(10, TimeUnit.SECONDS)
                        .join();

                String revocationResult = revocation
                        .orTimeout(10, TimeUnit.SECONDS)
                        .join();

                // Activity may execute before or after logout.
                assertThat(activityResult)
                        .isIn("ACTIVE", "REVOKED");

                assertThat(revocationResult)
                        .isEqualTo("REVOKED");
            }

            // Regardless of execution order, the final
            // session state must remain revoked.
            assertThat(fixture.fields())
                    .containsEntry("status", "REVOKED");

            assertThat(fixture.validate())
                    .isEqualTo("REVOKED");

            assertThat(fixture.recordActivity())
                    .isEqualTo("REVOKED");

            assertThat(fixture.expiry())
                    .isEqualTo(originalExpiry);
        });
    }
    @Test
    void verifiesCompleteBankingSessionLifecycle() {

        withRedis(fixture -> {

            long authenticatedAt = fixture.now();

            // Step 1: Register a newly authenticated session.
            assertThat(
                    fixture.attemptRegistration(authenticatedAt)
            ).isEqualTo("CREATED");

            long originalExpiry = fixture.expiry();

            Map<Object, Object> originalFields =
                    fixture.fields();

            // Step 2: Validate the existing session.
            assertThat(fixture.validate())
                    .isEqualTo("ACTIVE");

            assertThat(fixture.fields())
                    .isEqualTo(originalFields);

            // Step 3: Record qualifying user activity.
            assertThat(fixture.recordActivity())
                    .isEqualTo("ACTIVE");

            // Activity must preserve the original absolute
            // deadline and physical retention deadline.
            assertThat(fixture.fields())
                    .containsEntry(
                            "started_at_ms",
                            originalFields.get("started_at_ms")
                    )
                    .containsEntry(
                            "absolute_expires_at_ms",
                            originalFields.get(
                                    "absolute_expires_at_ms"
                            )
                    );

            assertThat(fixture.expiry())
                    .isEqualTo(originalExpiry);

            // Step 4: Duplicate registration must not
            // reset the activity or expiration deadlines.
            Map<Object, Object> beforeDuplicate =
                    fixture.fields();

            assertThat(
                    fixture.attemptRegistration(authenticatedAt)
            ).isEqualTo("ALREADY_REGISTERED");

            assertThat(fixture.fields())
                    .isEqualTo(beforeDuplicate);

            // Step 5: Explicitly revoke the session.
            assertThat(fixture.revoke())
                    .isEqualTo("REVOKED");

            // Step 6: Reject subsequent session usage.
            assertThat(fixture.validate())
                    .isEqualTo("REVOKED");

            assertThat(fixture.recordActivity())
                    .isEqualTo("REVOKED");

            // Step 7: Replaying the original registration
            // event must not reactivate the session.
            assertThat(
                    fixture.attemptRegistration(authenticatedAt)
            ).isEqualTo("REJECTED");

            assertThat(fixture.fields())
                    .containsEntry("status", "REVOKED");

            assertThat(fixture.expiry())
                    .isEqualTo(originalExpiry);
        });
    }
    @Test
    void concurrentRegistrationCreatesOnlyOneSession() {

        withRedis(fixture -> {

            long authenticatedAt = fixture.now();

            try (var pool = Executors.newFixedThreadPool(2)) {

                CompletableFuture<Void> start =
                        new CompletableFuture<>();

                CompletableFuture<String> first =
                        CompletableFuture.supplyAsync(
                                () -> {
                                    start.join();

                                    return fixture.attemptRegistration(
                                            authenticatedAt
                                    );
                                },
                                pool
                        );

                CompletableFuture<String> second =
                        CompletableFuture.supplyAsync(
                                () -> {
                                    start.join();

                                    return fixture.attemptRegistration(
                                            authenticatedAt
                                    );
                                },
                                pool
                        );

                // Release both competing registrations.
                start.complete(null);

                String firstResult = first
                        .orTimeout(10, TimeUnit.SECONDS)
                        .join();

                String secondResult = second
                        .orTimeout(10, TimeUnit.SECONDS)
                        .join();

                // Exactly one registration must create
                // the session. The other must be idempotent.
                assertThat(
                        List.of(firstResult, secondResult)
                ).containsExactlyInAnyOrder(
                        "CREATED",
                        "ALREADY_REGISTERED"
                );
            }

            assertThat(fixture.fields())
                    .hasSize(15)
                    .containsEntry("status", "ACTIVE")
                    .containsEntry(
                            "registration_event_id",
                            "event-001"
                    )
                    .containsEntry(
                            "started_at_ms",
                            Long.toString(authenticatedAt)
                    )
                    .containsEntry(
                            "last_activity_at_ms",
                            Long.toString(authenticatedAt)
                    );

            // Concurrent registration must not extend
            // the original retention deadline.
            assertThat(fixture.expiry())
                    .isEqualTo(
                            authenticatedAt
                                    + ABSOLUTE_TIMEOUT
                                    + RETENTION
                    );

            assertThat(fixture.validate())
                    .isEqualTo("ACTIVE");
        });
    }
    @Test
    void concurrentRegistrationAndRevocationCannotLeaveActiveSession() {

        withRedis(fixture -> {

            long authenticatedAt = fixture.now();

            try (var pool = Executors.newFixedThreadPool(2)) {

                CompletableFuture<Void> start =
                        new CompletableFuture<>();

                CompletableFuture<String> registration =
                        CompletableFuture.supplyAsync(
                                () -> {

                                    start.join();

                                    return fixture.attemptRegistration(
                                            authenticatedAt
                                    );
                                },
                                pool
                        );

                CompletableFuture<String> revocation =
                        CompletableFuture.supplyAsync(
                                () -> {

                                    start.join();

                                    return fixture.revokeFromProvider();
                                },
                                pool
                        );

                start.complete(null);

                String registrationResult = registration
                        .orTimeout(10, TimeUnit.SECONDS)
                        .join();

                String revocationResult = revocation
                        .orTimeout(10, TimeUnit.SECONDS)
                        .join();

                // Registration may execute before revocation
                // or be rejected by an existing marker.
                assertThat(registrationResult)
                        .isIn("CREATED", "REJECTED");

                assertThat(revocationResult)
                        .isEqualTo("REVOKED");

                String expectedRecordKind =
                        registrationResult.equals("CREATED")
                                ? "SESSION"
                                : "REVOCATION_MARKER";

                assertThat(fixture.fields())
                        .containsEntry(
                                "record_kind",
                                expectedRecordKind
                        );
            }

            // Regardless of execution order, no subsequent
            // request may use or reactivate the session.
            assertThat(fixture.fields())
                    .containsEntry("status", "REVOKED");

            assertThat(fixture.validate())
                    .isEqualTo("REVOKED");

            assertThat(fixture.recordActivity())
                    .isEqualTo("REVOKED");

            assertThat(
                    fixture.attemptRegistration(authenticatedAt)
            ).isEqualTo("REJECTED");
        });
    }
    @ParameterizedTest
    @ValueSource(strings = {
            "",
            "UNKNOWN",
            "activity",
            "REGISTER",
            "REVOKE"
    })
    void rejectsUnsupportedAccessMode(String mode) {

        withRedis(fixture -> {

            fixture.registerFreshSession();

            Map<Object, Object> originalFields =
                    fixture.fields();

            long originalExpiry = fixture.expiry();

            String result = fixture.executor().execute(
                    VALIDATE_SCRIPT,
                    List.of(
                            fixture.sessionKey(),
                            fixture.gateKey()
                    ),
                    ISSUER,
                    SESSION_ID,
                    SUBJECT,
                    mode
            );

            assertThat(result)
                    .isEqualTo("INVALID_STATE");

            // Invalid execution modes must never modify
            // session state or extend its lifetime.
            assertThat(fixture.fields())
                    .isEqualTo(originalFields);

            assertThat(fixture.expiry())
                    .isEqualTo(originalExpiry);
        });
    }
    @Test
    void rejectsMissingAccessMode() {

        withRedis(fixture -> {

            fixture.registerFreshSession();

            Map<Object, Object> originalFields =
                    fixture.fields();

            long originalExpiry = fixture.expiry();

            String result = fixture.executor().execute(
                    VALIDATE_SCRIPT,
                    List.of(
                            fixture.sessionKey(),
                            fixture.gateKey()
                    ),
                    ISSUER,
                    SESSION_ID,
                    SUBJECT
            );

            // A malformed internal script invocation
            // must fail closed without modifying the session.
            assertThat(result)
                    .isEqualTo("INVALID_STATE");

            assertThat(fixture.fields())
                    .isEqualTo(originalFields);

            assertThat(fixture.expiry())
                    .isEqualTo(originalExpiry);
        });
    }

    private void withRedis(Consumer<Fixture> test) {

        contextRunner.run(context -> {

            assertThat(context).hasNotFailed();
            // Verify Redis database isolation before
            // performing any session validation operations.
            assertThat(
                    context.getBean(LettuceConnectionFactory.class)
                            .getDatabase()
            ).isEqualTo(1);

            StringRedisTemplate redis =
                    context.getBean(StringRedisTemplate.class);

            RedisSessionScriptExecutor executor =
                    new RedisSessionScriptExecutor(redis);

            String suffix = UUID.randomUUID().toString();

            // Never access the actual production recovery gate.
            Fixture fixture = new Fixture(
                    redis,
                    executor,
                    "banking:test:validation:" + suffix,
                    "banking:test:gate:" + suffix
            );

            try {

                redis.opsForValue().set(
                        fixture.gateKey(),
                        "1",
                        Duration.ofMinutes(5)
                );

                test.accept(fixture);

            } finally {

                // Remove only records created by this test.
                redis.delete(
                        List.of(
                                fixture.sessionKey(),
                                fixture.gateKey()
                        )
                );
            }
        });
    }

    private record Fixture(
            StringRedisTemplate redis,
            RedisSessionScriptExecutor executor,
            String sessionKey,
            String gateKey
    ) {

        long now() {

            return Long.parseLong(
                    executor.execute(
                            TIME_SCRIPT,
                            List.of()
                    )
            );
        }

        long expiry() {

            return Long.parseLong(
                    executor.execute(
                            EXPIRY_SCRIPT,
                            List.of(sessionKey)
                    )
            );
        }

        void setExpiry(long expiresAt) {

            assertThat(
                    executor.execute(
                            SET_EXPIRY_SCRIPT,
                            List.of(sessionKey),
                            Long.toString(expiresAt)
                    )
            ).isEqualTo("1");
        }

        void registerFreshSession() {

            // Use the actual registration script for
            // ordinary active-session test fixtures.
            assertThat(
                    executor.execute(
                            REGISTER_SCRIPT,
                            List.of(sessionKey, gateKey),
                            ISSUER,
                            SESSION_ID,
                            SUBJECT,
                            Long.toString(now()),
                            "event-001",
                            "1",
                            Long.toString(IDLE_TIMEOUT),
                            Long.toString(ABSOLUTE_TIMEOUT),
                            Long.toString(RETENTION)
                    )
            ).isEqualTo("CREATED");
        }

        String validate() {

            return validate(
                    ISSUER,
                    SESSION_ID,
                    SUBJECT
            );
        }

        String validate(
                String issuer,
                String sessionId,
                String subject
        ) {

            return executor.execute(
                    VALIDATE_SCRIPT,
                    List.of(sessionKey, gateKey),
                    issuer,
                    sessionId,
                    subject,
                    "VALIDATE"
            );
        }
        String recordActivity() {

            return recordActivity(
                    ISSUER,
                    SESSION_ID,
                    SUBJECT
            );
        }

        String recordActivity(
                String issuer,
                String sessionId,
                String subject
        ) {

            return executor.execute(
                    VALIDATE_SCRIPT,
                    List.of(sessionKey, gateKey),
                    issuer,
                    sessionId,
                    subject,
                    "ACTIVITY"
            );
        }
        String revoke() {

            return revokeAsUser(SUBJECT);
        }

        String revokeAsUser(String subject) {

            return executor.execute(
                    REVOKE_SCRIPT,
                    List.of(sessionKey, gateKey),
                    ISSUER,
                    SESSION_ID,
                    subject,
                    "USER"
            );
        }

        String revokeFromProvider() {

            return executor.execute(
                    REVOKE_SCRIPT,
                    List.of(sessionKey, gateKey),
                    ISSUER,
                    SESSION_ID,
                    "",
                    "PROVIDER"
            );
        }

        String attemptRegistration(long startedAt) {

            return executor.execute(
                    REGISTER_SCRIPT,
                    List.of(sessionKey, gateKey),
                    ISSUER,
                    SESSION_ID,
                    SUBJECT,
                    Long.toString(startedAt),
                    "event-001",
                    "1",
                    Long.toString(IDLE_TIMEOUT),
                    Long.toString(ABSOLUTE_TIMEOUT),
                    Long.toString(RETENTION)
            );
        }

        Map<Object, Object> fields() {

            return redis.opsForHash().entries(sessionKey);
        }

        void seedSession(
                long startedAt,
                long lastActivityAt,
                String status
        ) {

            long absoluteExpiresAt =
                    startedAt + ABSOLUTE_TIMEOUT;

            long idleExpiresAt = Math.min(
                    lastActivityAt + IDLE_TIMEOUT,
                    absoluteExpiresAt
            );

            long retentionExpiresAt =
                    absoluteExpiresAt + RETENTION;

            // Test-only fixture: construct historical states
            // without waiting for real timeout durations.
            redis.opsForHash().putAll(
                    sessionKey,
                    Map.ofEntries(
                            Map.entry("record_kind", "SESSION"),
                            Map.entry("issuer", ISSUER),
                            Map.entry("subject", SUBJECT),
                            Map.entry("session_id", SESSION_ID),
                            Map.entry("status", status),
                            Map.entry(
                                    "started_at_ms",
                                    Long.toString(startedAt)
                            ),
                            Map.entry(
                                    "last_activity_at_ms",
                                    Long.toString(lastActivityAt)
                            ),
                            Map.entry(
                                    "idle_expires_at_ms",
                                    Long.toString(idleExpiresAt)
                            ),
                            Map.entry(
                                    "absolute_expires_at_ms",
                                    Long.toString(absoluteExpiresAt)
                            ),
                            Map.entry(
                                    "retention_expires_at_ms",
                                    Long.toString(retentionExpiresAt)
                            ),
                            Map.entry(
                                    "idle_timeout_ms",
                                    Long.toString(IDLE_TIMEOUT)
                            ),
                            Map.entry(
                                    "absolute_timeout_ms",
                                    Long.toString(ABSOLUTE_TIMEOUT)
                            ),
                            Map.entry(
                                    "terminal_retention_ms",
                                    Long.toString(RETENTION)
                            ),
                            Map.entry(
                                    "registration_event_id",
                                    "event-001"
                            ),
                            Map.entry("generation", "1")
                    )
            );

            setExpiry(retentionExpiresAt);
        }
    }
}