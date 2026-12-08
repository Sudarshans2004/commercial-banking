package com.commercialbanking.audit.application;

import com.commercialbanking.audit.api.CompanyUserCreatedAudit;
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
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class CompanyUserAuditWriterTest {

    @Mock
    private AuditLogRepository auditLogRepository;

    private AuditWriter auditWriter;

    private CompanyUserCreatedAudit event;

    @BeforeEach
    void setUp() {

        // Test the real application service using a
        // mocked persistence dependency.
        auditWriter = new AuditWriter(auditLogRepository);

        event = new CompanyUserCreatedAudit(
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID().toString(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                Instant.parse("2026-12-08T06:00:00Z")
        );
    }

    @Test
    void appendsCompanyUserCreationAudit() {

        auditWriter.appendCompanyUserCreationSuccess(event);

        // Capture the server-generated audit identifier.
        ArgumentCaptor<UUID> auditIdCaptor =
                ArgumentCaptor.forClass(UUID.class);

        verify(auditLogRepository, times(1))
                .insertCompanyUserCreated(
                        auditIdCaptor.capture(),
                        same(event)
                );

        // The writer must generate an independent
        // identifier for the audit record.
        assertNotNull(auditIdCaptor.getValue());

        assertNotEquals(
                event.memberId(),
                auditIdCaptor.getValue()
        );

        verifyNoMoreInteractions(auditLogRepository);
    }

    @Test
    void rejectsNullAuditEventBeforePersistence() {

        assertThrows(
                NullPointerException.class,
                () -> auditWriter
                        .appendCompanyUserCreationSuccess(null)
        );

        // Invalid events must never reach PostgreSQL.
        verifyNoInteractions(auditLogRepository);
    }

    @Test
    void propagatesDatabaseFailure() {

        DataIntegrityViolationException databaseFailure =
                new DataIntegrityViolationException(
                        "Simulated audit database failure"
                );

        // Simulate a persistence failure during the
        // audit insertion operation.
        doThrow(databaseFailure)
                .when(auditLogRepository)
                .insertCompanyUserCreated(
                        any(UUID.class),
                        same(event)
                );

        DataIntegrityViolationException actual =
                assertThrows(
                        DataIntegrityViolationException.class,
                        () -> auditWriter
                                .appendCompanyUserCreationSuccess(
                                        event
                                )
                );

        // The writer must propagate the failure rather
        // than silently returning a successful result.
        assertSame(databaseFailure, actual);

        verify(auditLogRepository, times(1))
                .insertCompanyUserCreated(
                        any(UUID.class),
                        same(event)
                );
    }
}