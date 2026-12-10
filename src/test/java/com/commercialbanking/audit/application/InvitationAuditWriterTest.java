package com.commercialbanking.audit.application;

import com.commercialbanking.audit.api.InvitationAudit;
import com.commercialbanking.audit.infrastructure.persistence.AuditLogRepository;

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
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class InvitationAuditWriterTest {

    @Mock
    private AuditLogRepository auditLogRepository;

    private AuditWriter auditWriter;

    private InvitationAudit event;

    @BeforeEach
    void setUp() {

        auditWriter = new AuditWriter(
                auditLogRepository
        );

        event = new InvitationAudit(
                UUID.randomUUID(),
                UUID.randomUUID(),
                "company-admin-test",
                UUID.randomUUID(),
                UUID.randomUUID(),
                null,
                Instant.parse("2026-12-09T10:00:00Z"),
                UUID.randomUUID()
        );
    }

    @Test
    void delegatesInvitationAuditToSharedRepository() {

        auditWriter.appendInvitationSuccess(event);

        ArgumentCaptor<UUID> auditIdCaptor =
                ArgumentCaptor.forClass(UUID.class);

        verify(auditLogRepository).insertInvitation(
                auditIdCaptor.capture(),
                same(event)
        );

        // Audit identity must be independently generated.
        assertNotNull(auditIdCaptor.getValue());

        assertNotEquals(
                event.invitationId(),
                auditIdCaptor.getValue()
        );

        verifyNoMoreInteractions(auditLogRepository);
    }

    @Test
    void rejectsNullAuditEventBeforePersistence() {

        assertThrows(
                NullPointerException.class,

                () -> auditWriter
                        .appendInvitationSuccess(null)
        );

        verifyNoInteractions(auditLogRepository);
    }

    @Test
    void propagatesDatabaseFailure() {

        DataIntegrityViolationException databaseFailure =
                new DataIntegrityViolationException(
                        "Simulated invitation audit failure"
                );

        doThrow(databaseFailure)
                .when(auditLogRepository)
                .insertInvitation(
                        any(UUID.class),
                        same(event)
                );

        DataIntegrityViolationException actual =
                assertThrows(
                        DataIntegrityViolationException.class,

                        () -> auditWriter
                                .appendInvitationSuccess(event)
                );

        // Never suppress audit persistence exceptions.
        assertSame(databaseFailure, actual);

        verify(auditLogRepository).insertInvitation(
                any(UUID.class),
                same(event)
        );
    }
}