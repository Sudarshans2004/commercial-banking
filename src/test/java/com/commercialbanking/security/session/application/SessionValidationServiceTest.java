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
class SessionValidationServiceTest {

    private static final SessionIdentity IDENTITY =
            new SessionIdentity(
                    "http://localhost:8180/realms/company",
                    "user-101",
                    "session-001"
            );

    @Mock
    private BankingSessionStore sessionStore;

    private SessionValidationService service;

    @BeforeEach
    void setUp() {

        service = new SessionValidationService(
                sessionStore
        );
    }

    @ParameterizedTest
    @EnumSource(AccessResult.class)
    void preservesSessionValidationResult(
            AccessResult expectedResult
    ) {

        when(sessionStore.validate(IDENTITY))
                .thenReturn(expectedResult);

        AccessResult actualResult =
                service.validate(IDENTITY);

        // Preserve every validation result exactly.
        // Expired sessions and unavailable dependencies
        // must never become ACTIVE.
        assertEquals(expectedResult, actualResult);

        verify(sessionStore).validate(IDENTITY);

        // Validation must not register, revoke or
        // update activity on the session.
        verifyNoMoreInteractions(sessionStore);
    }

    @Test
    void rejectsMissingSessionIdentity() {

        AccessResult result = service.validate(null);

        assertEquals(
                AccessResult.IDENTITY_MISMATCH,
                result
        );

        // Missing identity must be rejected before
        // communicating with session storage.
        verifyNoInteractions(sessionStore);
    }

    @Test
    void failsClosedForUnexpectedNullStorageResult() {

        when(sessionStore.validate(IDENTITY))
                .thenReturn(null);

        AccessResult result =
                service.validate(IDENTITY);

        // An unexpected response cannot establish
        // that a banking session is valid.
        assertEquals(
                AccessResult.UNAVAILABLE,
                result
        );

        verify(sessionStore).validate(IDENTITY);

        verifyNoMoreInteractions(sessionStore);
    }

    @Test
    void rejectsMissingStorageDependency() {

        assertThrows(
                NullPointerException.class,
                () -> new SessionValidationService(null)
        );
    }
}