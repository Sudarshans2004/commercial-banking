package com.commercialbanking.security;

import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

public class SessionAwareAuthenticationManager
        implements AuthenticationManager {

    private final AuthenticationManager delegate;

    private final SessionStatusVerifier sessionVerifier;

    public SessionAwareAuthenticationManager(
            AuthenticationManager delegate,
            SessionStatusVerifier sessionVerifier) {

        this.delegate = delegate;
        this.sessionVerifier = sessionVerifier;
    }

    @Override
    public Authentication authenticate(
            Authentication authentication) {

        // Step 1: Perform existing JWT validation.
        Authentication authenticated =
                delegate.authenticate(authentication);

        // Step 2: Verify the authentication result.
        if (!(authenticated instanceof JwtAuthenticationToken jwtAuthentication)
                || !authenticated.isAuthenticated()) {

            throw new InvalidBearerTokenException(
                    "Invalid authenticated identity");
        }

        // Step 3: Extract the verified issuer.
        var jwt = jwtAuthentication.getToken();

        if (jwt.getIssuer() == null) {

            throw new InvalidBearerTokenException(
                    "Token issuer is required");
        }

        // Step 4: Verify current token status.
        SessionStatus status = sessionVerifier.verify(
                jwt.getIssuer().toString(),
                jwt.getTokenValue()
        );

        // Step 5: Return authentication only if active.
        if (status == SessionStatus.ACTIVE) {
            return authenticated;
        }

        if (status == SessionStatus.INACTIVE) {

            throw new InvalidBearerTokenException(
                    "Authentication session is inactive");
        }

        // Step 6: Fail closed if verification is unavailable.
        throw new AuthenticationServiceException(
                "Session verification is unavailable");
    }
}