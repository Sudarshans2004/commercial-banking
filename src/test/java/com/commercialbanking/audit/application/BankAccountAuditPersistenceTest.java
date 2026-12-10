package com.commercialbanking.audit.application;

import com.commercialbanking.audit.api.BankAccountMaintainedAudit;
import com.commercialbanking.audit.api.BankAccountMaintainedAudit.AccountState;
import com.commercialbanking.audit.infrastructure.persistence.AuditLogRepository;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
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
 * Verifies source bank account maintenance audit
 * delegation and parameterized persistence.
 *
 * Uses real AuditWriter and AuditLogRepository instances
 * with mocked JDBC operations.
 *
 * Transaction enforcement and database rollback are
 * verified separately through PostgreSQL integration tests.
 *
 * Related requirements: FR-038, BR-038 and AT-038.
 */
class BankAccountAuditPersistenceTest {

    private static final UUID BANK_ID =
            UUID.randomUUID();

    private static final UUID ACCOUNT_ID =
            UUID.randomUUID();

    private static final UUID CORRELATION_ID =
            UUID.randomUUID();

    private static final String ACTOR_REF =
            "bank-admin:" + UUID.randomUUID();

    private static final Instant EVENT_TIME =
            Instant.parse("2026-12-08T07:00:00Z");

    private static final String REASON =
            "Authorized account suspension";

    private JdbcTemplate jdbcTemplate;

    private AuditWriter auditWriter;

    @BeforeEach
    void setUp() {

        jdbcTemplate = mock(JdbcTemplate.class);

        // Reuse the real persistence implementation so
        // the test verifies actual SQL parameter mapping.
        AuditLogRepository auditLogRepository =
                new AuditLogRepository(jdbcTemplate);

        auditWriter =
                new AuditWriter(auditLogRepository);
    }

    /**
     * Verifies that the audit writer delegates to the
     * repository and binds the permitted audit attributes
     * in the correct SQL parameter order.
     */
    @Test
    void shouldInsertBankAccountMaintenanceAudit() {

        BankAccountMaintainedAudit event =
                createSuspensionEvent();

        when(jdbcTemplate.update(
                anyString(),
                any(Object[].class)
        )).thenReturn(1);

        auditWriter.appendBankAccountMaintenanceSuccess(
                event
        );

        ArgumentCaptor<String> sqlCaptor =
                ArgumentCaptor.forClass(String.class);

        ArgumentCaptor<Object[]> argumentsCaptor =
                ArgumentCaptor.forClass(Object[].class);

        verify(jdbcTemplate, times(1)).update(
                sqlCaptor.capture(),
                argumentsCaptor.capture()
        );

        String sql = sqlCaptor.getValue();

        Object[] arguments =
                argumentsCaptor.getValue();

        // Ensure the existing append-only audit table
        // is used with the correct resource type.
        assertTrue(
                sql.contains("INSERT INTO public.audit_log")
        );

        assertTrue(
                sql.contains("'BANK_ACCOUNT'")
        );

        assertTrue(
                sql.contains("'SUCCESS'")
        );

        // Both snapshots must include the security epoch.
        assertTrue(
                sql.contains("'epoch'")
        );

        // Restricted source identifiers must not appear
        // in the SQL snapshot field definitions.
        assertFalse(
                sql.contains("source_account_ref")
        );

        assertFalse(
                sql.contains("owner_customer_ref")
        );

        assertFalse(
                sql.contains("last_four")
        );

        // Eight event attributes plus five before-state
        // attributes and five after-state attributes.
        assertEquals(
                18,
                arguments.length
        );

        assertInstanceOf(
                UUID.class,
                arguments[0]
        );

        UUID generatedAuditId =
                (UUID) arguments[0];

        /*
         * Verify every bound value and its position.
         * This detects incorrect snapshot ordering or
         * accidentally omitted audit attributes.
         */
        assertArrayEquals(

                new Object[] {

                        generatedAuditId,

                        BANK_ID,

                        ACTOR_REF,

                        EVENT_TIME.atOffset(ZoneOffset.UTC),

                        "BANK_ACCOUNT.SUSPEND",

                        ACCOUNT_ID.toString(),

                        REASON,

                        CORRELATION_ID,

                        // Before-state attributes.
                        "Business Payroll",

                        "PAYROLL",

                        "ACTIVE",

                        1L,

                        1L,

                        // After-state attributes.
                        "Business Payroll",

                        "PAYROLL",

                        "SUSPENDED",

                        2L,

                        2L
                },

                arguments
        );

        verifyNoMoreInteractions(jdbcTemplate);
    }

    /**
     * An audit insertion must affect exactly one row.
     *
     * Zero rows or multiple rows indicate an unexpected
     * persistence result and must prevent commit.
     */
    @ParameterizedTest
    @ValueSource(ints = {0, 2})
    void shouldRejectUnexpectedAuditInsertCount(
            int insertedRows
    ) {

        when(jdbcTemplate.update(
                anyString(),
                any(Object[].class)
        )).thenReturn(insertedRows);

        IllegalStateException exception = assertThrows(

                IllegalStateException.class,

                () -> auditWriter
                        .appendBankAccountMaintenanceSuccess(
                                createSuspensionEvent()
                        )
        );

        assertEquals(

                "Bank account maintenance audit insertion failed",

                exception.getMessage()
        );

        verify(jdbcTemplate, times(1)).update(

                anyString(),

                any(Object[].class)
        );
    }

    /**
     * Database failures must propagate through both
     * repository and writer.
     *
     * Swallowing this exception could allow the account
     * mutation to commit without mandatory audit evidence.
     */
    @Test
    void shouldPropagateAuditDatabaseFailure() {

        DataAccessResourceFailureException databaseFailure =
                new DataAccessResourceFailureException(
                        "Simulated audit store unavailable"
                );

        when(jdbcTemplate.update(

                anyString(),

                any(Object[].class)

        )).thenThrow(databaseFailure);

        DataAccessResourceFailureException exception =
                assertThrows(

                        DataAccessResourceFailureException.class,

                        () -> auditWriter
                                .appendBankAccountMaintenanceSuccess(
                                        createSuspensionEvent()
                                )
                );

        assertSame(

                databaseFailure,

                exception
        );
    }

    /**
     * A missing audit event must be rejected before
     * any database operation takes place.
     */
    @Test
    void shouldRejectMissingAuditEvent() {

        assertThrows(

                NullPointerException.class,

                () -> auditWriter
                        .appendBankAccountMaintenanceSuccess(
                                null
                        )
        );

        verifyNoInteractions(jdbcTemplate);
    }

    /**
     * Builds an immutable synthetic audit event for an
     * authorized account suspension.
     *
     * Suspension advances both resource version and
     * authorization review epoch.
     */
    private BankAccountMaintainedAudit
    createSuspensionEvent() {

        AccountState before =
                new AccountState(

                        "Business Payroll",

                        "PAYROLL",

                        "ACTIVE",

                        1L,

                        1L
                );

        AccountState after =
                new AccountState(

                        "Business Payroll",

                        "PAYROLL",

                        "SUSPENDED",

                        2L,

                        2L
                );

        return new BankAccountMaintainedAudit(

                BANK_ID,

                ACTOR_REF,

                ACCOUNT_ID,

                CORRELATION_ID,

                EVENT_TIME,

                REASON,

                before,

                after
        );
    }
}