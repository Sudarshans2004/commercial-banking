package com.commercialbanking.security.session.infrastructure.redis;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class RedisSessionScriptExecutorTest {

    private static final List<String> KEYS =
            List.of("banking:test:session");

    private static final RedisScript<String> SCRIPT =
            new DefaultRedisScript<>(
                    "return ARGV[1]",
                    String.class
            );

    @Mock
    private StringRedisTemplate redisTemplate;

    private RedisSessionScriptExecutor executor;

    @BeforeEach
    void setUp() {

        executor = new RedisSessionScriptExecutor(
                redisTemplate
        );
    }

    @Test
    void executesScriptWithExpectedKeysAndArguments() {

        when(redisTemplate.execute(
                SCRIPT,
                KEYS,
                "user-101",
                "event-001"
        )).thenReturn("ACTIVE");

        String result = executor.execute(
                SCRIPT,
                KEYS,
                "user-101",
                "event-001"
        );

        assertEquals("ACTIVE", result);

        // Keys and arguments must reach Redis unchanged.
        verify(redisTemplate).execute(
                SCRIPT,
                KEYS,
                "user-101",
                "event-001"
        );

        verifyNoMoreInteractions(redisTemplate);
    }

    @Test
    void preservesUnexpectedNullResult() {

        when(redisTemplate.execute(
                SCRIPT,
                KEYS,
                "user-101"
        )).thenReturn(null);

        // The executor must not fabricate a successful result.
        // The storage adapter will handle the null response.
        assertNull(
                executor.execute(
                        SCRIPT,
                        KEYS,
                        "user-101"
                )
        );
    }

    @Test
    void propagatesRedisConnectionFailure() {

        RedisConnectionFailureException failure =
                new RedisConnectionFailureException(
                        "Redis unavailable"
                );

        when(redisTemplate.execute(
                SCRIPT,
                KEYS,
                "user-101"
        )).thenThrow(failure);

        // Redis failure must reach the storage adapter
        // rather than being converted into success.
        assertSame(
                failure,
                assertThrows(
                        RedisConnectionFailureException.class,
                        () -> executor.execute(
                                SCRIPT,
                                KEYS,
                                "user-101"
                        )
                )
        );
    }

    @Test
    void rejectsMissingDependencies() {

        assertThrows(
                NullPointerException.class,
                () -> new RedisSessionScriptExecutor(null)
        );
    }

    @Test
    void rejectsMissingScriptExecutionInputs() {

        assertAll(
                () -> assertThrows(
                        NullPointerException.class,
                        () -> executor.execute(
                                null,
                                KEYS,
                                "user-101"
                        )
                ),
                () -> assertThrows(
                        NullPointerException.class,
                        () -> executor.execute(
                                SCRIPT,
                                null,
                                "user-101"
                        )
                ),
                () -> assertThrows(
                        NullPointerException.class,
                        () -> executor.execute(
                                SCRIPT,
                                KEYS,
                                (String[]) null
                        )
                )
        );

        verifyNoInteractions(redisTemplate);
    }
}