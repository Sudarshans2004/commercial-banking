package com.commercialbanking.security;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.data.redis.autoconfigure.DataRedisAutoConfiguration;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

class RedisConnectivityIT {

    // Initialize only the Redis infrastructure.
    // Do not start Tomcat, PostgreSQL or Keycloak security beans.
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
    void connectsToRedisAndPerformsBasicOperations() {

        contextRunner.run(context -> {

            // Verify that Redis auto-configuration initialized successfully.
            assertThat(context).hasNotFailed();
            assertThat(context)
                    .hasSingleBean(StringRedisTemplate.class);

            StringRedisTemplate redisTemplate =
                    context.getBean(StringRedisTemplate.class);

            // Use a unique test key to avoid modifying existing session data.
            String key = "banking:test:connectivity:" + UUID.randomUUID();

            String value = "CONNECTED";

            // Write a temporary record with an automatic expiration.
            // TTL also provides cleanup if the test process stops unexpectedly.
            redisTemplate.opsForValue()
                    .set(key, value, Duration.ofSeconds(60));

            try {

                // Verify that Java can retrieve the stored value.
                String storedValue =
                        redisTemplate.opsForValue().get(key);

                assertThat(storedValue).isEqualTo(value);

                // Verify that the Redis server applied the expiration.
                Long remainingTtl =
                        redisTemplate.getExpire(key, TimeUnit.SECONDS);

                assertThat(remainingTtl)
                        .isNotNull()
                        .isBetween(1L, 60L);

            } finally {

                // Remove only the temporary record created by this test.
                redisTemplate.delete(key);
            }

            // Verify successful cleanup.
            assertThat(redisTemplate.hasKey(key)).isFalse();
        });
    }
}