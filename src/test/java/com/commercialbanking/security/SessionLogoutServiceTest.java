package com.commercialbanking.security;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class SessionLogoutServiceTest {

    private static final String COMPANY_ISSUER =
            "http://localhost:8180/realms/company";

    private static final String BANK_ISSUER =
            "http://localhost:8180/realms/bank-staff";

    private static final String SESSION_ID =
            "test-session-123";

    @Mock
    private SessionTerminationProvider terminationProvider;

    private SessionLogoutService logoutService;

    @BeforeEach
    void setUp() {

        logoutService =
                new SessionLogoutService(terminationProvider);
    }

    private Jwt.Builder jwtBuilder() {

        return Jwt.withTokenValue("test-token")
                .header("alg", "RS256")
                .issuer(COMPANY_ISSUER)
                .subject("test-user");
    }

    private JwtAuthenticationToken authenticatedToken(
            Jwt jwt
    ) {

        return new JwtAuthenticationToken(jwt, List.of());
    }
    @Test
    void shouldTerminateCurrentCompanySession() {

        Jwt jwt = jwtBuilder()
                .claim("sid", SESSION_ID)
                .build();

        when(terminationProvider.terminate(
                COMPANY_ISSUER,
                SESSION_ID
        )).thenReturn(SessionTerminationStatus.TERMINATED);

        assertDoesNotThrow(() ->
                logoutService.logout(authenticatedToken(jwt))
        );

        verify(terminationProvider).terminate(
                COMPANY_ISSUER,
                SESSION_ID
        );

        verifyNoMoreInteractions(terminationProvider);
    }
    @Test
    void shouldTerminateCurrentBankStaffSession() {

        Jwt jwt = jwtBuilder()
                .issuer(BANK_ISSUER)
                .claim("sid", SESSION_ID)
                .build();

        when(terminationProvider.terminate(
                BANK_ISSUER,
                SESSION_ID
        )).thenReturn(SessionTerminationStatus.TERMINATED);

        assertDoesNotThrow(() ->
                logoutService.logout(authenticatedToken(jwt))
        );

        verify(terminationProvider).terminate(
                BANK_ISSUER,
                SESSION_ID
        );
    }
    @Test
    void shouldRejectMissingAuthentication() {

        assertThrows(
                InvalidBearerTokenException.class,
                () -> logoutService.logout(null)
        );

        verifyNoInteractions(terminationProvider);
    }
    @Test
    void shouldRejectUnauthenticatedToken() {

        Jwt jwt = jwtBuilder()
                .claim("sid", SESSION_ID)
                .build();

        JwtAuthenticationToken authentication =
                authenticatedToken(jwt);

        authentication.setAuthenticated(false);

        assertThrows(
                InvalidBearerTokenException.class,
                () -> logoutService.logout(authentication)
        );

        verifyNoInteractions(terminationProvider);
    }
    @Test
    void shouldRejectMissingSessionId() {

        Jwt jwt = jwtBuilder().build();

        assertThrows(
                InvalidBearerTokenException.class,
                () -> logoutService.logout(authenticatedToken(jwt))
        );

        verifyNoInteractions(terminationProvider);
    }
    @ParameterizedTest
    @ValueSource(strings = {"", " ", "   "})
    void shouldRejectBlankSessionId(String sessionId) {

        Jwt jwt = jwtBuilder()
                .claim("sid", sessionId)
                .build();

        assertThrows(
                InvalidBearerTokenException.class,
                () -> logoutService.logout(authenticatedToken(jwt))
        );

        verifyNoInteractions(terminationProvider);
    }
    @Test
    void shouldRejectNonStringSessionId() {

        Jwt jwt = jwtBuilder()
                .claim("sid", 12345)
                .build();

        assertThrows(
                InvalidBearerTokenException.class,
                () -> logoutService.logout(authenticatedToken(jwt))
        );

        verifyNoInteractions(terminationProvider);
    }
    @Test
    void shouldRejectMissingIssuer() {

        Jwt jwt = Jwt.withTokenValue("test-token")
                .header("alg", "RS256")
                .subject("test-user")
                .claim("sid", SESSION_ID)
                .build();

        assertThrows(
                InvalidBearerTokenException.class,
                () -> logoutService.logout(authenticatedToken(jwt))
        );

        verifyNoInteractions(terminationProvider);
    }
    @Test
    void shouldRejectMissingSubject() {

        Jwt jwt = Jwt.withTokenValue("test-token")
                .header("alg", "RS256")
                .issuer(COMPANY_ISSUER)
                .claim("sid", SESSION_ID)
                .build();

        assertThrows(
                InvalidBearerTokenException.class,
                () -> logoutService.logout(authenticatedToken(jwt))
        );

        verifyNoInteractions(terminationProvider);
    }
    @Test
    void shouldRejectUnconfirmedSessionTermination() {

        Jwt jwt = jwtBuilder()
                .claim("sid", SESSION_ID)
                .build();

        when(terminationProvider.terminate(
                COMPANY_ISSUER,
                SESSION_ID
        )).thenReturn(SessionTerminationStatus.UNAVAILABLE);

        assertThrows(
                AuthenticationServiceException.class,
                () -> logoutService.logout(authenticatedToken(jwt))
        );

        verify(terminationProvider).terminate(
                COMPANY_ISSUER,
                SESSION_ID
        );
    }
    @Test
    void shouldRejectNullTerminationStatus() {

        Jwt jwt = jwtBuilder()
                .claim("sid", SESSION_ID)
                .build();

        when(terminationProvider.terminate(
                COMPANY_ISSUER,
                SESSION_ID
        )).thenReturn(null);

        assertThrows(
                AuthenticationServiceException.class,
                () -> logoutService.logout(authenticatedToken(jwt))
        );
    }

}