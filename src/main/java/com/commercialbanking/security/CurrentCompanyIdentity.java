package com.commercialbanking.security;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;

@Component
public class CurrentCompanyIdentity {

    private final String companyIssuer;

    public CurrentCompanyIdentity(
            @Value("${app.identity.company.issuer-uri}")
            String companyIssuer) {
        this.companyIssuer = companyIssuer;
    }

    public Identity requireIdentity() {

        Authentication authentication =
                SecurityContextHolder.getContext()
                        .getAuthentication();

        if (!(authentication instanceof JwtAuthenticationToken jwtAuthentication)
                || !authentication.isAuthenticated()) {

            throw new AuthenticationCredentialsNotFoundException(
                    "Authentication is required");
        }

        Jwt jwt = jwtAuthentication.getToken();

        if (jwt.getIssuer() == null
                || jwt.getSubject() == null
                || jwt.getSubject().isBlank()) {

            throw new BadCredentialsException(
                    "Invalid authenticated identity");
        }

        String issuer = jwt.getIssuer().toString();

        if (!companyIssuer.equals(issuer)) {
            throw new AccessDeniedException(
                    "Company realm authentication is required");
        }

        return new Identity(issuer, jwt.getSubject());
    }

    public record Identity(String issuer, String subject) {
    }
}