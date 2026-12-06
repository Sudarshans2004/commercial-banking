package com.commercialbanking.security.session.infrastructure.redis;

import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;

import java.util.List;
import java.util.Objects;

/**
 * Executes application-owned Lua scripts against Redis.
 *
 * Keeps script execution mechanics separate from
 * banking session business rules.
 */
final class RedisSessionScriptExecutor {

    private final StringRedisTemplate redisTemplate;

    RedisSessionScriptExecutor(
            StringRedisTemplate redisTemplate
    ) {
        this.redisTemplate = Objects.requireNonNull(
                redisTemplate,
                "redisTemplate"
        );
    }

    /**
     * Creates a reusable script definition from a
     * trusted application classpath resource.
     *
     * Script paths must be controlled by application code,
     * never supplied by ordinary API clients.
     */
    static RedisScript<String> loadScript(
            String resourcePath
    ) {

        DefaultRedisScript<String> script =
                new DefaultRedisScript<>();

        script.setLocation(
                new ClassPathResource(resourcePath)
        );

        // Session scripts return explicit string result
        // codes such as ACTIVE, REVOKED or NOT_FOUND.
        script.setResultType(String.class);

        return script;
    }

    /**
     * Executes a script using explicit Redis keys
     * and string arguments.
     *
     * Storage exceptions are propagated to the caller
     * so they cannot be mistaken for successful execution.
     */
    String execute(
            RedisScript<String> script,
            List<String> keys,
            String... arguments
    ) {

        Objects.requireNonNull(script, "script");
        Objects.requireNonNull(keys, "keys");
        Objects.requireNonNull(arguments, "arguments");

        // Keys and arguments are passed separately.
        // Never construct executable Lua code by
        // concatenating untrusted identifier values.
        return redisTemplate.execute(
                script,
                keys,
                (Object[]) arguments
        );
    }
}