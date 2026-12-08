package com.commercialbanking.user.application;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import com.commercialbanking.user.application.port.CompanyUserListAuthority;
import com.commercialbanking.user.persistence.CompanyUserEntity;
import com.commercialbanking.user.persistence.CompanyUserRepository;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.access.AccessDeniedException;

class CompanyUserListServiceTest {
    private final CompanyUserRepository repository = mock(CompanyUserRepository.class);
    private final CompanyUserListAuthority authority = mock(CompanyUserListAuthority.class);
    @SuppressWarnings("unchecked")
    private final ObjectProvider<CompanyUserListAuthority> provider = mock(ObjectProvider.class);
    private final UUID company = UUID.randomUUID();
    private final MemberCursor cursors = new MemberCursor();
    private final CompanyUserListService service = new CompanyUserListService(provider, repository, cursors);

    @BeforeEach
    void authorized() {
        when(provider.getIfAvailable()).thenReturn(authority);
        when(authority.requireActivePrimaryCompanyId()).thenReturn(company);
    }

    @Test
    void authorizesBeforeTouchingMemberData() {
        when(authority.requireActivePrimaryCompanyId()).thenThrow(new AccessDeniedException("denied"));
        assertThrows(AccessDeniedException.class, () -> service.list(null, null, 25, null));
        verifyNoInteractions(repository);
    }

    @ParameterizedTest
    @ValueSource(strings = {"ordinary-member", "no-active-membership", "suspended-actor",
            "deactivated-actor", "inactive-company"})
    void propagatesAuthorityRejectionWithoutReadingMembers(String rejectedActor) {
        when(authority.requireActivePrimaryCompanyId()).thenThrow(new AccessDeniedException(rejectedActor));
        assertThrows(AccessDeniedException.class, () -> service.list(null, null, 25, null));
        verifyNoInteractions(repository);
    }

    @Test
    void missingOrInvalidAdapterFailsClosed() {
        when(provider.getIfAvailable()).thenReturn(null);
        assertEquals(503, assertThrows(CompanyUserListException.class,
                () -> service.list(null, null, 25, null)).getStatus());
        when(provider.getIfAvailable()).thenReturn(authority);
        when(authority.requireActivePrimaryCompanyId()).thenReturn(null);
        assertThrows(CompanyUserListException.class, () -> service.list(null, null, 25, null));
        verifyNoInteractions(repository);
    }

    @Test
    void requestsOneExtraRowAndContinuesFromTenantScopedAnchor() {
        CompanyUserEntity first = member(UUID.randomUUID());
        CompanyUserEntity second = member(UUID.randomUUID());
        when(repository.listCompanyUsers(company, "INVITED", "alice", null, null, 2))
                .thenReturn(List.of(first, second));
        var result = service.list("INVITED", " Alice ", 1, null);
        assertEquals(1, result.data().size());
        assertEquals(first.getId(), result.data().getFirst().id());
        assertNotNull(result.nextCursor());
        when(repository.findByIdAndCompanyId(first.getId(), company)).thenReturn(Optional.of(first));
        when(repository.listCompanyUsers(company, "INVITED", "alice",
                first.getCreatedAt(), first.getId(), 2)).thenReturn(List.of(second));
        var next = service.list("INVITED", "alice", 1, result.nextCursor());
        assertNull(next.nextCursor());
        assertEquals(second.getId(), next.data().getFirst().id());
    }

    @Test
    void missingAnchorAndForeignCursorDoNotRunPageQuery() {
        var query = new MemberListQuery(null, null, 25);
        UUID anchor = UUID.randomUUID();
        when(repository.findByIdAndCompanyId(anchor, company)).thenReturn(Optional.empty());
        assertThrows(CompanyUserListException.class,
                () -> service.list(null, null, 25, cursors.encode(company, query, anchor)));
        verify(repository).findByIdAndCompanyId(anchor, company);
        verifyNoMoreInteractions(repository);
        clearInvocations(repository);
        assertThrows(CompanyUserListException.class,
                () -> service.list(null, null, 25, cursors.encode(UUID.randomUUID(), query, anchor)));
        verifyNoInteractions(repository);
    }

    private CompanyUserEntity member(UUID id) {
        CompanyUserEntity member = mock(CompanyUserEntity.class);
        when(member.getId()).thenReturn(id);
        when(member.getFirstName()).thenReturn("Alice");
        when(member.getLastName()).thenReturn("Member");
        when(member.getUsername()).thenReturn("alice");
        when(member.getStatus()).thenReturn("INVITED");
        when(member.getVersion()).thenReturn(1L);
        when(member.getCreatedAt()).thenReturn(Instant.parse("2026-11-26T00:00:00Z"));
        return member;
    }
}
