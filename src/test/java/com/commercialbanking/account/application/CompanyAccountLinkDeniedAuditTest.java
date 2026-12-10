package com.commercialbanking.account.application;

import com.commercialbanking.audit.api.CompanyAccountLinkDeniedAudit;
import com.commercialbanking.audit.api.CompanyAccountLinkDeniedAudit.Operation;
import com.commercialbanking.audit.api.CompanyAccountLinkDeniedAudit.DenialReason;

import com.commercialbanking.audit.application.CompanyAccountLinkDenialAuditWriter;
import com.commercialbanking.audit.infrastructure.persistence.AuditLogRepository;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.dao.DataAccessResourceFailureException;

import org.mockito.ArgumentCaptor;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CompanyAccountLinkDeniedAuditTest {

    private static final UUID BANK_ID = UUID.randomUUID();

    private static final UUID CORRELATION_ID = UUID.randomUUID();

    private static final String ACTOR =
            "bank-admin:" + UUID.randomUUID();

    private static final Instant NOW =
            Instant.parse("2026-12-09T10:00:00Z");

    @Test
    void shouldUseAllowlistedAuditActions() {

        assertEquals(
                "COMPANY_ACCOUNT_LINK.CREATE",
                event(Operation.CREATE).action()
        );

        assertEquals(
                "COMPANY_ACCOUNT_LINK.END",
                event(Operation.END).action()
        );

        assertEquals(
                "COMPANY_ACCOUNT_LINK",
                event(Operation.END).targetType()
        );
    }

    @Test
    void shouldRejectInvalidActorReference() {

        assertThrows(
                IllegalArgumentException.class,
                () -> new CompanyAccountLinkDeniedAudit(
                        BANK_ID,
                        "invalid\0actor",
                        CORRELATION_ID,
                        NOW,
                        Operation.CREATE,
                        DenialReason.RESOURCE_NOT_FOUND
                )
        );
    }

    @Test
    void shouldDelegateToAuditRepository() {

        var repository = mock(AuditLogRepository.class);

        var writer =
                new CompanyAccountLinkDenialAuditWriter(repository);

        var event = event(Operation.CREATE);

        writer.appendDenied(event);

        var captor = ArgumentCaptor.forClass(UUID.class);

        verify(repository).insertCompanyAccountLinkDenied(
                captor.capture(),
                same(event)
        );

        assertNotNull(captor.getValue());

        verifyNoMoreInteractions(repository);
    }

    @Test
    void shouldPersistOnlyRedactedDenialEvidence() {

        var jdbc = mock(JdbcTemplate.class);

        var repository = new AuditLogRepository(jdbc);

        UUID auditId = UUID.randomUUID();

        when(jdbc.update(
                anyString(),
                any(Object[].class)
        )).thenReturn(1);

        repository.insertCompanyAccountLinkDenied(
                auditId,
                event(Operation.END)
        );

        var sqlCaptor = ArgumentCaptor.forClass(String.class);

        verify(jdbc).update(
                sqlCaptor.capture(),
                eq(auditId),
                eq(BANK_ID),
                eq(ACTOR),
                eq(NOW.atOffset(ZoneOffset.UTC)),
                eq("COMPANY_ACCOUNT_LINK.END"),
                eq("COMPANY_ACCOUNT_LINK"),
                eq("RESOURCE_NOT_FOUND"),
                eq(CORRELATION_ID)
        );

        String sql = sqlCaptor.getValue();

        assertTrue(sql.contains("'DENIED'"));

        assertEquals(
                8L,
                sql.chars().filter(c -> c == '?').count()
        );

        // Verify no requested company, target or state is persisted.
        assertTrue(
                sql.contains(
                        "?, ?, NULL, ?, ?, ?, ?, NULL,"
                )
        );

        assertTrue(
                sql.contains(
                        "'DENIED', ?, ?, NULL, NULL, NULL"
                )
        );
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 2})
    void shouldRejectUnexpectedRowCount(int rows) {

        var jdbc = mock(JdbcTemplate.class);

        var repository = new AuditLogRepository(jdbc);

        when(jdbc.update(
                anyString(),
                any(Object[].class)
        )).thenReturn(rows);

        assertThrows(
                IllegalStateException.class,
                () -> repository.insertCompanyAccountLinkDenied(
                        UUID.randomUUID(),
                        event(Operation.CREATE)
                )
        );
    }

    @Test
    void shouldPropagateAuditPersistenceFailure() {

        var repository = mock(AuditLogRepository.class);

        var writer =
                new CompanyAccountLinkDenialAuditWriter(repository);

        var failure = new DataAccessResourceFailureException(
                "Simulated audit failure"
        );

        doThrow(failure).when(repository)
                .insertCompanyAccountLinkDenied(any(), any());

        assertSame(
                failure,
                assertThrows(
                        DataAccessResourceFailureException.class,
                        () -> writer.appendDenied(
                                event(Operation.END)
                        )
                )
        );
    }

    private CompanyAccountLinkDeniedAudit event(
            Operation operation
    ) {

        return new CompanyAccountLinkDeniedAudit(
                BANK_ID,
                ACTOR,
                CORRELATION_ID,
                NOW,
                operation,
                DenialReason.RESOURCE_NOT_FOUND
        );
    }
}