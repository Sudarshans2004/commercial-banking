package com.commercialbanking.audit.application;

import com.commercialbanking.audit.api.AccountTypeCreatedAudit;
import com.commercialbanking.audit.api.AuditPort;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * PostgreSQL integration tests for append-only audit persistence.
 *
 * Verifies JSONB state storage, mandatory transaction
 * participation and rollback when audit persistence fails.
 *
 * Uses synthetic fixtures in the isolated integration database.
 *
 * Related requirements: FR-038, BR-038 and AT-038.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT
)
@ActiveProfiles("integration")
class AuditWriterIT {

    private static final Logger log =
            LoggerFactory.getLogger(AuditWriterIT.class);

    private static final UUID TEST_BANK_ID =
            UUID.fromString(
                    "10000000-0000-0000-0000-000000000001"
            );

    @Autowired
    private AuditPort auditPort;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private PlatformTransactionManager transactionManager;

    /**
     * Verifies the isolated integration database and confirms
     * that the synthetic bank fixture is available.
     */
    @BeforeEach
    void verifyTestEnvironment() {

        assertEquals(
                "banking_test",
                jdbcTemplate.queryForObject(
                        "SELECT current_database()",
                        String.class
                )
        );

        assertEquals(
                "banking_app",
                jdbcTemplate.queryForObject(
                        "SELECT current_user",
                        String.class
                )
        );

        assertEquals(
                1L,
                jdbcTemplate.queryForObject(
                        """
                        SELECT count(*)
                        FROM public.bank
                        WHERE id = ?
                        """,
                        Long.class,
                        TEST_BANK_ID
                )
        );
    }

    /**
     * Verifies that a successful creation audit contains
     * its permitted JSONB product values and correct scope.
     *
     * Rolls back the test transaction to preserve the
     * original integration database contents.
     */
    @Test
    void appendsSuccessAuditWithProductState() {

        UUID productId = UUID.randomUUID();
        UUID correlationId = UUID.randomUUID();

        String productCode = generateProductCode();

        AccountTypeCreatedAudit event = createEvent(
                TEST_BANK_ID,
                productId,
                correlationId,
                productCode
        );

        TransactionTemplate transaction =
                new TransactionTemplate(transactionManager);

        transaction.executeWithoutResult(status -> {

            insertProduct(productId, productCode);

            auditPort.appendSuccess(event);

            // Verify the inserted audit and its JSONB values.
            Long matchingRecords = jdbcTemplate.queryForObject(
                    """
                    SELECT count(*)
                    FROM public.audit_log
                    WHERE correlation_id = ?
                      AND bank_id = ?
                      AND company_id IS NULL
                      AND actor_ref = ?
                      AND action = 'ACCOUNT_TYPE.CREATE'
                      AND target_type = 'ACCOUNT_TYPE'
                      AND target_ref = ?
                      AND outcome = 'SUCCESS'
                      AND reason = ?
                      AND before_state IS NULL
                      AND hold_ref IS NULL
                      AND after_state ->> 'productCode' = ?
                      AND after_state ->> 'family' = 'DDA'
                      AND after_state ->> 'displayName'
                          = 'Integration Test Checking'
                      AND after_state ->> 'interestBearing'
                          = 'false'
                      AND after_state ->> 'status' = 'ACTIVE'
                      AND after_state ->> 'version' = '1'
                    """,
                    Long.class,
                    correlationId,
                    TEST_BANK_ID,
                    event.actorRef(),
                    productId.toString(),
                    event.reason(),
                    productCode
            );

            assertEquals(1L, matchingRecords);

            // Keep the integration database free of test records.
            status.setRollbackOnly();
        });

        assertEquals(0L, countAuditRecords(correlationId));
        assertEquals(0L, countProducts(productId));

        log.info(
                "Audit insertion, JSONB state and rollback verified"
        );
    }

    /**
     * Verifies that the success audit writer cannot be
     * invoked without an active business transaction.
     */
    @Test
    void rejectsAuditWithoutBusinessTransaction() {

        UUID correlationId = UUID.randomUUID();

        AccountTypeCreatedAudit event = createEvent(
                TEST_BANK_ID,
                UUID.randomUUID(),
                correlationId,
                generateProductCode()
        );

        assertThrows(
                IllegalTransactionStateException.class,
                () -> auditPort.appendSuccess(event)
        );

        assertEquals(0L, countAuditRecords(correlationId));

        log.info(
                "Audit without business transaction rejected"
        );
    }

    /**
     * Verifies that a database failure during audit insertion
     * rolls back a preceding business mutation.
     *
     * Uses an unknown bank reference to induce a real
     * PostgreSQL foreign-key constraint violation.
     */
    @Test
    void auditFailureRollsBackProductCreation() {

        UUID productId = UUID.randomUUID();
        UUID correlationId = UUID.randomUUID();
        UUID unknownBankId = UUID.randomUUID();

        String productCode = generateProductCode();

        AccountTypeCreatedAudit invalidEvent = createEvent(
                unknownBankId,
                productId,
                correlationId,
                productCode
        );

        TransactionTemplate transaction =
                new TransactionTemplate(transactionManager);

        assertThrows(
                DataIntegrityViolationException.class,
                () -> transaction.executeWithoutResult(status -> {

                    // Persist a valid product first.
                    insertProduct(productId, productCode);

                    assertEquals(1L, countProducts(productId));

                    // The invalid audit bank reference causes
                    // PostgreSQL to reject the audit insertion.
                    auditPort.appendSuccess(invalidEvent);
                })
        );

        // Neither operation may remain committed.
        assertEquals(0L, countProducts(productId));
        assertEquals(0L, countAuditRecords(correlationId));

        log.info(
                "Audit failure rolled back product creation"
        );
    }

    /**
     * Creates a synthetic audit event containing only
     * test product attributes.
     */
    private AccountTypeCreatedAudit createEvent(
            UUID bankId,
            UUID productId,
            UUID correlationId,
            String productCode
    ) {

        return new AccountTypeCreatedAudit(
                bankId,
                "bank-admin:" + UUID.randomUUID(),
                productId,
                correlationId,
                Instant.now(),
                "Verify product creation audit",
                productCode,
                "DDA",
                "Integration Test Checking",
                false,
                1L
        );
    }

    /**
     * Inserts a synthetic account product using the
     * restricted application database role.
     */
    private void insertProduct(
            UUID productId,
            String productCode
    ) {

        jdbcTemplate.update(
                """
                INSERT INTO public.account_type (
                    id,
                    bank_id,
                    product_code,
                    family,
                    display_name,
                    interest_bearing,
                    status,
                    created_by,
                    created_at,
                    updated_at,
                    version
                )
                VALUES (
                    ?, ?, ?, 'DDA',
                    'Integration Test Checking',
                    false, 'ACTIVE',
                    'integration-test',
                    now(), now(), 1
                )
                """,
                productId,
                TEST_BANK_ID,
                productCode
        );
    }

    /**
     * Counts audit records associated with a synthetic
     * test correlation identifier.
     */
    private long countAuditRecords(UUID correlationId) {

        return jdbcTemplate.queryForObject(
                """
                SELECT count(*)
                FROM public.audit_log
                WHERE correlation_id = ?
                """,
                Long.class,
                correlationId
        );
    }

    /**
     * Counts products associated with a test identifier.
     */
    private long countProducts(UUID productId) {

        return jdbcTemplate.queryForObject(
                """
                SELECT count(*)
                FROM public.account_type
                WHERE id = ?
                """,
                Long.class,
                productId
        );
    }

    /**
     * Generates a unique synthetic product code within
     * the database's 32-character limit.
     */
    private String generateProductCode() {

        return "AUDIT_" + UUID.randomUUID()
                .toString()
                .replace("-", "")
                .substring(0, 16);
    }
}
