package com.commercialbanking.security.session.application;

import com.commercialbanking.security.session.application.port.BankingSessionStore;
import com.commercialbanking.security.session.application.port.BankingSessionStore.AccessResult;
import com.commercialbanking.security.session.domain.SessionIdentity;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class SessionActivityServiceTest {

    private static final SessionIdentity IDENTITY =
            new SessionIdentity(
                    "http://localhost:8180/realms/company",
                    "user-101",
                    "session-001"
            );

    @Mock
    private BankingSessionStore sessionStore;

    private SessionActivityService service;

    @BeforeEach
    void setUp() {

        service = new SessionActivityService(
                sessionStore
        );
    }

    @ParameterizedTest
    @EnumSource(AccessResult.class)
    void preservesActivityUpdateResult(
            AccessResult expectedResult
    ) {

        when(sessionStore.recordActivity(IDENTITY))
                .thenReturn(expectedResult);

        AccessResult actualResult =
                service.recordActivity(IDENTITY);

        // Expired, revoked and unavailable sessions
        // must never be reported as active.
        assertEquals(expectedResult, actualResult);

        // Activity must use one atomic storage operation.
        verify(sessionStore).recordActivity(IDENTITY);

        // No separate validation, registration or
        // unrestricted state updates are permitted.
        verifyNoMoreInteractions(sessionStore);
    }

    @Test
    void rejectsMissingSessionIdentity() {

        AccessResult result =
                service.recordActivity(null);

        assertEquals(
                AccessResult.IDENTITY_MISMATCH,
                result
        );

        // Invalid identity must not reach session storage.
        verifyNoInteractions(sessionStore);
    }

    @Test
    void failsClosedForUnexpectedNullStorageResult() {

        when(sessionStore.recordActivity(IDENTITY))
                .thenReturn(null);

        AccessResult result =
                service.recordActivity(IDENTITY);

        // An unexpected response cannot establish
        // that the activity update was accepted.
        assertEquals(
                AccessResult.UNAVAILABLE,
                result
        );

        verify(sessionStore).recordActivity(IDENTITY);

        verifyNoMoreInteractions(sessionStore);
    }

    @Test
    void rejectsMissingStorageDependency() {

        assertThrows(
                NullPointerException.class,
                () -> new SessionActivityService(null)
        );
    }
}