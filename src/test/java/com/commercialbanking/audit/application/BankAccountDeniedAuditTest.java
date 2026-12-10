package com.commercialbanking.audit.application;

import com.commercialbanking.audit.api.BankAccountDeniedAudit;
import com.commercialbanking.audit.api.BankAccountDeniedAudit.DenialReason;

import com.commercialbanking.audit.infrastructure.persistence.AuditLogRepository;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import org.mockito.ArgumentCaptor;

import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Unit tests for independent denial audit infrastructure.
 *
 * Uses the actual denial recorder and repository with
 * mocked JDBC operations.
 *
 * Actual REQUIRES_NEW transaction behavior must be
 * verified separately through PostgreSQL integration.
 */
class BankAccountDeniedAuditTest {

    private static final UUID BANK_ID =
            UUID.randomUUID();

    private static final UUID ADMIN_ID =
            UUID.randomUUID();

    private static final UUID CORRELATION_ID =
            UUID.randomUUID();

    private static final Instant EVENT_TIME =
            Instant.parse("2026-12-08T08:00:00Z");

    private JdbcTemplate jdbcTemplate;

    private DeniedAttemptRecorder recorder;

    @BeforeEach
    void setUp() {

        jdbcTemplate = mock(JdbcTemplate.class);

        AuditLogRepository repository =
                new AuditLogRepository(jdbcTemplate);

        recorder = new DeniedAttemptRecorder(repository);
    }

    /**
     * Both supported denial reasons must produce
     * a correctly scoped and sanitized audit record.
     */
    @ParameterizedTest
    @EnumSource(DenialReason.class)
    void shouldAppendSanitizedDenialAudit(
            DenialReason reason
    ) {

        BankAccountDeniedAudit event = event(reason);

        when(jdbcTemplate.update(

                anyString(),

                any(Object[].class)

        )).thenReturn(1);

        recorder.appendDenial(event);

        ArgumentCaptor<String> sqlCaptor =
                ArgumentCaptor.forClass(String.class);

        ArgumentCaptor<Object[]> argumentsCaptor =
                ArgumentCaptor.forClass(Object[].class);

        verify(jdbcTemplate).update(

                sqlCaptor.capture(),

                argumentsCaptor.capture()
        );

        String sql = sqlCaptor.getValue();

        Object[] arguments =
                argumentsCaptor.getValue();

        // Verify the append-only audit operation.
        assertTrue(
                sql.contains("INSERT INTO public.audit_log")
        );

        assertTrue(
                sql.contains("'BANK_ACCOUNT.MAINTAIN'")
        );

        assertTrue(
                sql.contains("'BANK_ACCOUNT'")
        );

        assertTrue(
                sql.contains("'DENIED'")
        );

        // Denial records must never include sensitive
        // account or legal customer identifiers.
        assertFalse(
                sql.contains("source_account_ref")
        );

        assertFalse(
                sql.contains("owner_customer_ref")
        );

        assertFalse(
                sql.contains("jsonb_build_object")
        );

        assertEquals(6, arguments.length);

        assertInstanceOf(UUID.class, arguments[0]);

        UUID generatedAuditId =
                (UUID) arguments[0];

        /*
         * Verify every bound parameter.
         *
         * There must be no foreign account reference,
         * raw exception message or client-provided reason.
         */
        assertArrayEquals(

                new Object[] {

                        generatedAuditId,

                        BANK_ID,

                        "bank-admin:" + ADMIN_ID,

                        EVENT_TIME.atOffset(ZoneOffset.UTC),

                        reason.name(),

                        CORRELATION_ID
                },

                arguments
        );

        verifyNoMoreInteractions(jdbcTemplate);
    }

    /**
     * Reject unexpected persistence results.
     *
     * The audit writer must not report a successful
     * append when exactly one row was not inserted.
     */
    @ParameterizedTest
    @ValueSource(ints = {0, 2})
    void shouldRejectUnexpectedInsertCount(
            int insertedRows
    ) {

        when(jdbcTemplate.update(

                anyString(),

                any(Object[].class)

        )).thenReturn(insertedRows);

        IllegalStateException exception =
                assertThrows(

                        IllegalStateException.class,

                        () -> recorder.appendDenial(
                                event(DenialReason.ACTION_FORBIDDEN)
                        )
                );

        assertEquals(

                "Bank account denial audit insertion failed",

                exception.getMessage()
        );
    }

    /**
     * Audit persistence failures must not be
     * silently suppressed.
     */
    @Test
    void shouldPropagateAuditDatabaseFailure() {

        DataAccessResourceFailureException failure =
                new DataAccessResourceFailureException(
                        "Simulated audit database failure"
                );

        when(jdbcTemplate.update(

                anyString(),

                any(Object[].class)

        )).thenThrow(failure);

        DataAccessResourceFailureException exception =
                assertThrows(

                        DataAccessResourceFailureException.class,

                        () -> recorder.appendDenial(
                                event(DenialReason.RESOURCE_NOT_FOUND)
                        )
                );

        assertSame(failure, exception);
    }

    /**
     * A missing event must not cause any database
     * interaction.
     */
    @Test
    void shouldRejectMissingEvent() {

        assertThrows(

                NullPointerException.class,

                () -> recorder.appendDenial(null)
        );

        verifyNoInteractions(jdbcTemplate);
    }

    /**
     * Database denial auditing requires a trusted
     * bank scope and a known local actor identity.
     *
     * Unscoped security failures must use a different
     * sanitized security logging mechanism.
     */
    @Test
    void shouldRejectMissingActorOrBankScope() {

        assertThrows(

                NullPointerException.class,

                () -> new BankAccountDeniedAudit(

                        null,

                        ADMIN_ID,

                        CORRELATION_ID,

                        EVENT_TIME,

                        DenialReason.ACTION_FORBIDDEN
                )
        );

        assertThrows(

                NullPointerException.class,

                () -> new BankAccountDeniedAudit(

                        BANK_ID,

                        null,

                        CORRELATION_ID,

                        EVENT_TIME,

                        DenialReason.ACTION_FORBIDDEN
                )
        );

        verifyNoInteractions(jdbcTemplate);
    }

    /**
     * Creates a synthetic scoped denial event.
     */
    private BankAccountDeniedAudit event(
            DenialReason reason
    ) {

        return new BankAccountDeniedAudit(

                BANK_ID,

                ADMIN_ID,

                CORRELATION_ID,

                EVENT_TIME,

                reason
        );
    }
}