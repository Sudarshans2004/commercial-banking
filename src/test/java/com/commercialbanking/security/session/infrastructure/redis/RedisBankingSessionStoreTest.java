package com.commercialbanking.security.session.infrastructure.redis;

import com.commercialbanking.security.session.application.port.BankingSessionStore.AccessResult;
import com.commercialbanking.security.session.application.port.BankingSessionStore.RegistrationResult;
import com.commercialbanking.security.session.application.port.BankingSessionStore.RevocationResult;
import com.commercialbanking.security.session.domain.SessionIdentity;
import com.commercialbanking.security.session.domain.SessionTimeoutPolicy;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.script.RedisScript;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class RedisBankingSessionStoreTest {

    private static final SessionIdentity IDENTITY =
            new SessionIdentity(
                    "http://localhost:8180/realms/company",
                    "user-101",
                    "session-001"
            );

    private static final Instant AUTHENTICATED_AT =
            Instant.parse("2026-12-04T09:00:00Z");

    private static final SessionTimeoutPolicy POLICY =
            SessionTimeoutPolicy.defaults();

    private final RedisSessionKeyFactory keyFactory =
            new RedisSessionKeyFactory();

    @Mock
    private RedisSessionScriptExecutor executor;

    @Mock
    private RedisScript<String> registerScript;

    @Mock
    private RedisScript<String> validateScript;

    @Mock
    private RedisScript<String> revokeScript;

    private RedisBankingSessionStore store;

    private List<String> keys;

    @BeforeEach
    void setUp() {

        store = new RedisBankingSessionStore(
                executor,
                keyFactory,
                registerScript,
                validateScript,
                revokeScript
        );

        keys = List.of(
                keyFactory.sessionKey(IDENTITY),
                "banking:session:v1:recovery-gate"
        );
    }

    @ParameterizedTest
    @EnumSource(RegistrationResult.class)
    void registersWithOriginalAuthenticationData(
            RegistrationResult expected
    ) {

        String authenticatedAtMs =
                Long.toString(
                        AUTHENTICATED_AT.toEpochMilli()
                );

        when(executor.execute(
                registerScript,
                keys,
                IDENTITY.issuer(),
                IDENTITY.sessionId(),
                IDENTITY.subject(),
                authenticatedAtMs,
                "event-001",
                "1",
                "900000",
                "28800000",
                "3600000"
        )).thenReturn(expected.name());

        RegistrationResult result = store.register(
                IDENTITY,
                POLICY,
                AUTHENTICATED_AT,
                "event-001",
                1L
        );

        assertEquals(expected, result);

        // Verify original authentication time, policy
        // and generation reach the registration script.
        verify(executor).execute(
                registerScript,
                keys,
                IDENTITY.issuer(),
                IDENTITY.sessionId(),
                IDENTITY.subject(),
                authenticatedAtMs,
                "event-001",
                "1",
                "900000",
                "28800000",
                "3600000"
        );

        verifyNoMoreInteractions(executor);
    }

    @ParameterizedTest
    @EnumSource(AccessResult.class)
    void preservesValidationResult(AccessResult expected) {

        when(executor.execute(
                validateScript,
                keys,
                IDENTITY.issuer(),
                IDENTITY.sessionId(),
                IDENTITY.subject(),
                "VALIDATE"
        )).thenReturn(expected.name());

        assertEquals(
                expected,
                store.validate(IDENTITY)
        );

        // Validation must never select the activity mode.
        verify(executor).execute(
                validateScript,
                keys,
                IDENTITY.issuer(),
                IDENTITY.sessionId(),
                IDENTITY.subject(),
                "VALIDATE"
        );

        verifyNoMoreInteractions(executor);
    }

    @ParameterizedTest
    @EnumSource(AccessResult.class)
    void preservesActivityResult(AccessResult expected) {

        when(executor.execute(
                validateScript,
                keys,
                IDENTITY.issuer(),
                IDENTITY.sessionId(),
                IDENTITY.subject(),
                "ACTIVITY"
        )).thenReturn(expected.name());

        assertEquals(
                expected,
                store.recordActivity(IDENTITY)
        );

        // Both operations use the same script, but activity
        // must explicitly select the activity mode.
        verify(executor).execute(
                validateScript,
                keys,
                IDENTITY.issuer(),
                IDENTITY.sessionId(),
                IDENTITY.subject(),
                "ACTIVITY"
        );

        verifyNoMoreInteractions(executor);
    }

    @ParameterizedTest
    @EnumSource(RevocationResult.class)
    void revokesAuthenticatedUserSession(
            RevocationResult expected
    ) {

        when(executor.execute(
                revokeScript,
                keys,
                IDENTITY.issuer(),
                IDENTITY.sessionId(),
                IDENTITY.subject(),
                "USER"
        )).thenReturn(expected.name());

        assertEquals(
                expected,
                store.revoke(IDENTITY)
        );

        verify(executor).execute(
                revokeScript,
                keys,
                IDENTITY.issuer(),
                IDENTITY.sessionId(),
                IDENTITY.subject(),
                "USER"
        );

        verifyNoMoreInteractions(executor);
    }

    @ParameterizedTest
    @EnumSource(RevocationResult.class)
    void revokesSessionFromTrustedProviderEvent(
            RevocationResult expected
    ) {

        when(executor.execute(
                revokeScript,
                keys,
                IDENTITY.issuer(),
                IDENTITY.sessionId(),
                "",
                "PROVIDER"
        )).thenReturn(expected.name());

        assertEquals(
                expected,
                store.revokeProviderSession(
                        IDENTITY.issuer(),
                        IDENTITY.sessionId()
                )
        );

        // A provider event uses the same session key
        // without inventing a subject value.
        verify(executor).execute(
                revokeScript,
                keys,
                IDENTITY.issuer(),
                IDENTITY.sessionId(),
                "",
                "PROVIDER"
        );

        verifyNoMoreInteractions(executor);
    }

    @Test
    void failsClosedWhenRedisIsUnavailable() {

        when(executor.execute(
                validateScript,
                keys,
                IDENTITY.issuer(),
                IDENTITY.sessionId(),
                IDENTITY.subject(),
                "VALIDATE"
        )).thenThrow(
                new RedisConnectionFailureException(
                        "Redis unavailable"
                )
        );

        assertEquals(
                AccessResult.UNAVAILABLE,
                store.validate(IDENTITY)
        );
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {
            "",
            "UNKNOWN",
            "CREATED",
            "active"
    })
    void failsClosedForUnexpectedScriptResponse(
            String response
    ) {

        when(executor.execute(
                validateScript,
                keys,
                IDENTITY.issuer(),
                IDENTITY.sessionId(),
                IDENTITY.subject(),
                "VALIDATE"
        )).thenReturn(response);

        assertEquals(
                AccessResult.UNAVAILABLE,
                store.validate(IDENTITY)
        );
    }

    @Test
    void rejectsMissingSessionIdentity() {

        assertAll(
                () -> assertEquals(
                        AccessResult.IDENTITY_MISMATCH,
                        store.validate(null)
                ),
                () -> assertEquals(
                        AccessResult.IDENTITY_MISMATCH,
                        store.recordActivity(null)
                ),
                () -> assertEquals(
                        RevocationResult.IDENTITY_MISMATCH,
                        store.revoke(null)
                )
        );

        verifyNoInteractions(executor);
    }

    @Test
    void rejectsInvalidRegistrationGeneration() {

        assertEquals(
                RegistrationResult.REJECTED,
                store.register(
                        IDENTITY,
                        POLICY,
                        AUTHENTICATED_AT,
                        "event-001",
                        0L
                )
        );

        verifyNoInteractions(executor);
    }

    @Test
    void rejectsInvalidProviderSessionIdentifier() {

        assertEquals(
                RevocationResult.IDENTITY_MISMATCH,
                store.revokeProviderSession(
                        IDENTITY.issuer(),
                        ""
                )
        );

        verifyNoInteractions(executor);
    }

    @Test
    void rejectsSubMillisecondTimeoutPolicy() {

        SessionTimeoutPolicy invalidPolicy =
                new SessionTimeoutPolicy(
                        Duration.ofNanos(1),
                        Duration.ofHours(8),
                        Duration.ofHours(1)
                );

        // Prevent a duration from being truncated to zero
        // during conversion to the Redis millisecond schema.
        assertEquals(
                RegistrationResult.REJECTED,
                store.register(
                        IDENTITY,
                        invalidPolicy,
                        AUTHENTICATED_AT,
                        "event-001",
                        1L
                )
        );

        verifyNoInteractions(executor);
    }

    @Test
    void rejectsSubMillisecondAuthenticationTimestamp() {

        assertEquals(
                RegistrationResult.REJECTED,
                store.register(
                        IDENTITY,
                        POLICY,
                        AUTHENTICATED_AT.plusNanos(1),
                        "event-001",
                        1L
                )
        );

        verifyNoInteractions(executor);
    }
}