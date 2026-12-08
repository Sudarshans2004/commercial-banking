package com.commercialbanking.user.security;

import com.commercialbanking.security.CurrentCompanyIdentity;
import com.commercialbanking.user.persistence.CompanyUserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;

import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class DatabaseCompanyUserListAuthorityTest {

    private static final String ISSUER =
            "http://localhost:8180/realms/company";

    private static final String SUBJECT =
            "company-admin-123";

    private final CurrentCompanyIdentity currentIdentity =
            mock(CurrentCompanyIdentity.class);

    private final CompanyUserRepository repository =
            mock(CompanyUserRepository.class);

    private final DatabaseCompanyUserListAuthority authority =
            new DatabaseCompanyUserListAuthority(
                    currentIdentity, repository);

    @Test
    void returnsAuthorizedCompanyId() {

        UUID companyId = UUID.randomUUID();

        mockAuthenticatedIdentity();

        when(repository.findAuthorizedPrimaryCompanyId(
                ISSUER, SUBJECT))
                .thenReturn(Optional.of(companyId));

        assertEquals(
                companyId,
                authority.requireActivePrimaryCompanyId());

        verify(repository)
                .findAuthorizedPrimaryCompanyId(ISSUER, SUBJECT);
    }

    @Test
    void rejectsUserWithoutRequiredAuthority() {

        mockAuthenticatedIdentity();

        when(repository.findAuthorizedPrimaryCompanyId(
                ISSUER, SUBJECT))
                .thenReturn(Optional.empty());

        assertThrows(
                AccessDeniedException.class,
                authority::requireActivePrimaryCompanyId);
    }

    @Test
    void rejectsUnauthenticatedRequestBeforeDatabaseLookup() {

        when(currentIdentity.requireIdentity())
                .thenThrow(
                        new AuthenticationCredentialsNotFoundException(
                                "Authentication is required"));

        assertThrows(
                AuthenticationCredentialsNotFoundException.class,
                authority::requireActivePrimaryCompanyId);

        verifyNoInteractions(repository);
    }

    @Test
    void rejectsWrongRealmBeforeDatabaseLookup() {

        when(currentIdentity.requireIdentity())
                .thenThrow(new AccessDeniedException(
                        "Company realm is required"));

        assertThrows(
                AccessDeniedException.class,
                authority::requireActivePrimaryCompanyId);

        verifyNoInteractions(repository);
    }

    @Test
    void failsClosedWhenDatabaseIsUnavailable() {

        mockAuthenticatedIdentity();

        when(repository.findAuthorizedPrimaryCompanyId(
                ISSUER, SUBJECT))
                .thenThrow(
                        new DataAccessResourceFailureException(
                                "Database unavailable"));

        assertThrows(
                DataAccessResourceFailureException.class,
                authority::requireActivePrimaryCompanyId);
    }

    private void mockAuthenticatedIdentity() {

        when(currentIdentity.requireIdentity())
                .thenReturn(
                        new CurrentCompanyIdentity.Identity(
                                ISSUER, SUBJECT));
    }
}