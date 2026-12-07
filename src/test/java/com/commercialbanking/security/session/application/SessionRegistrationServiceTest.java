package com.commercialbanking.security.session.application;

import com.commercialbanking.security.session.application.port.BankingSessionStore;
import com.commercialbanking.security.session.application.port.BankingSessionStore.RegistrationResult;
import com.commercialbanking.security.session.domain.SessionIdentity;
import com.commercialbanking.security.session.domain.SessionTimeoutPolicy;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class SessionRegistrationServiceTest {

    private static final SessionIdentity IDENTITY =
            new SessionIdentity(
                    "http://localhost:8180/realms/company",
                    "user-101",
                    "session-001"
            );

    private static final Instant AUTHENTICATED_AT =
            Instant.parse("2026-12-04T09:00:00Z");

    private static final String EVENT_ID = "event-001";

    private static final long GENERATION = 1L;

    private static final SessionTimeoutPolicy POLICY =
            SessionTimeoutPolicy.defaults();

    @Mock
    private BankingSessionStore sessionStore;

    private SessionRegistrationService service;

    @BeforeEach
    void setUp() {

        service = new SessionRegistrationService(
                sessionStore,
                POLICY
        );
    }

    @ParameterizedTest
    @EnumSource(RegistrationResult.class)
    void preservesStorageRegistrationResult(
            RegistrationResult expectedResult
    ) {

        when(sessionStore.register(
                IDENTITY,
                POLICY,
                AUTHENTICATED_AT,
                EVENT_ID,
                GENERATION
        )).thenReturn(expectedResult);

        RegistrationResult actualResult =
                service.register(
                        IDENTITY,
                        AUTHENTICATED_AT,
                        EVENT_ID,
                        GENERATION
                );

        // Storage outcomes must be preserved exactly.
        // Rejected registrations and dependency failures
        // must never become successful registrations.
        assertEquals(expectedResult, actualResult);

        // Verify that the original authentication time,
        // event ID and recovery generation are unchanged.
        verify(sessionStore).register(
                IDENTITY,
                POLICY,
                AUTHENTICATED_AT,
                EVENT_ID,
                GENERATION
        );

        verifyNoMoreInteractions(sessionStore);
    }

    @Test
    void rejectsMissingIdentity() {

        RegistrationResult result = service.register(
                null,
                AUTHENTICATED_AT,
                EVENT_ID,
                GENERATION
        );

        assertEquals(
                RegistrationResult.REJECTED,
                result
        );

        verifyNoInteractions(sessionStore);
    }

    @Test
    void rejectsMissingAuthenticationTimestamp() {

        RegistrationResult result = service.register(
                IDENTITY,
                null,
                EVENT_ID,
                GENERATION
        );

        assertEquals(
                RegistrationResult.REJECTED,
                result
        );

        verifyNoInteractions(sessionStore);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "\t"})
    void rejectsInvalidEventIdentifiers(String eventId) {

        RegistrationResult result = service.register(
                IDENTITY,
                AUTHENTICATED_AT,
                eventId,
                GENERATION
        );

        assertEquals(
                RegistrationResult.REJECTED,
                result
        );

        // Invalid requests must not reach Redis.
        verifyNoInteractions(sessionStore);
    }

    @ParameterizedTest
    @ValueSource(longs = {0L, -1L, Long.MIN_VALUE})
    void rejectsInvalidRecoveryGeneration(long generation) {

        RegistrationResult result = service.register(
                IDENTITY,
                AUTHENTICATED_AT,
                EVENT_ID,
                generation
        );

        assertEquals(
                RegistrationResult.REJECTED,
                result
        );

        verifyNoInteractions(sessionStore);
    }

    @Test
    void failsClosedForUnexpectedNullStorageResult() {

        when(sessionStore.register(
                IDENTITY,
                POLICY,
                AUTHENTICATED_AT,
                EVENT_ID,
                GENERATION
        )).thenReturn(null);

        RegistrationResult result = service.register(
                IDENTITY,
                AUTHENTICATED_AT,
                EVENT_ID,
                GENERATION
        );

        // Unexpected storage responses must never
        // authorize creation of a banking session.
        assertEquals(
                RegistrationResult.UNAVAILABLE,
                result
        );
    }

    @Test
    void rejectsMissingServiceDependencies() {

        assertAll(
                () -> assertThrows(
                        NullPointerException.class,
                        () -> new SessionRegistrationService(
                                null,
                                POLICY
                        )
                ),
                () -> assertThrows(
                        NullPointerException.class,
                        () -> new SessionRegistrationService(
                                sessionStore,
                                null
                        )
                )
        );
    }
}