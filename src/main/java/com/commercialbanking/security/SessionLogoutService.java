package com.commercialbanking.security;

import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Service;

@Service
public class SessionLogoutService {

    private final SessionTerminationProvider
            sessionTerminationProvider;

    public SessionLogoutService(
            SessionTerminationProvider sessionTerminationProvider
    ) {
        this.sessionTerminationProvider =
                sessionTerminationProvider;
    }

    public void logout(
            JwtAuthenticationToken authentication
    ) {

        if (authentication == null
                || !authentication.isAuthenticated()) {

            throw new InvalidBearerTokenException(
                    "Authenticated session is required"
            );
        }

        Jwt jwt = authentication.getToken();

        var issuer = jwt.getIssuer();

        String subject = jwt.getSubject();

        Object sessionClaim = jwt.getClaims().get("sid");

        if (issuer == null
                || subject == null
                || subject.isBlank()
                || !(sessionClaim instanceof String sessionId)
                || sessionId.isBlank()) {

            throw new InvalidBearerTokenException(
                    "Required session claims are missing or invalid"
            );
        }

        SessionTerminationStatus status =
                sessionTerminationProvider.terminate(
                        issuer.toString(),
                        sessionId
                );

        if (status != SessionTerminationStatus.TERMINATED) {

            throw new AuthenticationServiceException(
                    "Session termination could not be confirmed"
            );
        }
    }
}