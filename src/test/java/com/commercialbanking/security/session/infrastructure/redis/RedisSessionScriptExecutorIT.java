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

class RedisSessionScriptExecutorIT {

    private final ApplicationContextRunner contextRunner =
            new ApplicationContextRunner()
                    .withPropertyValues(
                            "spring.profiles.active=dev",
                            "spring.config.location=classpath:/application.properties"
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