package com.commercialbanking.security;

import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import org.springframework.security.oauth2.server.resource.authentication.BearerTokenAuthenticationToken;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SessionAwareAuthenticationManagerTest {

    private static final String ISSUER =
            "http://localhost:8180/realms/company";

    private static final String TOKEN =
            "test-access-token";

    private final AuthenticationManager delegate =
            mock(AuthenticationManager.class);

    private final SessionStatusVerifier sessionVerifier =
            mock(SessionStatusVerifier.class);

    private final SessionAwareAuthenticationManager manager =
            new SessionAwareAuthenticationManager(
                    delegate,
                    sessionVerifier
            );

    private final Authentication request =
            new BearerTokenAuthenticationToken(TOKEN);

    @Test
    void acceptsActiveSession() {

        var authenticated = authenticatedJwt();

        when(delegate.authenticate(request))
                .thenReturn(authenticated);

        when(sessionVerifier.verify(ISSUER, TOKEN))
                .thenReturn(SessionStatus.ACTIVE);

        assertSame(
                authenticated,
                manager.authenticate(request)
        );

        verify(sessionVerifier)
                .verify(ISSUER, TOKEN);
    }

    @Test
    void rejectsInactiveSession() {

        when(delegate.authenticate(request))
                .thenReturn(authenticatedJwt());

        when(sessionVerifier.verify(ISSUER, TOKEN))
                .thenReturn(SessionStatus.INACTIVE);

        assertThrows(
                InvalidBearerTokenException.class,
                () -> manager.authenticate(request)
        );
    }

    @Test
    void rejectsUnavailableSessionVerification() {

        when(delegate.authenticate(request))
                .thenReturn(authenticatedJwt());

        when(sessionVerifier.verify(ISSUER, TOKEN))
                .thenReturn(SessionStatus.UNAVAILABLE);

        assertThrows(
                AuthenticationServiceException.class,
                () -> manager.authenticate(request)
        );
    }

    @Test
    void doesNotVerifySessionWhenJwtValidationFails() {

        when(delegate.authenticate(request))
                .thenThrow(new InvalidBearerTokenException(
                        "Invalid JWT"));

        assertThrows(
                InvalidBearerTokenException.class,
                () -> manager.authenticate(request)
        );

        verifyNoInteractions(sessionVerifier);
    }

    @Test
    void rejectsUnauthenticatedJwt() {

        var authenticated = authenticatedJwt();

        authenticated.setAuthenticated(false);

        when(delegate.authenticate(request))
                .thenReturn(authenticated);

        assertThrows(
                InvalidBearerTokenException.class,
                () -> manager.authenticate(request)
        );

        verifyNoInteractions(sessionVerifier);
    }

    @Test
    void rejectsJwtWithoutIssuer() {

        Jwt jwt = Jwt.withTokenValue(TOKEN)
                .header("alg", "RS256")
                .subject("test-user")
                .build();

        var authentication =
                new JwtAuthenticationToken(jwt, List.of());

        when(delegate.authenticate(request))
                .thenReturn(authentication);

        assertThrows(
                InvalidBearerTokenException.class,
                () -> manager.authenticate(request)
        );

        verifyNoInteractions(sessionVerifier);
    }

    @Test
    void failsClosedWhenSessionStatusIsMissing() {

        when(delegate.authenticate(request))
                .thenReturn(authenticatedJwt());

        when(sessionVerifier.verify(ISSUER, TOKEN))
                .thenReturn(null);

        assertThrows(
                AuthenticationServiceException.class,
                () -> manager.authenticate(request)
        );
    }

    private JwtAuthenticationToken authenticatedJwt() {

        Jwt jwt = Jwt.withTokenValue(TOKEN)
                .header("alg", "RS256")
                .issuer(ISSUER)
                .subject("test-user")
                .build();

        return new JwtAuthenticationToken(
                jwt,
                List.of()
        );
    }
}