package com.commercialbanking.user.security;

import com.commercialbanking.security.CurrentCompanyIdentity;
import com.commercialbanking.security.session.application.port.BankingSessionStore;
import com.commercialbanking.security.session.domain.SessionIdentity;
import com.commercialbanking.security.session.domain.SessionTimeoutPolicy;
import com.commercialbanking.security.session.infrastructure.redis.RedisSessionConfiguration;
import com.commercialbanking.security.session.infrastructure.redis.RedisSessionKeyFactory;

import org.junit.jupiter.api.Test;

import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.data.redis.autoconfigure.DataRedisAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;

import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;

import java.util.HashMap;
import java.util.concurrent.ThreadLocalRandom;


class RedisCompanyUserSessionActivityIT {

    private static final String ISSUER =
            "http://localhost:8180/realms/company";

    private static final String RECOVERY_GATE =
            "banking:session:v1:recovery-gate";
    /**
     * Delete the recovery gate only when its generation
     * still belongs to the current integration test.
     *
     * The comparison and deletion execute atomically
     * inside Redis to avoid deleting another test's gate.
     */
    private static final DefaultRedisScript<Long>
            DELETE_OWN_RECOVERY_GATE_SCRIPT =
            new DefaultRedisScript<>(
                    """
                    if redis.call('GET', KEYS[1]) == ARGV[1] then
                        return redis.call('DEL', KEYS[1])
                    end
                    return 0
                    """,
                    Long.class
            );

    // Read authoritative Redis server time rather than
    // depending on the workstation's clock.
    private static final DefaultRedisScript<String> TIME_SCRIPT =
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
    /**
     * Session lifecycle conditions tested against actual Redis.
     */
    private enum SessionScenario {

        ABSOLUTE_DEADLINE_CAP,
        IDLE_EXPIRED,
        ABSOLUTE_EXPIRED,
        REVOKED,
        MISSING
    }


    /**
     * Verifies that qualifying company administration activity
     * extends only the authenticated session's inactivity deadline.
     *
     * Each test owns its recovery gate and temporary Redis sessions.
     */
    @Test
    void recordsActivityOnlyForAuthenticatedSession() {

        String password = System.getenv("REDIS_TEST_PASSWORD");

        assertNotNull(
                password,
                "REDIS_TEST_PASSWORD must be configured"
        );

        assertFalse(password.isBlank());

        // Start the common Redis integration context.
        redisContext(password).run(context -> {

            assertNull(context.getStartupFailure());

            var connectionFactory = context.getBean(
                    LettuceConnectionFactory.class
            );

            // SAFETY: Verify the configured Redis connection
            // and ensure that development database 0 is not used.
            assertTestRedisConnection(connectionFactory);

            var redis = context.getBean(
                    StringRedisTemplate.class
            );

            var store = context.getBean(
                    BankingSessionStore.class
            );

            var adapter = context.getBean(
                    RedisCompanyUserSessionActivity.class
            );

            var keyFactory = context.getBean(
                    RedisSessionKeyFactory.class
            );

            var policy = context.getBean(
                    SessionTimeoutPolicy.class
            );

            // Track only session keys created by this test.
            List<String> testKeys = new ArrayList<>();

            // Acquire exclusive ownership of a recovery generation.
            // Never overwrite another test's recovery gate.
            long generation = createTestRecoveryGate(redis);

            try {

                // Both sessions belong to the same
                // authenticated company administrator.
                String subject =
                        "d22-test-user-" + UUID.randomUUID();

                SessionIdentity laptop = new SessionIdentity(
                        ISSUER,
                        subject,
                        UUID.randomUUID().toString()
                );

                SessionIdentity mobile = new SessionIdentity(
                        ISSUER,
                        subject,
                        UUID.randomUUID().toString()
                );

                String laptopKey =
                        keyFactory.sessionKey(laptop);

                String mobileKey =
                        keyFactory.sessionKey(mobile);

                // Never overwrite existing session records.
                assertEquals(
                        Boolean.FALSE,
                        redis.hasKey(laptopKey)
                );

                assertEquals(
                        Boolean.FALSE,
                        redis.hasKey(mobileKey)
                );

                // Register these keys for targeted cleanup.
                testKeys.add(laptopKey);
                testKeys.add(mobileKey);

                // Register sessions one second in the past
                // so qualifying activity must advance timestamps.
                Instant authenticatedAt =
                        Instant.ofEpochMilli(
                                redisNow(redis) - 1000
                        );

                assertEquals(
                        BankingSessionStore.RegistrationResult.CREATED,

                        store.register(
                                laptop,
                                policy,
                                authenticatedAt,
                                UUID.randomUUID().toString(),
                                generation
                        )
                );

                assertEquals(
                        BankingSessionStore.RegistrationResult.CREATED,

                        store.register(
                                mobile,
                                policy,
                                authenticatedAt,
                                UUID.randomUUID().toString(),
                                generation
                        )
                );

                // Capture original session records.
                Map<Object, Object> laptopBefore =
                        redis.opsForHash().entries(laptopKey);

                Map<Object, Object> mobileBefore =
                        redis.opsForHash().entries(mobileKey);

                // Simulate authentication from the laptop.
                authenticate(laptop);

                // Execute the actual production activity adapter.
                adapter.recordCreationActivity();

                // Retrieve updated session records.
                Map<Object, Object> laptopAfter =
                        redis.opsForHash().entries(laptopKey);

                Map<Object, Object> mobileAfter =
                        redis.opsForHash().entries(mobileKey);

                // Last activity must advance.
                assertTrue(
                        field(
                                laptopAfter,
                                "last_activity_at_ms"
                        )
                                > field(
                                laptopBefore,
                                "last_activity_at_ms"
                        )
                );

                // The inactivity deadline must extend.
                assertTrue(
                        field(
                                laptopAfter,
                                "idle_expires_at_ms"
                        )
                                > field(
                                laptopBefore,
                                "idle_expires_at_ms"
                        )
                );

                // Original authentication time must not change.
                assertEquals(
                        laptopBefore.get("started_at_ms"),
                        laptopAfter.get("started_at_ms")
                );

                // Absolute session lifetime must not change.
                assertEquals(
                        laptopBefore.get("absolute_expires_at_ms"),
                        laptopAfter.get("absolute_expires_at_ms")
                );

                // Terminal retention deadline must not change.
                assertEquals(
                        laptopBefore.get("retention_expires_at_ms"),
                        laptopAfter.get("retention_expires_at_ms")
                );

                // Calculate the expected idle deadline according
                // to the existing shared session timeout policy.
                long expectedIdleDeadline = Math.min(

                        field(
                                laptopAfter,
                                "last_activity_at_ms"
                        ) + policy.idleTimeout().toMillis(),

                        field(
                                laptopAfter,
                                "absolute_expires_at_ms"
                        )
                );

                assertEquals(
                        expectedIdleDeadline,

                        field(
                                laptopAfter,
                                "idle_expires_at_ms"
                        )
                );

                // Qualifying activity must preserve ACTIVE status.
                assertEquals(
                        "ACTIVE",
                        laptopAfter.get("status")
                );

                // Laptop activity must not extend or modify
                // the administrator's separate mobile session.
                assertEquals(
                        mobileBefore,
                        mobileAfter
                );

            } finally {

                // Prevent authentication from leaking
                // into subsequent integration tests.
                SecurityContextHolder.clearContext();

                try {

                    // Delete only session keys created by this test.
                    if (!testKeys.isEmpty()) {
                        redis.delete(testKeys);
                    }

                } finally {

                    // Always attempt recovery-gate cleanup,
                    // even when session cleanup fails.
                    cleanupTestRecoveryGate(
                            redis,
                            generation
                    );
                }
            }
        });
    }
    /**
     * Verifies that company administration activity respects
     * the complete lifecycle of a Redis banking session.
     *
     * Each parameterized execution creates and cleans up
     * its own recovery generation and temporary session.
     */
    @ParameterizedTest
    @EnumSource(SessionScenario.class)
    void enforcesSessionLifecycleDuringActivity(
            SessionScenario scenario) {

        String password = System.getenv("REDIS_TEST_PASSWORD");

        assertNotNull(
                password,
                "REDIS_TEST_PASSWORD must be configured"
        );

        assertFalse(password.isBlank());

        // Start the common Redis integration context.
        redisContext(password).run(context -> {

            assertNull(context.getStartupFailure());

            var connectionFactory = context.getBean(
                    LettuceConnectionFactory.class
            );

            // SAFETY: Never modify development Redis database 0.
            assertTestRedisConnection(connectionFactory);

            var redis = context.getBean(
                    StringRedisTemplate.class
            );

            var store = context.getBean(
                    BankingSessionStore.class
            );

            var adapter = context.getBean(
                    RedisCompanyUserSessionActivity.class
            );

            var keyFactory = context.getBean(
                    RedisSessionKeyFactory.class
            );

            var policy = context.getBean(
                    SessionTimeoutPolicy.class
            );

            // Generate an independent identity for each scenario.
            SessionIdentity identity = new SessionIdentity(
                    ISSUER,
                    "d22-test-user-" + UUID.randomUUID(),
                    UUID.randomUUID().toString()
            );

            String sessionKey =
                    keyFactory.sessionKey(identity);

            // Never overwrite an existing session.
            assertEquals(
                    Boolean.FALSE,
                    redis.hasKey(sessionKey)
            );

            // Every parameterized execution owns its recovery gate.
            long generation = createTestRecoveryGate(redis);

            try {

                // Establish a test-only authenticated identity.
                authenticate(identity);

                // ==============================================
                // SCENARIO 1: MISSING SESSION
                // ==============================================

                // Qualifying activity must never create
                // a session that does not exist.
                if (scenario == SessionScenario.MISSING) {

                    assertThrows(
                            InvalidBearerTokenException.class,
                            adapter::recordCreationActivity
                    );

                    assertEquals(
                            Boolean.FALSE,
                            redis.hasKey(sessionKey)
                    );

                    assertEquals(
                            BankingSessionStore.AccessResult.NOT_FOUND,
                            store.validate(identity)
                    );

                    return;
                }

                // Register an actual Redis banking session.
                assertEquals(
                        BankingSessionStore.RegistrationResult.CREATED,

                        store.register(
                                identity,
                                policy,
                                Instant.ofEpochMilli(
                                        redisNow(redis) - 1000
                                ),
                                UUID.randomUUID().toString(),
                                generation
                        )
                );

                long now = redisNow(redis);

                long idleTimeout =
                        policy.idleTimeout().toMillis();

                long absoluteTimeout =
                        policy.absoluteTimeout().toMillis();

                // Prepare the required lifecycle condition.
                switch (scenario) {

                    case ABSOLUTE_DEADLINE_CAP -> {

                        // Half an idle-timeout remains before
                        // the absolute session deadline.
                        long remaining = idleTimeout / 2;

                        long startedAt =
                                now + remaining - absoluteTimeout;

                        // Existing idle deadline remains in the
                        // future but is below absolute expiration.
                        long lastActivityAt =
                                now - (idleTimeout * 3 / 4);

                        setHistoricalSessionTimes(
                                redis,
                                sessionKey,
                                policy,
                                startedAt,
                                lastActivityAt
                        );
                    }

                    case IDLE_EXPIRED -> {

                        // Last activity exceeded the idle timeout.
                        long startedAt =
                                now - idleTimeout - 1000;

                        setHistoricalSessionTimes(
                                redis,
                                sessionKey,
                                policy,
                                startedAt,
                                startedAt
                        );
                    }

                    case ABSOLUTE_EXPIRED -> {

                        // Session exceeded its maximum lifetime.
                        long startedAt =
                                now - absoluteTimeout - 1000;

                        setHistoricalSessionTimes(
                                redis,
                                sessionKey,
                                policy,
                                startedAt,
                                startedAt
                        );
                    }

                    case REVOKED -> {

                        // Execute actual production revocation
                        // instead of manually changing the status.
                        assertEquals(
                                BankingSessionStore.RevocationResult.REVOKED,

                                store.revoke(identity)
                        );
                    }

                    case MISSING -> throw new AssertionError(
                            "Missing scenario already handled"
                    );
                }

                // Capture the original session state.
                Map<Object, Object> before =
                        redis.opsForHash().entries(sessionKey);

                // ==============================================
                // SCENARIO 2: ABSOLUTE DEADLINE CAP
                // ==============================================

                // Qualifying activity must never extend
                // the session beyond its absolute deadline.
                if (scenario ==
                        SessionScenario.ABSOLUTE_DEADLINE_CAP) {

                    assertDoesNotThrow(
                            adapter::recordCreationActivity
                    );

                    Map<Object, Object> after =
                            redis.opsForHash().entries(sessionKey);

                    // Qualifying activity must advance time.
                    assertTrue(
                            field(after, "last_activity_at_ms")
                                    > field(
                                    before,
                                    "last_activity_at_ms"
                            )
                    );

                    // The inactivity deadline should extend.
                    assertTrue(
                            field(after, "idle_expires_at_ms")
                                    > field(
                                    before,
                                    "idle_expires_at_ms"
                            )
                    );

                    // Never extend beyond absolute expiration.
                    assertEquals(
                            field(
                                    before,
                                    "absolute_expires_at_ms"
                            ),

                            field(
                                    after,
                                    "idle_expires_at_ms"
                            )
                    );

                    // Only the two activity timestamps may change.
                    Map<Object, Object> expected =
                            new HashMap<>(before);

                    expected.put(
                            "last_activity_at_ms",
                            after.get("last_activity_at_ms")
                    );

                    expected.put(
                            "idle_expires_at_ms",
                            after.get("idle_expires_at_ms")
                    );

                    assertEquals(expected, after);

                    // The session must remain ACTIVE.
                    assertEquals(
                            BankingSessionStore.AccessResult.ACTIVE,
                            store.validate(identity)
                    );

                    return;
                }

                // ==============================================
                // SCENARIOS 3, 4 AND 5:
                // IDLE_EXPIRED, ABSOLUTE_EXPIRED AND REVOKED
                // ==============================================

                // Expired and revoked sessions must reject activity.
                assertThrows(
                        InvalidBearerTokenException.class,
                        adapter::recordCreationActivity
                );

                Map<Object, Object> after =
                        redis.opsForHash().entries(sessionKey);

                // Only lifecycle status may change.
                // All timestamps and other fields must remain intact.
                Map<Object, Object> expected =
                        new HashMap<>(before);

                expected.put(
                        "status",
                        scenario.name()
                );

                assertEquals(expected, after);

                // Verify the exact terminal session state.
                assertEquals(
                        BankingSessionStore.AccessResult.valueOf(
                                scenario.name()
                        ),

                        store.validate(identity)
                );

                // Repeated requests must never reactivate
                // an expired or revoked session.
                assertThrows(
                        InvalidBearerTokenException.class,
                        adapter::recordCreationActivity
                );

                assertEquals(
                        after,
                        redis.opsForHash().entries(sessionKey)
                );

            } finally {

                // Clear authentication after each test execution.
                SecurityContextHolder.clearContext();

                try {

                    // Delete only this test's randomly
                    // generated session record.
                    redis.delete(sessionKey);

                } finally {

                    // Always attempt to remove the recovery gate
                    // owned by this parameterized execution.
                    cleanupTestRecoveryGate(
                            redis,
                            generation
                    );
                }
            }
        });
    }
    /**
     * Creates an isolated recovery generation for this test.
     *
     * SET NX prevents overwriting an existing recovery gate.
     * A TTL provides fallback cleanup if the JVM terminates
     * before the test reaches its finally block.
     */
    private long createTestRecoveryGate(
            StringRedisTemplate redis) {

        // Generate a positive recovery generation.
        // Production Lua scripts compare generations as strings,
        // preserving the precision of Java long values.
        long generation = ThreadLocalRandom.current()
                .nextLong(1, Long.MAX_VALUE);

        // Create the recovery gate only when it does not exist.
        Boolean created = redis.opsForValue().setIfAbsent(
                RECOVERY_GATE,
                Long.toString(generation),
                Duration.ofMinutes(10)
        );

        // Fail rather than interfere with another test's gate.
        assertEquals(
                Boolean.TRUE,
                created,

                "Recovery gate already exists. "
                        + "Integration tests require exclusive gate ownership."
        );

        return generation;
    }


    /**
     * Atomically removes only the recovery gate owned
     * by the current integration test.
     */
    private void cleanupTestRecoveryGate(
            StringRedisTemplate redis,
            long generation) {

        // Compare and delete inside one atomic Redis operation.
        Long deleted = redis.execute(
                DELETE_OWN_RECOVERY_GATE_SCRIPT,
                List.of(RECOVERY_GATE),
                Long.toString(generation)
        );

        // Verify that the test successfully released its gate.
        assertEquals(
                1L,
                deleted,
                "Test recovery gate was not successfully cleaned up"
        );
    }
    /**
     * Resolve the common Redis integration host.
     * Both developers use the same environment variable.
     */
    private String testRedisHost() {

        return System.getenv().getOrDefault(
                "REDIS_TEST_HOST",
                "127.0.0.1"
        );
    }

    /**
     * Resolve the common Redis integration port.
     * CI can override the default local Redis port.
     */
    private int testRedisPort() {

        return Integer.parseInt(
                System.getenv().getOrDefault(
                        "REDIS_TEST_PORT",
                        "6379"
                )
        );
    }

    /**
     * Verify the configured connection before writing test data.
     *
     * Database 1 is mandatory because database 0 contains
     * development banking sessions.
     */
    private void assertTestRedisConnection(
            LettuceConnectionFactory connectionFactory) {

        assertEquals(
                testRedisHost(),
                connectionFactory.getHostName()
        );

        assertEquals(
                testRedisPort(),
                connectionFactory.getPort()
        );

        assertEquals(
                1,
                connectionFactory.getDatabase(),
                "Integration tests must use Redis database 1"
        );
    }
    /**
     * Starts an isolated Spring context using the existing
     * Redis integration database and production session beans.
     */
    private ApplicationContextRunner redisContext(String password) {

        return new ApplicationContextRunner()

                .withConfiguration(
                        AutoConfigurations.of(
                                DataRedisAutoConfiguration.class
                        )
                )

                .withUserConfiguration(
                        RedisSessionConfiguration.class,
                        CurrentCompanyIdentity.class,
                        RedisCompanyUserSessionActivity.class
                )

                .withPropertyValues(
                        "app.identity.events.enabled=true",
                        "app.identity.company.issuer-uri=" + ISSUER,

                        // Use the common Redis integration connection settings.
                        "spring.data.redis.host=" + testRedisHost(),
                        "spring.data.redis.port=" + testRedisPort(),
                        "spring.data.redis.password=" + password,
                        "spring.data.redis.database=1",

                        "spring.data.redis.connect-timeout=2s",
                        "spring.data.redis.timeout=2s"
                );
    }
    /**
     * Creates consistent historical timestamps for an existing
     * test session without waiting for actual session expiration.
     */
    private void setHistoricalSessionTimes(
            StringRedisTemplate redis,
            String sessionKey,
            SessionTimeoutPolicy policy,
            long startedAt,
            long lastActivityAt) {

        // Calculate the immutable maximum session lifetime.
        long absoluteExpiresAt =
                startedAt + policy.absoluteTimeout().toMillis();

        // The idle deadline must not exceed absolute expiry.
        long idleExpiresAt = Math.min(
                lastActivityAt + policy.idleTimeout().toMillis(),
                absoluteExpiresAt
        );

        // Retain expired sessions for replay protection.
        long retentionExpiresAt =
                absoluteExpiresAt
                        + policy.terminalRetention().toMillis();

        // Reconstruct consistent timestamps according to
        // the rules enforced by the production Lua script.
        redis.opsForHash().putAll(
                sessionKey,
                Map.of(
                        "started_at_ms",
                        Long.toString(startedAt),

                        "last_activity_at_ms",
                        Long.toString(lastActivityAt),

                        "idle_expires_at_ms",
                        Long.toString(idleExpiresAt),

                        "absolute_expires_at_ms",
                        Long.toString(absoluteExpiresAt),

                        "retention_expires_at_ms",
                        Long.toString(retentionExpiresAt)
                )
        );

        // Set the physical Redis expiration with exact
        // millisecond precision, matching validate.lua.
        var expiryScript = new DefaultRedisScript<>(
                "return redis.call('PEXPIREAT', KEYS[1], ARGV[1])",
                Long.class
        );

        assertEquals(
                1L,
                redis.execute(
                        expiryScript,
                        List.of(sessionKey),
                        Long.toString(retentionExpiresAt)
                )
        );
    }


    /**
     * Retrieves authoritative Redis time in milliseconds.
     */
    private long redisNow(StringRedisTemplate redis) {

        String result = redis.execute(
                TIME_SCRIPT,
                List.of()
        );

        assertNotNull(result);

        return Long.parseLong(result);
    }


    /**
     * Converts a persisted Redis timestamp to a Java long.
     */
    private long field(
            Map<Object, Object> fields,
            String name) {

        Object value = fields.get(name);

        assertNotNull(value, "Missing Redis field: " + name);

        return Long.parseLong(value.toString());
    }


    /**
     * Establishes a test-only authenticated JWT.
     *
     * This tests session activity integration rather than
     * actual Keycloak signature verification.
     */
    private void authenticate(SessionIdentity identity) {

        Jwt jwt = Jwt.withTokenValue("d22-test-token")

                .header("alg", "RS256")

                .issuer(identity.issuer())

                .subject(identity.subject())

                .claim("sid", identity.sessionId())

                .build();

        SecurityContextHolder.getContext()
                .setAuthentication(
                        new JwtAuthenticationToken(
                                jwt,
                                List.of()
                        )
                );
    }
}