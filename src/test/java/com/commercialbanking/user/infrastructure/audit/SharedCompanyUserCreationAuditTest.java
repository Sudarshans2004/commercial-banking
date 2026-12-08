package com.commercialbanking.user.infrastructure.audit;

import com.commercialbanking.audit.api.AuditPort;
import com.commercialbanking.audit.api.CompanyUserCreatedAudit;
import com.commercialbanking.user.application.port.CompanyUserCreationAuthority.CreationScope;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import org.springframework.dao.DataIntegrityViolationException;

import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class SharedCompanyUserCreationAuditTest {

    @Mock
    private AuditPort auditPort;

    private SharedCompanyUserCreationAudit adapter;

    private CreationScope scope;

    private UUID memberId;

    private UUID correlationId;

    private Instant eventAt;

    @BeforeEach
    void setUp() {

        adapter = new SharedCompanyUserCreationAudit(
                auditPort
        );

        // Represents a trusted server-side
        // authorization result.
        scope = new CreationScope(
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID().toString()
        );

        memberId = UUID.randomUUID();

        correlationId = UUID.randomUUID();

        eventAt = Instant.parse(
                "2026-12-08T06:00:00Z"
        );
    }

    @Test
    void forwardsCorrectAuditEventToSharedInfrastructure() {

        adapter.memberCreated(
                scope,
                memberId,
                eventAt,
                correlationId
        );

        // Capture the actual event passed to the shared
        // audit infrastructure.
        ArgumentCaptor<CompanyUserCreatedAudit> captor =
                ArgumentCaptor.forClass(
                        CompanyUserCreatedAudit.class
                );

        verify(auditPort, times(1))
                .appendCompanyUserCreationSuccess(
                        captor.capture()
                );

        CompanyUserCreatedAudit event =
                captor.getValue();

        // Verify that tenant, actor and target identifiers
        // have been preserved without modification.
        assertAll(
                () -> assertEquals(
                        scope.bankId(), event.bankId()),

                () -> assertEquals(
                        scope.companyId(), event.companyId()),

                () -> assertEquals(
                        scope.actorRef(), event.actorRef()),

                () -> assertEquals(
                        memberId, event.memberId()),

                () -> assertEquals(
                        correlationId, event.correlationId()),

                () -> assertEquals(
                        eventAt, event.eventAt())
        );

        verifyNoMoreInteractions(auditPort);
    }

    @Test
    void rejectsMissingCreationScope() {

        assertThrows(
                NullPointerException.class,
                () -> adapter.memberCreated(
                        null,
                        memberId,
                        eventAt,
                        correlationId
                )
        );

        // An operation without a trusted tenant scope
        // must never produce success audit evidence.
        verifyNoInteractions(auditPort);
    }

    @Test
    void rejectsMissingMemberIdentifier() {

        assertThrows(
                NullPointerException.class,
                () -> adapter.memberCreated(
                        scope,
                        null,
                        eventAt,
                        correlationId
                )
        );

        // Invalid audit events must not be forwarded
        // to the persistence infrastructure.
        verifyNoInteractions(auditPort);
    }

    @Test
    void propagatesSharedAuditFailure() {

        DataIntegrityViolationException failure =
                new DataIntegrityViolationException(
                        "Simulated audit failure"
                );

        doThrow(failure)
                .when(auditPort)
                .appendCompanyUserCreationSuccess(
                        any(CompanyUserCreatedAudit.class)
                );

        DataIntegrityViolationException actual =
                assertThrows(
                        DataIntegrityViolationException.class,
                        () -> adapter.memberCreated(
                                scope,
                                memberId,
                                eventAt,
                                correlationId
                        )
                );

        // The original failure must reach the enclosing
        // member creation service.
        assertSame(failure, actual);

        verify(auditPort, times(1))
                .appendCompanyUserCreationSuccess(
                        any(CompanyUserCreatedAudit.class)
                );

        verifyNoMoreInteractions(auditPort);
    }
}