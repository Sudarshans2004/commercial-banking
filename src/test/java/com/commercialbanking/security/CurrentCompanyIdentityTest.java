package com.commercialbanking.security;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class CurrentCompanyIdentityTest {

    private static final String COMPANY_ISSUER =
            "http://localhost:8180/realms/company";

    private static final String BANK_ISSUER =
            "http://localhost:8180/realms/bank-staff";

    private final CurrentCompanyIdentity currentIdentity =
            new CurrentCompanyIdentity(COMPANY_ISSUER);

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void returnsAuthenticatedCompanyIdentity() {

        authenticate(COMPANY_ISSUER, "company-admin-123");

        var identity = currentIdentity.requireIdentity();

        assertEquals(COMPANY_ISSUER, identity.issuer());
        assertEquals("company-admin-123", identity.subject());
    }

    @Test
    void rejectsMissingAuthentication() {

        assertThrows(
                AuthenticationCredentialsNotFoundException.class,
                currentIdentity::requireIdentity
        );
    }

    @Test
    void rejectsBankStaffIdentity() {

        authenticate(BANK_ISSUER, "bank-admin-123");

        assertThrows(
                AccessDeniedException.class,
                currentIdentity::requireIdentity
        );
    }

    @Test
    void rejectsBlankSubject() {

        authenticate(COMPANY_ISSUER, "");

        assertThrows(
                BadCredentialsException.class,
                currentIdentity::requireIdentity
        );
    }

    @Test
    void rejectsUnauthenticatedJwt() {

        authenticate(COMPANY_ISSUER, "company-admin-123");

        SecurityContextHolder.getContext()
                .getAuthentication()
                .setAuthenticated(false);

        assertThrows(
                AuthenticationCredentialsNotFoundException.class,
                currentIdentity::requireIdentity
        );
    }

    private void authenticate(String issuer, String subject) {

        Jwt jwt = Jwt.withTokenValue("test-token")
                .header("alg", "RS256")
                .issuer(issuer)
                .subject(subject)
                .build();

        JwtAuthenticationToken authentication =
                new JwtAuthenticationToken(jwt, List.of());

        SecurityContextHolder.getContext()
                .setAuthentication(authentication);
    }
}