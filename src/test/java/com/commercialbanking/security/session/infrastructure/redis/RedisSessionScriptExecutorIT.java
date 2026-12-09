package com.commercialbanking.security.session.infrastructure.redis;

import org.junit.jupiter.api.Test;

import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.data.redis.autoconfigure.DataRedisAutoConfiguration;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;

class RedisSessionScriptExecutorIT {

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

                            // Prevent Lua script tests from modifying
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
    void loadsAndExecutesLuaScriptAgainstRedis() {

        contextRunner.run(context -> {

            assertThat(context).hasNotFailed();
            // Verify Redis database isolation before
            // executing any Lua scripts.
            assertThat(
                    context.getBean(LettuceConnectionFactory.class)
                            .getDatabase()
            ).isEqualTo(1);

            StringRedisTemplate redisTemplate =
                    context.getBean(StringRedisTemplate.class);

            RedisSessionScriptExecutor executor =
                    new RedisSessionScriptExecutor(
                            redisTemplate
                    );

            RedisScript<String> script =
                    RedisSessionScriptExecutor.loadScript(
                            "redis/session/script-probe.lua"
                    );

            String key =
                    "banking:test:script:" + UUID.randomUUID();

            String expected = key + ":CONNECTED";

            // Verify actual classpath loading, script
            // execution and string serialization.
            String firstResult = executor.execute(
                    script,
                    List.of(key),
                    "CONNECTED"
            );

            assertThat(firstResult).isEqualTo(expected);

            // Reuse the same script definition.
            String secondResult = executor.execute(
                    script,
                    List.of(key),
                    "CONNECTED"
            );

            assertThat(secondResult).isEqualTo(expected);

            // The probe must not create session records.
            assertThat(redisTemplate.hasKey(key)).isFalse();
        });
    }
}