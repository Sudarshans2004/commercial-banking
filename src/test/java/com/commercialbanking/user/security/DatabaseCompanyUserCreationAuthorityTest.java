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

class DatabaseCompanyUserCreationAuthorityTest {

    private static final String ISSUER =
            "http://localhost:8180/realms/company";

    private static final String SUBJECT =
            "company-admin-123";

    private final UUID bankId = UUID.randomUUID();
    private final UUID companyId = UUID.randomUUID();
    private final UUID memberId = UUID.randomUUID();
    private final UUID bindingId = UUID.randomUUID();

    private final CurrentCompanyIdentity currentIdentity =
            mock(CurrentCompanyIdentity.class);

    private final CompanyUserRepository repository =
            mock(CompanyUserRepository.class);

    private final DatabaseCompanyUserCreationAuthority authority =
            new DatabaseCompanyUserCreationAuthority(
                    currentIdentity,
                    repository
            );

    @Test
    void returnsServerDerivedCreationScope() {

        // Prepare an authorized primary administrator.
        mockAuthorizedIdentity();

        when(repository.lockActiveCompany(companyId))
                .thenReturn(Optional.of(bankId));

        when(repository.lockActiveMember(
                companyId, ISSUER, SUBJECT))
                .thenReturn(Optional.of(memberId));

        when(repository.lockPrimaryUserManagementBinding(
                companyId, memberId))
                .thenReturn(Optional.of(bindingId));

        // Execute the actual authorization logic.
        var result = authority.requireCreationScope();

        // Every returned value must originate from trusted
        // identity resolution and database records.
        assertEquals(bankId, result.bankId());
        assertEquals(companyId, result.companyId());
        assertEquals(memberId.toString(), result.actorRef());

        // Verify the intended database lock acquisition order.
        var order = inOrder(repository);

        order.verify(repository)
                .findAuthorizedPrimaryCompanyId(ISSUER, SUBJECT);

        order.verify(repository)
                .lockActiveCompany(companyId);

        order.verify(repository)
                .lockActiveMember(companyId, ISSUER, SUBJECT);

        order.verify(repository)
                .lockPrimaryUserManagementBinding(
                        companyId, memberId);
    }

    @Test
    void rejectsUnauthenticatedRequestsBeforeDatabaseAccess() {

        when(currentIdentity.requireIdentity())
                .thenThrow(
                        new AuthenticationCredentialsNotFoundException(
                                "Authentication is required"));

        assertThrows(
                AuthenticationCredentialsNotFoundException.class,
                authority::requireCreationScope
        );

        // An unauthenticated request must not reach the repository.
        verifyNoInteractions(repository);
    }

    @Test
    void rejectsMissingPrimaryAuthority() {

        mockIdentity();

        when(repository.findAuthorizedPrimaryCompanyId(
                ISSUER, SUBJECT))
                .thenReturn(Optional.empty());

        assertThrows(
                AccessDeniedException.class,
                authority::requireCreationScope
        );

        // No company lock should be acquired for an
        // unauthorized identity.
        verify(repository, never())
                .lockActiveCompany(any());
    }

    @Test
    void rejectsCompanySuspendedAfterInitialLookup() {

        mockAuthorizedIdentity();

        // Simulate suspension occurring after the
        // initial candidate company lookup.
        when(repository.lockActiveCompany(companyId))
                .thenReturn(Optional.empty());

        assertThrows(
                AccessDeniedException.class,
                authority::requireCreationScope
        );

        // Stop immediately when company eligibility fails.
        verify(repository, never())
                .lockActiveMember(any(), any(), any());
    }

    @Test
    void rejectsMemberSuspendedAfterInitialLookup() {

        mockAuthorizedIdentity();

        when(repository.lockActiveCompany(companyId))
                .thenReturn(Optional.of(bankId));

        when(repository.lockActiveMember(
                companyId, ISSUER, SUBJECT))
                .thenReturn(Optional.empty());

        assertThrows(
                AccessDeniedException.class,
                authority::requireCreationScope
        );

        // Do not proceed to role authorization when
        // the administrator's membership is inactive.
        verify(repository, never())
                .lockPrimaryUserManagementBinding(any(), any());
    }

    @Test
    void rejectsPrimaryBindingWithdrawnAfterInitialLookup() {

        mockAuthorizedIdentity();

        when(repository.lockActiveCompany(companyId))
                .thenReturn(Optional.of(bankId));

        when(repository.lockActiveMember(
                companyId, ISSUER, SUBJECT))
                .thenReturn(Optional.of(memberId));

        // Simulate withdrawal of primary administrator authority.
        when(repository.lockPrimaryUserManagementBinding(
                companyId, memberId))
                .thenReturn(Optional.empty());

        assertThrows(
                AccessDeniedException.class,
                authority::requireCreationScope
        );
    }

    @Test
    void failsClosedWhenDatabaseIsUnavailable() {

        mockAuthorizedIdentity();

        when(repository.lockActiveCompany(companyId))
                .thenThrow(
                        new DataAccessResourceFailureException(
                                "Database unavailable"));

        // A database failure must never be interpreted
        // as successful authorization.
        assertThrows(
                DataAccessResourceFailureException.class,
                authority::requireCreationScope
        );

        verify(repository, never())
                .lockActiveMember(any(), any(), any());
    }

    private void mockIdentity() {

        when(currentIdentity.requireIdentity())
                .thenReturn(
                        new CurrentCompanyIdentity.Identity(
                                ISSUER,
                                SUBJECT
                        ));
    }

    private void mockAuthorizedIdentity() {

        mockIdentity();

        when(repository.findAuthorizedPrimaryCompanyId(
                ISSUER, SUBJECT))
                .thenReturn(Optional.of(companyId));
    }
}