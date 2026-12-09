package com.commercialbanking.security.session.infrastructure.redis;

import org.junit.jupiter.api.Test;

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
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;


import static org.assertj.core.api.Assertions.assertThat;

class RedisSessionRegistrationIT {

    private static final String ISSUER =
            "http://localhost:8180/realms/company";

    private static final String SESSION_ID = "session-001";

    private static final String SUBJECT = "user-101";

    private static final String EVENT_ID = "event-001";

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

                            // Prevent registration tests from modifying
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
    void createsSessionWithCorrectFieldsAndRetentionDeadline() {

        withRedis(fixture -> {

            long startedAt = fixture.now();

            assertThat(fixture.register(startedAt))
                    .isEqualTo("CREATED");

            Map<Object, Object> fields =
                    fixture.fields();

            assertThat(fields)
                    .hasSize(15)
                    .containsEntry("record_kind", "SESSION")
                    .containsEntry("issuer", ISSUER)
                    .containsEntry("subject", SUBJECT)
                    .containsEntry("session_id", SESSION_ID)
                    .containsEntry("status", "ACTIVE")
                    .containsEntry(
                            "started_at_ms",
                            Long.toString(startedAt)
                    )
                    .containsEntry(
                            "last_activity_at_ms",
                            Long.toString(startedAt)
                    )
                    .containsEntry(
                            "idle_expires_at_ms",
                            Long.toString(startedAt + 900000)
                    )
                    .containsEntry(
                            "absolute_expires_at_ms",
                            Long.toString(startedAt + 28800000)
                    )
                    .containsEntry(
                            "retention_expires_at_ms",
                            Long.toString(startedAt + 32400000)
                    )
                    .containsEntry("idle_timeout_ms", "900000")
                    .containsEntry("absolute_timeout_ms", "28800000")
                    .containsEntry("terminal_retention_ms", "3600000")
                    .containsEntry("registration_event_id", EVENT_ID)
                    .containsEntry("generation", "1");

            // Physical Redis expiration must match
            // the logical record retention deadline.
            assertThat(fixture.expiry())
                    .isEqualTo(startedAt + 32400000);
        });
    }

    @Test
    void duplicateRegistrationDoesNotResetSession() {

        withRedis(fixture -> {

            long startedAt = fixture.now();

            assertThat(fixture.register(startedAt))
                    .isEqualTo("CREATED");

            Map<Object, Object> originalFields =
                    fixture.fields();

            long originalExpiry = fixture.expiry();

            assertThat(fixture.register(startedAt))
                    .isEqualTo("ALREADY_REGISTERED");

            // Idempotent registration must preserve
            // both stored fields and physical expiration.
            assertThat(fixture.fields())
                    .isEqualTo(originalFields);

            assertThat(fixture.expiry())
                    .isEqualTo(originalExpiry);
        });
    }

    @Test
    void rejectsStaleAndFutureAuthenticationEvents() {

        withRedis(fixture -> {

            long now = fixture.now();

            assertThat(fixture.register(now - 120000))
                    .isEqualTo("REJECTED");

            assertThat(fixture.register(now + 120000))
                    .isEqualTo("REJECTED");

            assertThat(
                    fixture.redis().hasKey(fixture.sessionKey())
            ).isFalse();
        });
    }

    @Test
    void rejectsObsoleteRecoveryGeneration() {

        withRedis(fixture -> {

            fixture.redis().opsForValue().set(
                    fixture.gateKey(),
                    "2",
                    Duration.ofMinutes(5)
            );

            assertThat(fixture.register(fixture.now()))
                    .isEqualTo("REJECTED");

            assertThat(
                    fixture.redis().hasKey(fixture.sessionKey())
            ).isFalse();
        });
    }

    @Test
    void failsClosedWhenRecoveryGateIsMissingOrInvalid() {

        withRedis(fixture -> {

            fixture.redis().delete(fixture.gateKey());

            assertThat(fixture.register(fixture.now()))
                    .isEqualTo("UNAVAILABLE");

            fixture.redis().opsForValue().set(
                    fixture.gateKey(),
                    "invalid-generation",
                    Duration.ofMinutes(5)
            );

            assertThat(fixture.register(fixture.now()))
                    .isEqualTo("UNAVAILABLE");

            assertThat(
                    fixture.redis().hasKey(fixture.sessionKey())
            ).isFalse();
        });
    }

    @Test
    void rejectsConflictingRegistrationEvents() {

        withRedis(fixture -> {

            long startedAt = fixture.now();

            assertThat(fixture.register(startedAt))
                    .isEqualTo("CREATED");

            Map<Object, Object> originalFields =
                    fixture.fields();

            assertThat(
                    fixture.register(
                            startedAt,
                            SUBJECT,
                            "different-event"
                    )
            ).isEqualTo("REJECTED");

            assertThat(
                    fixture.register(
                            startedAt,
                            "different-user",
                            EVENT_ID
                    )
            ).isEqualTo("REJECTED");

            assertThat(fixture.fields())
                    .isEqualTo(originalFields);
        });
    }

    @Test
    void cannotRegisterRevokedSessionAgain() {

        withRedis(fixture -> {

            long startedAt = fixture.now();

            assertThat(fixture.register(startedAt))
                    .isEqualTo("CREATED");

            // Simulate the terminal state that the future
            // revocation script will persist.
            fixture.redis().opsForHash().put(
                    fixture.sessionKey(),
                    "status",
                    "REVOKED"
            );

            assertThat(fixture.register(startedAt))
                    .isEqualTo("REJECTED");

            assertThat(fixture.fields())
                    .containsEntry("status", "REVOKED");
        });
    }

    @Test
    void revocationMarkerPreventsDelayedRegistration() {

        withRedis(fixture -> {

            // Simulate a trusted revocation event arriving
            // before the registration event.
            fixture.redis().opsForHash().putAll(
                    fixture.sessionKey(),
                    Map.of(
                            "record_kind", "REVOCATION_MARKER",
                            "issuer", ISSUER,
                            "session_id", SESSION_ID,
                            "status", "REVOKED",
                            "retention_expires_at_ms",
                            Long.toString(
                                    fixture.now() + 300000
                            )
                    )
            );

            fixture.redis().expire(
                    fixture.sessionKey(),
                    Duration.ofMinutes(5)
            );

            assertThat(fixture.register(fixture.now()))
                    .isEqualTo("REJECTED");

            assertThat(fixture.fields())
                    .containsEntry(
                            "record_kind",
                            "REVOCATION_MARKER"
                    )
                    .containsEntry("status", "REVOKED");
        });
    }

    @Test
    void rejectsIncompleteOrPartiallyWrittenSession() {

        withRedis(fixture -> {

            long startedAt = fixture.now();

            assertThat(fixture.register(startedAt))
                    .isEqualTo("CREATED");

            // Simulate a partial write that failed to
            // establish the physical retention deadline.
            fixture.redis().persist(fixture.sessionKey());

            assertThat(fixture.register(startedAt))
                    .isEqualTo("UNAVAILABLE");

            // Simulate a missing mandatory policy field.
            fixture.redis().opsForHash().delete(
                    fixture.sessionKey(),
                    "idle_timeout_ms"
            );

            assertThat(fixture.register(startedAt))
                    .isEqualTo("UNAVAILABLE");
        });
    }

    private void withRedis(Consumer<Fixture> test) {

        contextRunner.run(context -> {

            assertThat(context).hasNotFailed();

            // Verify Redis database isolation before
            // executing any session registration operations.
            assertThat(
                    context.getBean(LettuceConnectionFactory.class)
                            .getDatabase()
            ).isEqualTo(1);

            StringRedisTemplate redis =
                    context.getBean(StringRedisTemplate.class);

            RedisSessionScriptExecutor executor =
                    new RedisSessionScriptExecutor(redis);

            String suffix = UUID.randomUUID().toString();

            // Never use the actual application recovery gate.
            // Each test receives independent disposable keys.
            Fixture fixture = new Fixture(
                    redis,
                    executor,
                    "banking:test:registration:" + suffix,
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

                // Delete only keys owned by this test.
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

        String register(long startedAt) {

            return register(
                    startedAt,
                    SUBJECT,
                    EVENT_ID
            );
        }

        String register(
                long startedAt,
                String subject,
                String eventId
        ) {

            return executor.execute(
                    REGISTER_SCRIPT,
                    List.of(sessionKey, gateKey),
                    ISSUER,
                    SESSION_ID,
                    subject,
                    Long.toString(startedAt),
                    eventId,
                    "1",
                    "900000",
                    "28800000",
                    "3600000"
            );
        }

        Map<Object, Object> fields() {

            return redis.opsForHash().entries(sessionKey);
        }
    }
}