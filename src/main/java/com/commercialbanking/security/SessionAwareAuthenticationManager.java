package com.commercialbanking.security;

import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import com.commercialbanking.security.session.application.SessionValidationService;
import com.commercialbanking.security.session.domain.SessionIdentity;

import org.springframework.security.oauth2.jwt.Jwt;

import java.util.Objects;
import java.util.Optional;

public class SessionAwareAuthenticationManager
        implements AuthenticationManager {

    private final AuthenticationManager delegate;

    private final SessionStatusVerifier sessionVerifier;
    private final Optional<SessionValidationService>
            sessionValidationService;

    public SessionAwareAuthenticationManager(
            AuthenticationManager delegate,
            SessionStatusVerifier sessionVerifier
    ) {

        // Preserve the existing authentication configuration
        // when Redis session integration is explicitly disabled.
        this(
                delegate,
                sessionVerifier,
                Optional.empty()
        );
    }

    public SessionAwareAuthenticationManager(
            AuthenticationManager delegate,
            SessionStatusVerifier sessionVerifier,
            Optional<SessionValidationService> sessionValidationService
    ) {

        this.delegate = Objects.requireNonNull(delegate);

        this.sessionVerifier =
                Objects.requireNonNull(sessionVerifier);

        this.sessionValidationService =
                Objects.requireNonNull(sessionValidationService);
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

        // Keycloak has confirmed that the token is active.
        // Redis must independently confirm that the
        // application-managed session is also eligible.
        if (status == SessionStatus.ACTIVE) {

            sessionValidationService.ifPresent(
                    service -> validateBankingSession(
                            jwt,
                            service
                    )
            );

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
    /**
     * Validates the application-managed banking session
     * associated with an already verified JWT.
     */
    private void validateBankingSession(
            Jwt jwt,
            SessionValidationService validationService
    ) {

        // Extract identity information only from the
        // successfully authenticated JWT.
        Object subjectClaim =
                jwt.getClaims().get("sub");

        Object sessionClaim =
                jwt.getClaims().get("sid");

        // Missing or incorrectly typed identity claims
        // must never be accepted for session validation.
        if (jwt.getIssuer() == null

                || !(subjectClaim instanceof String subject)
                || subject.isBlank()

                || !(sessionClaim instanceof String sessionId)
                || sessionId.isBlank()) {

            throw new InvalidBearerTokenException(
                    "Required banking session identity is missing"
            );
        }

        // Use the same identity components that were
        // captured during trusted session registration.
        SessionIdentity identity = new SessionIdentity(
                jwt.getIssuer().toString(),
                subject,
                sessionId
        );

        // Redis atomically evaluates ownership, lifecycle,
        // idle timeout, absolute timeout and recovery generation.
        var result = validationService.validate(identity);

        switch (result) {

            case ACTIVE -> {

                // Authentication may continue.
                // Do not update the inactivity deadline here.
            }

            case UNAVAILABLE, INVALID_STATE -> {

                // Redis failures or corrupted session state
                // must never permit authentication.
                throw new AuthenticationServiceException(
                        "Banking session verification is unavailable"
                );
            }

            default -> {

                // Missing, expired, revoked or mismatched
                // sessions must not authorize banking access.
                throw new InvalidBearerTokenException(
                        "Banking session is inactive"
                );
            }
        }
    }
}