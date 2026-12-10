
package com.commercialbanking.audit.application;

import com.commercialbanking.audit.api.CompanyAccountLinkCreatedAudit;

import com.commercialbanking.audit.infrastructure.persistence.AuditLogRepository;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import com.commercialbanking.audit.api.CompanyAccountLinkEndedAudit;
import org.mockito.ArgumentCaptor;

import org.springframework.dao.DataAccessResourceFailureException;

import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * Unit tests for company account link creation
 * audit persistence.
 *
 * Verifies tenant scope, parameter binding, generated
 * audit identity and failure propagation.
 *
 * Actual PostgreSQL JSONB persistence and transactional
 * rollback are verified with the creation service
 * integration tests.
 */
class CompanyAccountLinkAuditPersistenceTest {

    private static final UUID BANK_ID =
            UUID.randomUUID();

    private static final UUID COMPANY_ID =
            UUID.randomUUID();

    private static final UUID LINK_ID =
            UUID.randomUUID();

    private static final UUID ACCOUNT_ID =
            UUID.randomUUID();

    private static final UUID CORRELATION_ID =
            UUID.randomUUID();

    private static final String ACTOR_REF =
            "bank-admin:" + UUID.randomUUID();

    private static final Instant EVENT_AT =
            Instant.parse("2026-12-09T09:00:00Z");

    private static final String REASON =
            "Verified company account ownership";

    private JdbcTemplate jdbcTemplate;

    private AuditLogRepository repository;

    private AuditWriter writer;

    @BeforeEach
    void setUp() {

        jdbcTemplate = mock(JdbcTemplate.class);

        repository = new AuditLogRepository(
                jdbcTemplate
        );

        writer = new AuditWriter(repository);
    }

    /**
     * Verify the actual writer delegates the validated
     * event to the repository with a generated audit ID.
     */
    @Test
    void shouldAppendCreationAuditWithGeneratedId() {

        AuditLogRepository repositoryMock =
                mock(AuditLogRepository.class);

        AuditWriter auditWriter =
                new AuditWriter(repositoryMock);

        CompanyAccountLinkCreatedAudit event =
                event();

        auditWriter
                .appendCompanyAccountLinkCreationSuccess(
                        event
                );

        ArgumentCaptor<UUID> idCaptor =
                ArgumentCaptor.forClass(UUID.class);

        verify(repositoryMock)
                .insertCompanyAccountLinkCreated(
                        idCaptor.capture(),
                        same(event)
                );

        assertNotNull(idCaptor.getValue());

        // Audit identity must be independent of link identity.
        assertNotEquals(
                event.linkId(),
                idCaptor.getValue()
        );

        verifyNoMoreInteractions(repositoryMock);
    }

    /**
     * Verify all audit parameters are bound in the
     * correct order, including both bank and company scope.
     *
     * The JSONB snapshot must contain only the
     * permitted digital association attributes.
     */
    @Test
    void shouldInsertScopedAuditWithSafeSnapshot() {

        UUID auditId = UUID.randomUUID();

        when(jdbcTemplate.update(
                anyString(),
                any(Object[].class)
        )).thenReturn(1);

        repository.insertCompanyAccountLinkCreated(
                auditId,
                event()
        );

        ArgumentCaptor<String> sqlCaptor =
                ArgumentCaptor.forClass(String.class);

        verify(jdbcTemplate).update(

                sqlCaptor.capture(),

                eq(auditId),

                eq(BANK_ID),

                eq(COMPANY_ID),

                eq(ACTOR_REF),

                eq(EVENT_AT.atOffset(ZoneOffset.UTC)),

                eq("COMPANY_ACCOUNT_LINK.CREATE"),

                eq("COMPANY_ACCOUNT_LINK"),

                eq(LINK_ID.toString()),

                eq(REASON),

                eq(CORRELATION_ID),

                eq(ACCOUNT_ID.toString()),

                eq("LINKED"),

                eq(1L)
        );

        String sql = sqlCaptor.getValue();

        assertTrue(
                sql.contains("INSERT INTO public.audit_log")
        );

        assertTrue(sql.contains("company_id"));
        assertTrue(sql.contains("before_state"));
        assertTrue(sql.contains("after_state"));
        assertTrue(sql.contains("'SUCCESS'"));

        assertTrue(
                sql.contains("'accountId', CAST(? AS text)")
        );

        assertTrue(
                sql.contains("'status', CAST(? AS text)")
        );

        assertTrue(
                sql.contains("'version', CAST(? AS bigint)")
        );

        // hold_ref and before_state must be SQL NULL.
        assertTrue(
                sql.matches(
                        "(?s).*NULL,\\s*NULL,\\s*jsonb_build_object.*"
                )
        );

        // No restricted source or ownership identifiers.
        assertFalse(sql.contains("ownerCustomerRef"));
        assertFalse(sql.contains("sourceAccountRef"));
        assertFalse(sql.contains("customerRef"));
        assertFalse(sql.contains("idempotencyKey"));

        // Ensure the justification is passed as a bound
        // parameter rather than concatenated into SQL.
        assertFalse(sql.contains(REASON));

        assertEquals(
                13L,
                sql.chars()
                        .filter(character -> character == '?')
                        .count()
        );

        verifyNoMoreInteractions(jdbcTemplate);
    }

    /**
     * A missing audit event must not reach persistence.
     */
    @Test
    void shouldRejectNullAuditEvent() {

        assertThrows(

                NullPointerException.class,

                () -> writer
                        .appendCompanyAccountLinkCreationSuccess(
                                null
                        )
        );

        verifyNoInteractions(jdbcTemplate);
    }

    /**
     * An audit operation must insert exactly one row.
     *
     * Zero or multiple affected rows represent an
     * unexpected persistence result.
     */
    @ParameterizedTest
    @ValueSource(ints = {0, 2})
    void shouldRejectUnexpectedInsertedRowCount(
            int insertedRows
    ) {

        when(jdbcTemplate.update(
                anyString(),
                any(Object[].class)
        )).thenReturn(insertedRows);

        assertThrows(

                IllegalStateException.class,

                () -> writer
                        .appendCompanyAccountLinkCreationSuccess(
                                event()
                        )
        );

        verify(jdbcTemplate).update(
                anyString(),
                any(Object[].class)
        );
    }

    /**
     * Database failures must propagate through both
     * the audit repository and writer.
     *
     * Suppressing this exception could permit an
     * unaudited business mutation.
     */
    @Test
    void shouldPropagateAuditPersistenceFailure() {

        var failure =
                new DataAccessResourceFailureException(
                        "Simulated audit database failure"
                );

        when(jdbcTemplate.update(
                anyString(),
                any(Object[].class)
        )).thenThrow(failure);

        var exception = assertThrows(

                DataAccessResourceFailureException.class,

                () -> writer
                        .appendCompanyAccountLinkCreationSuccess(
                                event()
                        )
        );

        assertSame(failure, exception);

        verify(jdbcTemplate).update(
                anyString(),
                any(Object[].class)
        );
    }

    private CompanyAccountLinkCreatedAudit event() {

        return new CompanyAccountLinkCreatedAudit(

                BANK_ID,

                COMPANY_ID,

                ACTOR_REF,

                LINK_ID,

                ACCOUNT_ID,

                CORRELATION_ID,

                EVENT_AT,

                REASON,

                1L
        );
    }
    private CompanyAccountLinkEndedAudit endedEvent() {

        return new CompanyAccountLinkEndedAudit(
                BANK_ID,
                COMPANY_ID,
                ACTOR_REF,
                LINK_ID,
                ACCOUNT_ID,
                CORRELATION_ID,
                EVENT_AT,
                REASON,
                1L,
                2L
        );
    }
    @Test
    void shouldAppendWithdrawalAuditWithGeneratedId() {

        AuditLogRepository repositoryMock =
                mock(AuditLogRepository.class);

        AuditWriter auditWriter =
                new AuditWriter(repositoryMock);

        var event = endedEvent();

        auditWriter.appendCompanyAccountLinkEndSuccess(event);

        ArgumentCaptor<UUID> idCaptor =
                ArgumentCaptor.forClass(UUID.class);

        verify(repositoryMock)
                .insertCompanyAccountLinkEnded(
                        idCaptor.capture(),
                        same(event)
                );

        assertNotNull(idCaptor.getValue());

        assertNotEquals(LINK_ID, idCaptor.getValue());

        verifyNoMoreInteractions(repositoryMock);
    }
    @Test
    void shouldInsertWithdrawalAuditWithBeforeAndAfterState() {

        UUID auditId = UUID.randomUUID();

        when(jdbcTemplate.update(
                anyString(),
                any(Object[].class)
        )).thenReturn(1);

        repository.insertCompanyAccountLinkEnded(
                auditId,
                endedEvent()
        );

        ArgumentCaptor<String> sqlCaptor =
                ArgumentCaptor.forClass(String.class);

        verify(jdbcTemplate).update(
                sqlCaptor.capture(),

                eq(auditId),
                eq(BANK_ID),
                eq(COMPANY_ID),
                eq(ACTOR_REF),
                eq(EVENT_AT.atOffset(ZoneOffset.UTC)),
                eq("COMPANY_ACCOUNT_LINK.END"),
                eq("COMPANY_ACCOUNT_LINK"),
                eq(LINK_ID.toString()),
                eq(REASON),
                eq(CORRELATION_ID),

                // Previous association state.
                eq(ACCOUNT_ID.toString()),
                eq("LINKED"),
                eq(1L),

                // Resulting association state.
                eq(ACCOUNT_ID.toString()),
                eq("ENDED"),
                eq(2L),
                eq(EVENT_AT.toString())
        );

        String sql = sqlCaptor.getValue();

        assertTrue(sql.contains("INSERT INTO public.audit_log"));
        assertTrue(sql.contains("before_state"));
        assertTrue(sql.contains("after_state"));
        assertTrue(sql.contains("'SUCCESS'"));

        assertTrue(
                sql.contains("'endedAt', CAST(NULL AS text)")
        );

        assertTrue(
                sql.contains("'endedAt', CAST(? AS text)")
        );

        assertEquals(
                17L,
                sql.chars()
                        .filter(character -> character == '?')
                        .count()
        );

        // Restricted identifiers must never enter audit snapshots.
        assertFalse(sql.contains("sourceAccountRef"));
        assertFalse(sql.contains("ownerCustomerRef"));
        assertFalse(sql.contains(REASON));

        verifyNoMoreInteractions(jdbcTemplate);
    }
    @Test
    void shouldRejectNullWithdrawalAuditEvent() {

        assertThrows(
                NullPointerException.class,
                () -> writer.appendCompanyAccountLinkEndSuccess(null)
        );

        verifyNoInteractions(jdbcTemplate);
    }
    @ParameterizedTest
    @ValueSource(ints = {0, 2})
    void shouldRejectUnexpectedWithdrawalAuditRowCount(
            int insertedRows
    ) {

        when(jdbcTemplate.update(
                anyString(),
                any(Object[].class)
        )).thenReturn(insertedRows);

        assertThrows(
                IllegalStateException.class,
                () -> writer.appendCompanyAccountLinkEndSuccess(
                        endedEvent()
                )
        );
    }
    @Test
    void shouldPropagateWithdrawalAuditPersistenceFailure() {

        var failure = new DataAccessResourceFailureException(
                "Simulated withdrawal audit failure"
        );

        when(jdbcTemplate.update(
                anyString(),
                any(Object[].class)
        )).thenThrow(failure);

        var exception = assertThrows(
                DataAccessResourceFailureException.class,
                () -> writer.appendCompanyAccountLinkEndSuccess(
                        endedEvent()
                )
        );

        // Never suppress a mandatory audit persistence failure.
        assertSame(failure, exception);
    }
}
