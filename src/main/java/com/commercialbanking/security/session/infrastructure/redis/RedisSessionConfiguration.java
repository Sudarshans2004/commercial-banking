package com.commercialbanking.security.session.infrastructure.redis;

import com.commercialbanking.security.session.application.SessionRegistrationService;
import com.commercialbanking.security.session.application.port.BankingSessionStore;
import com.commercialbanking.security.session.domain.SessionTimeoutPolicy;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;
import com.commercialbanking.security.session.application.SessionValidationService;
import com.commercialbanking.security.session.application.SessionActivityService;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(
        prefix = "app.identity.events",
        name = "enabled",
        havingValue = "true"
)
public class RedisSessionConfiguration {

    /**
     * Creates the existing Redis script executor using
     * Spring Boot's Redis infrastructure.
     */
    @Bean
    RedisSessionScriptExecutor redisSessionScriptExecutor(
            StringRedisTemplate redisTemplate
    ) {

        return new RedisSessionScriptExecutor(
                redisTemplate
        );
    }

    /**
     * Centralizes session key generation.
     *
     * All session operations must use the same
     * issuer and session identifier key format.
     */
    @Bean
    RedisSessionKeyFactory redisSessionKeyFactory() {

        return new RedisSessionKeyFactory();
    }

    /**
     * Reuse the existing session timeout policy.
     *
     * Do not introduce different timeout values
     * for the event registration adapter.
     */
    @Bean
    SessionTimeoutPolicy sessionTimeoutPolicy() {

        return SessionTimeoutPolicy.defaults();
    }

    /**
     * Connect the application storage contract
     * with the existing Redis implementation.
     */
    @Bean
    BankingSessionStore bankingSessionStore(
            RedisSessionScriptExecutor executor,
            RedisSessionKeyFactory keyFactory
    ) {

        // Load existing atomic lifecycle scripts.
        // Do not duplicate their business logic in Java.
        var registerScript =
                RedisSessionScriptExecutor.loadScript(
                        "redis/session/register.lua"
                );

        var validateScript =
                RedisSessionScriptExecutor.loadScript(
                        "redis/session/validate.lua"
                );

        var revokeScript =
                RedisSessionScriptExecutor.loadScript(
                        "redis/session/revoke.lua"
                );

        return new RedisBankingSessionStore(
                executor,
                keyFactory,
                registerScript,
                validateScript,
                revokeScript
        );
    }

    /**
     * Expose the existing application service
     * for injection into the authenticated event receiver.
     */
    @Bean
    SessionRegistrationService sessionRegistrationService(
            BankingSessionStore sessionStore,
            SessionTimeoutPolicy timeoutPolicy
    ) {

        return new SessionRegistrationService(
                sessionStore,
                timeoutPolicy
        );
    }
    /**
     * Validates existing Redis-backed banking sessions.
     *
     * Session validation must not create sessions
     * or extend their inactivity deadlines.
     */
    @Bean
    SessionValidationService sessionValidationService(
            BankingSessionStore sessionStore
    ) {

        return new SessionValidationService(
                sessionStore
        );
    }
    /**
     * Records qualifying activity for existing
     * application-managed banking sessions.
     *
     * Activity must be recorded only after authentication
     * and business authorization have been established.
     *
     * Expired or revoked sessions cannot be reactivated.
     */
    @Bean
    SessionActivityService sessionActivityService(
            BankingSessionStore sessionStore
    ) {

        return new SessionActivityService(
                sessionStore
        );
    }
}