
package com.commercialbanking.account.application;

import com.commercialbanking.account.domain.BankAccountPurpose;
import com.commercialbanking.account.domain.BankAccountStatus;

import com.commercialbanking.audit.api.BankAccountMaintainedAudit;
import com.commercialbanking.audit.infrastructure.persistence.AuditLogRepository;

import jakarta.persistence.OptimisticLockException;
import org.springframework.transaction.TransactionDefinition;

import java.util.concurrent.BrokenBarrierException;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;

import org.springframework.dao.DataIntegrityViolationException;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;

/**
 * PostgreSQL integration tests for source bank
 * account maintenance.
 *
 * Verifies:
 * - Actual account metadata persistence.
 * - Account lifecycle transitions.
 * - Hibernate resource version increments.
 * - Authorization epoch management.
 * - Stale resource version rejection.
 * - Atomic success audit persistence.
 * - Business rollback when success auditing fails.
 * - Independent denial audit persistence.
 *
 * The test class deliberately does not use @Transactional.
 *
 * Each application service invocation must complete its
 * transaction so committed database state can be verified.
 *
 * Related requirements:
 * FR-006, FR-025, FR-028,
 * FR-036, FR-037, FR-038 and BR-038.
 *
 * Architecture: A04 and Section 10.3.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT
)
@ActiveProfiles("integration")
class BankAccountMaintenanceServiceIT {

    private static final String ORIGINAL_TITLE =
            "Integration Business Payroll";

    private static final String UPDATED_TITLE =
            "Integration Business Reserve";

    private static final String REASON =
            "Authorized integration test maintenance";

    @Autowired
    private BankAccountMaintenanceService service;

    /*
     * Used to establish an enclosing business transaction
     * when verifying independent denial audit persistence.
     */
    @Autowired
    private PlatformTransactionManager transactionManager;

    // Uses the application's restricted runtime DataSource.
    @Autowired
    private JdbcTemplate jdbcTemplate;

    /*
     * The real repository is used for normal operations.
     *
     * A spy allows one specific test to induce an actual
     * PostgreSQL audit insertion failure.
     */
    @MockitoSpyBean
    private AuditLogRepository auditLogRepository;

    @Value("${spring.datasource.url}")
    private String databaseUrl;

    @Value("${spring.flyway.password}")
    private String ownerPassword;

    @Value("${app.identity.bank-staff.issuer-uri}")
    private String bankStaffIssuer;

    private JdbcTemplate ownerJdbc;

    private TransactionTemplate ownerTransaction;

    private UUID bankId;

    private UUID adminId;

    private UUID productId;

    private UUID accountId;

    private String subjectRef;

    private boolean fixturesCreated;

    /**
     * Creates isolated synthetic source inventory.
     *
     * Source-account creation is restricted to the fixture
     * owner connection. The production service continues
     * to execute using banking_app.
     */
    @BeforeEach
    void setUp() {

        verifyIntegrationDatabase();

        bankId = UUID.randomUUID();

        adminId = UUID.randomUUID();

        productId = UUID.randomUUID();

        accountId = UUID.randomUUID();

        subjectRef = "it-account-admin-" + adminId;

        DriverManagerDataSource ownerDataSource =
                new DriverManagerDataSource(
                        databaseUrl,
                        "banking_owner",
                        ownerPassword
                );

        ownerJdbc = new JdbcTemplate(ownerDataSource);

        ownerTransaction = new TransactionTemplate(
                new DataSourceTransactionManager(ownerDataSource)
        );

        // Verify the fixture connection before writing data.
        assertEquals(
                "banking_test",
                ownerJdbc.queryForObject(
                        "SELECT current_database()",
                        String.class
                )
        );

        assertEquals(
                "banking_owner",
                ownerJdbc.queryForObject(
                        "SELECT current_user",
                        String.class
                )
        );

        ownerTransaction.executeWithoutResult(status ->
                createFixtures()
        );

        fixturesCreated = true;

        authenticateBankAdministrator();
    }

    /**
     * TEST 6 — Real PostgreSQL cross-bank isolation.
     *
     * Creates a second synthetic bank and administrator.
     *
     * The second bank's administrator attempts to suspend
     * a real source account belonging to the original bank.
     *
     * Expected behavior:
     * - Foreign and unknown accounts are rejected identically.
     * - The foreign account remains unchanged.
     * - No success audit is generated.
     * - Denial evidence belongs only to the caller's bank.
     * - Foreign account identifiers are not exposed in audits.
     *
     * Related requirements:
     * FR-036, BR-036, AT-036 and FR-038.
     */
    @Test
    void shouldRejectForeignBankAndUnknownAccountsIdentically() {

        UUID foreignBankId = UUID.randomUUID();

        UUID foreignAdminId = UUID.randomUUID();

        String foreignSubject =
                "it-foreign-admin-" + foreignAdminId;

        UUID foreignRequestCorrelation =
                UUID.randomUUID();

        UUID unknownRequestCorrelation =
                UUID.randomUUID();

        UUID unknownAccountId =
                UUID.randomUUID();

        /*
         * Capture the original account's committed state.
         *
         * This account belongs to the first synthetic bank.
         */
        PersistedAccount before = readAccount();

        /*
         * Create the second bank and administrator using
         * the guarded integration database owner connection.
         *
         * No runtime privileges are changed.
         */
        ownerTransaction.executeWithoutResult(status -> {

            createAdditionalBankAdministrator(

                    foreignBankId,

                    foreignAdminId,

                    foreignSubject
            );
        });

        try {

            /*
             * Replace authentication with the administrator
             * belonging to the second synthetic bank.
             *
             * The application must resolve this identity
             * through the real database authorization logic.
             */
            authenticateBankAdministrator(foreignSubject);

            /*
             * Attempt to modify a real source account
             * belonging to another bank.
             */
            BankAccountNotFoundException foreignFailure =
                    assertThrows(

                            BankAccountNotFoundException.class,

                            () -> service.maintainLifecycle(

                                    new BankAccountMaintenanceCommand.Lifecycle(

                                            accountId,

                                            1L,

                                            BankAccountStatus.SUSPENDED,

                                            REASON
                                    ),

                                    foreignRequestCorrelation
                            )
                    );

            /*
             * Attempt the same operation using an invented
             * account identifier.
             *
             * The service must not distinguish foreign
             * resources from nonexistent resources.
             */
            BankAccountNotFoundException unknownFailure =
                    assertThrows(

                            BankAccountNotFoundException.class,

                            () -> service.maintainLifecycle(

                                    new BankAccountMaintenanceCommand.Lifecycle(

                                            unknownAccountId,

                                            1L,

                                            BankAccountStatus.SUSPENDED,

                                            REASON
                                    ),

                                    unknownRequestCorrelation
                            )
                    );

            assertEquals(

                    foreignFailure.getMessage(),

                    unknownFailure.getMessage()
            );

            assertEquals(

                    "Bank account not found",

                    foreignFailure.getMessage()
            );

            /*
             * Verify that the complete original account
             * state remains unchanged after both denials.
             */
            assertEquals(before, readAccount());

            assertAccountState(

                    "ACTIVE",

                    1L,

                    1L
            );

            // No successful mutation is permitted.
            assertEquals(0L, auditCount());

            /*
             * Verify both denial events belong to the
             * administrator's own bank.
             */
            assertScopedDenial(

                    foreignBankId,

                    foreignAdminId,

                    foreignRequestCorrelation
            );

            assertScopedDenial(

                    foreignBankId,

                    foreignAdminId,

                    unknownRequestCorrelation
            );

            /*
             * Exactly two denial records should exist
             * under the second synthetic bank.
             */
            assertEquals(

                    2L,

                    jdbcTemplate.queryForObject(

                            """
                            SELECT COUNT(*)
                            FROM public.audit_log
                            WHERE bank_id = ?
                            """,

                            Long.class,

                            foreignBankId

                    ).longValue()
            );

            /*
             * The target account's bank must not receive
             * audit evidence attributed to a foreign actor.
             */
            assertEquals(

                    0L,

                    jdbcTemplate.queryForObject(

                            """
                            SELECT COUNT(*)
                            FROM public.audit_log
                            WHERE bank_id = ?
                            """,

                            Long.class,

                            bankId

                    ).longValue()
            );

        } finally {

            /*
             * Always remove authentication and additional
             * synthetic fixtures, including when an
             * assertion fails.
             */
            SecurityContextHolder.clearContext();

            removeAdditionalBankAdministrator(

                    foreignBankId,

                    foreignAdminId
            );
        }
    }

    /**
     * Creates an additional synthetic bank and administrator.
     *
     * Used only by the cross-bank isolation integration test.
     *
     * Runs through the already verified banking_test
     * fixture-owner connection.
     *
     * The second bank does not require source accounts
     * of its own to test unauthorized access to Bank A.
     */
    private void createAdditionalBankAdministrator(

            UUID additionalBankId,

            UUID additionalAdminId,

            String additionalSubject

    ) {

        String bankCode = "IT_"
                + additionalBankId.toString()
                .replace("-", "")
                .substring(0, 16)
                .toUpperCase(java.util.Locale.ROOT);

        ownerJdbc.update(

                """
                INSERT INTO public.bank (
                    id,
                    bank_code,
                    legal_name,
                    support_email,
                    created_by,
                    created_at,
                    updated_at,
                    version
                )
                VALUES (
                    ?, ?,
                    'Additional Integration Test Bank',
                    'test@example.com',
                    'system:integration-test',
                    CURRENT_TIMESTAMP,
                    CURRENT_TIMESTAMP,
                    1
                )
                """,

                additionalBankId,

                bankCode
        );

        ownerJdbc.update(

                """
                INSERT INTO public.bank_admin (
                    id,
                    bank_id,
                    issuer,
                    subject_ref,
                    display_name,
                    status,
                    created_at,
                    updated_at,
                    version
                )
                VALUES (
                    ?, ?, ?, ?,
                    'Additional Integration Test Administrator',
                    'ACTIVE',
                    CURRENT_TIMESTAMP,
                    CURRENT_TIMESTAMP,
                    1
                )
                """,

                additionalAdminId,

                additionalBankId,

                bankStaffIssuer,

                additionalSubject
        );
    }

    /**
     * Verifies that one rejected account operation
     * produced sanitized, independently committed
     * denial evidence.
     *
     * The audit belongs to the requesting administrator's
     * bank, not the bank owning the targeted account.
     */
    private void assertScopedDenial(

            UUID expectedBankId,

            UUID expectedAdminId,

            UUID expectedCorrelationId

    ) {

        /*
         * queryForMap requires exactly one matching row.
         *
         * Missing or duplicate denial records therefore
         * cause the integration test to fail.
         */
        var denial = jdbcTemplate.queryForMap(

                """
                SELECT bank_id,
                       company_id,
                       actor_ref,
                       action,
                       target_type,
                       target_ref,
                       outcome,
                       reason,
                       correlation_id,
                       before_state,
                       after_state
                FROM public.audit_log
                WHERE bank_id = ?
                  AND correlation_id = ?
                  AND outcome = 'DENIED'
                """,

                expectedBankId,

                expectedCorrelationId
        );

        assertEquals(

                expectedBankId,

                denial.get("bank_id")
        );

        assertEquals(

                "bank-admin:" + expectedAdminId,

                denial.get("actor_ref")
        );

        assertEquals(

                "BANK_ACCOUNT.MAINTAIN",

                denial.get("action")
        );

        assertEquals(

                "BANK_ACCOUNT",

                denial.get("target_type")
        );

        assertEquals(

                "DENIED",

                denial.get("outcome")
        );

        assertEquals(

                "RESOURCE_NOT_FOUND",

                denial.get("reason")
        );

        assertEquals(

                expectedCorrelationId,

                denial.get("correlation_id")
        );

        /*
         * Prevent foreign-resource disclosure through
         * denial audit records.
         */
        assertNull(denial.get("company_id"));

        assertNull(denial.get("target_ref"));

        assertNull(denial.get("before_state"));

        assertNull(denial.get("after_state"));
    }

    /**
     * Removes only the additional synthetic bank fixtures
     * created by the cross-bank isolation test.
     *
     * This cleanup uses the guarded integration database
     * owner connection, not the application runtime role.
     *
     * Production audit records remain append-only.
     */
    private void removeAdditionalBankAdministrator(

            UUID additionalBankId,

            UUID additionalAdminId

    ) {

        ownerTransaction.executeWithoutResult(status -> {

            /*
             * Remove redacted denial audit fixtures before
             * deleting the bank referenced by those records.
             */
            ownerJdbc.update(

                    """
                    DELETE FROM public.audit_log
                    WHERE bank_id = ?
                    """,

                    additionalBankId
            );

            ownerJdbc.update(

                    """
                    DELETE FROM public.bank_admin
                    WHERE id = ?
                      AND bank_id = ?
                    """,

                    additionalAdminId,

                    additionalBankId
            );

            ownerJdbc.update(

                    """
                    DELETE FROM public.bank
                    WHERE id = ?
                    """,

                    additionalBankId
            );
        });
    }

    /**
     * Prevent accidental fixture insertion into banking_dev
     * or another database.
     *
     * This guard also ensures that business operations
     * execute using the restricted runtime role.
     */
    private void verifyIntegrationDatabase() {

        assertTrue(
                databaseUrl.matches(
                        "jdbc:postgresql://"
                                + "(127\\.0\\.0\\.1|localhost)"
                                + ":5434/banking_test"
                                + "(\\?.*)?"
                ),
                "Local PostgreSQL integration database required"
        );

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
    }

    /**
     * Creates the minimum required source records
     * using the existing Flyway schema.
     *
     * All primary identifiers are unique to this test.
     */
    private void createFixtures() {

        String bankCode = "IT_"
                + bankId.toString()
                .replace("-", "")
                .substring(0, 16)
                .toUpperCase(java.util.Locale.ROOT);

        ownerJdbc.update(
                """
                INSERT INTO public.bank (
                    id,
                    bank_code,
                    legal_name,
                    support_email,
                    created_by,
                    created_at,
                    updated_at,
                    version
                )
                VALUES (
                    ?, ?, 'Integration Test Bank',
                    'test@example.com',
                    'system:integration-test',
                    CURRENT_TIMESTAMP,
                    CURRENT_TIMESTAMP,
                    1
                )
                """,
                bankId,
                bankCode
        );

        ownerJdbc.update(
                """
                INSERT INTO public.bank_admin (
                    id,
                    bank_id,
                    issuer,
                    subject_ref,
                    display_name,
                    status,
                    created_at,
                    updated_at,
                    version
                )
                VALUES (
                    ?, ?, ?, ?,
                    'Integration Test Administrator',
                    'ACTIVE',
                    CURRENT_TIMESTAMP,
                    CURRENT_TIMESTAMP,
                    1
                )
                """,
                adminId,
                bankId,
                bankStaffIssuer,
                subjectRef
        );

        ownerJdbc.update(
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
                    ?, ?,
                    'IT_DDA',
                    'DDA',
                    'Integration Business Checking',
                    false,
                    'ACTIVE',
                    'system:integration-test',
                    CURRENT_TIMESTAMP,
                    CURRENT_TIMESTAMP,
                    1
                )
                """,
                productId,
                bankId
        );

        /*
         * Only the controlled fixture connection creates
         * the existing source account.
         *
         * No account-opening API or runtime privilege
         * modification is introduced.
         */
        ownerJdbc.update(
                """
                INSERT INTO public.bank_account (
                    id,
                    bank_id,
                    source_account_ref,
                    owner_customer_ref,
                    account_type_id,
                    title,
                    last_four,
                    purpose,
                    currency,
                    status,
                    created_at,
                    updated_at,
                    version,
                    epoch
                )
                VALUES (
                    ?, ?,
                    'IT-SOURCE-ACCOUNT',
                    'IT-VERIFIED-CUSTOMER',
                    ?, ?,
                    '7812',
                    'PAYROLL',
                    'USD',
                    'ACTIVE',
                    CURRENT_TIMESTAMP,
                    CURRENT_TIMESTAMP,
                    1,
                    1
                )
                """,
                accountId,
                bankId,
                productId,
                ORIGINAL_TITLE
        );
    }

    /**
     * Authenticates the administrator belonging to the
     * original synthetic integration-test bank.
     *
     * Preserves compatibility with all existing tests.
     */
    private void authenticateBankAdministrator() {

        authenticateBankAdministrator(subjectRef);
    }

    /**
     * Establishes a synthetic authenticated Bank Staff identity.
     *
     * Used by cross-bank and concurrent integration tests.
     *
     * SecurityContextHolder is thread-local, so concurrent
     * worker threads must establish their own authentication.
     *
     * Actual administrator authorization is still performed
     * by BankScopePolicy and BankActorWriteAuthority.
     */
    private void authenticateBankAdministrator(
            String administratorSubject
    ) {

        Instant now = Instant.now();

        Jwt jwt = Jwt.withTokenValue("integration-test-token")

                .header("alg", "RS256")

                .issuer(bankStaffIssuer)

                .subject(administratorSubject)

                .issuedAt(now)

                .expiresAt(now.plusSeconds(300))

                .audience(List.of("commercial-banking-api"))

                .claim("amr", List.of("pwd", "otp"))

                .build();

        JwtAuthenticationToken authentication =
                new JwtAuthenticationToken(
                        jwt,
                        List.of()
                );

        var context =
                SecurityContextHolder.createEmptyContext();

        context.setAuthentication(authentication);

        SecurityContextHolder.setContext(context);
    }
    /**
     * TEST 1:
     *
     * Metadata correction must commit the actual database
     * change, advance version and preserve epoch.
     */
    @Test
    void shouldCommitMetadataChangeAndAudit() {

        UUID correlationId = UUID.randomUUID();

        BankAccountMaintenanceResult result =
                service.maintainMetadata(

                        new BankAccountMaintenanceCommand.Metadata(
                                accountId,
                                1L,
                                UPDATED_TITLE,
                                BankAccountPurpose.RESERVE,
                                REASON
                        ),

                        correlationId
                );

        assertEquals(2L, result.version());

        assertEquals(UPDATED_TITLE, result.title());

        PersistedAccount state = readAccount();

        assertEquals(UPDATED_TITLE, state.title());

        assertEquals("RESERVE", state.purpose());

        assertEquals("ACTIVE", state.status());

        assertEquals(2L, state.version());

        assertEquals(1L, state.epoch());

        assertEquals(1L, auditCount());

        assertAudit(
                correlationId,
                "BANK_ACCOUNT.UPDATE",
                "ACTIVE",
                "ACTIVE",
                1L,
                2L,
                1L,
                1L
        );
    }

    /**
     * TEST 2:
     *
     * Suspension, restoration and closure must follow
     * the approved lifecycle and epoch rules.
     */
    @Test
    void shouldCommitLifecycleTransitionsAndAudit() {

        UUID suspensionId = UUID.randomUUID();

        service.maintainLifecycle(

                lifecycle(
                        BankAccountStatus.SUSPENDED,
                        1L
                ),

                suspensionId
        );

        assertAccountState("SUSPENDED", 2L, 2L);

        assertAudit(
                suspensionId,
                "BANK_ACCOUNT.SUSPEND",
                "ACTIVE",
                "SUSPENDED",
                1L,
                2L,
                1L,
                2L
        );

        UUID restorationId = UUID.randomUUID();

        service.maintainLifecycle(

                lifecycle(
                        BankAccountStatus.ACTIVE,
                        2L
                ),

                restorationId
        );

        /*
         * Restoration preserves the withdrawal epoch.
         *
         * Previously reviewed permissions must not
         * silently become effective again.
         */
        assertAccountState("ACTIVE", 3L, 2L);

        assertAudit(
                restorationId,
                "BANK_ACCOUNT.RESTORE",
                "SUSPENDED",
                "ACTIVE",
                2L,
                3L,
                2L,
                2L
        );

        UUID closureId = UUID.randomUUID();

        service.maintainLifecycle(

                lifecycle(
                        BankAccountStatus.CLOSED,
                        3L
                ),

                closureId
        );

        assertAccountState("CLOSED", 4L, 3L);

        assertAudit(
                closureId,
                "BANK_ACCOUNT.CLOSE",
                "ACTIVE",
                "CLOSED",
                3L,
                4L,
                2L,
                3L
        );

        // Closed source accounts must never be reopened.
        assertThrows(

                BankAccountLifecycleConflictException.class,

                () -> service.maintainLifecycle(

                        lifecycle(
                                BankAccountStatus.ACTIVE,
                                4L
                        ),

                        UUID.randomUUID()
                )
        );

        assertAccountState("CLOSED", 4L, 3L);

        assertEquals(3L, auditCount());
    }

    /**
     * TEST 3:
     *
     * A stale expected version must not overwrite
     * a previously committed account mutation.
     */
    @Test
    void shouldRejectStaleVersionWithoutAnotherAudit() {

        service.maintainLifecycle(

                lifecycle(
                        BankAccountStatus.SUSPENDED,
                        1L
                ),

                UUID.randomUUID()
        );

        assertThrows(

                OptimisticLockException.class,

                () -> service.maintainLifecycle(

                        lifecycle(
                                BankAccountStatus.ACTIVE,
                                1L
                        ),

                        UUID.randomUUID()
                )
        );

        assertAccountState("SUSPENDED", 2L, 2L);

        assertEquals(1L, auditCount());
    }

    /**
     * TEST 4 — AT-038:
     *
     * Induce a real PostgreSQL audit insertion failure
     * after the account mutation has already been flushed.
     *
     * Both the account mutation and audit insertion
     * must roll back.
     *
     * Retrying after recovery must produce exactly
     * one committed mutation and success audit event.
     */
    @Test
    void shouldRollbackAccountAndAuditThenAllowRetry() {

        UUID correlationId = UUID.randomUUID();

        AtomicBoolean failFirstInsert =
                new AtomicBoolean(true);

        doAnswer(invocation -> {

            UUID auditId = invocation.getArgument(0);

            // Execute the real audit insertion first.
            invocation.callRealMethod();

            if (failFirstInsert.getAndSet(false)) {

                /*
                 * Insert the same audit row again.
                 *
                 * PostgreSQL must reject the duplicate
                 * audit primary key with SQLSTATE 23505.
                 *
                 * This induces a real database error
                 * without changing schema constraints,
                 * privileges or production code.
                 */
                jdbcTemplate.update(

                        """
                        INSERT INTO public.audit_log
                        SELECT *
                        FROM public.audit_log
                        WHERE id = ?
                        """,

                        auditId
                );
            }

            return null;

        }).when(auditLogRepository)

                .insertBankAccountMaintained(

                        any(UUID.class),

                        any(BankAccountMaintainedAudit.class)
                );

        BankAccountMaintenanceCommand.Lifecycle command =
                lifecycle(
                        BankAccountStatus.SUSPENDED,
                        1L
                );

        assertThrows(

                DataIntegrityViolationException.class,

                () -> service.maintainLifecycle(

                        command,

                        correlationId
                )
        );

        /*
         * These queries execute after the failed service
         * transaction has completed.
         *
         * They verify actual persisted database state,
         * not the previously managed entity.
         */
        assertAccountState("ACTIVE", 1L, 1L);

        assertEquals(0L, auditCount());

        assertEquals(
                ORIGINAL_TITLE,
                readAccount().title()
        );

        // The simulated audit failure has now recovered.
        BankAccountMaintenanceResult result =
                service.maintainLifecycle(

                        command,

                        correlationId
                );

        assertEquals(2L, result.version());

        assertAccountState("SUSPENDED", 2L, 2L);

        assertEquals(1L, auditCount());

        assertAudit(
                correlationId,
                "BANK_ACCOUNT.SUSPEND",
                "ACTIVE",
                "SUSPENDED",
                1L,
                2L,
                1L,
                2L
        );
    }

    /**
     * TEST 5 — Independent denial audit verification.
     *
     * Verifies that denial audit evidence survives rollback
     * of an enclosing PostgreSQL business transaction.
     *
     * A controlled fixture mutation is performed before
     * attempting an unauthorized account lookup.
     *
     * Expected behavior:
     * - Business mutation is rolled back.
     * - Account version and epoch remain unchanged.
     * - No success audit is committed.
     * - Exactly one independent denial audit is committed.
     *
     * Related requirements:
     * FR-036, FR-038 and BR-038.
     */
    @Test
    void shouldPersistDenialIndependentlyOfBusinessRollback() {

        UUID correlationId = UUID.randomUUID();

        UUID unknownAccountId = UUID.randomUUID();

        TransactionTemplate businessTransaction =
                new TransactionTemplate(transactionManager);

        /*
         * Execute the rejected operation inside an
         * enclosing business transaction.
         *
         * This proves actual rollback behavior rather
         * than only verifying a mocked audit invocation.
         */
        assertThrows(

                BankAccountNotFoundException.class,

                () -> businessTransaction.executeWithoutResult(
                        transactionStatus -> {

                            /*
                             * Controlled integration-test mutation.
                             *
                             * This uses an isolated synthetic account
                             * in banking_test, not development inventory.
                             *
                             * The temporary title must never commit.
                             */
                            int changed = jdbcTemplate.update(

                                    """
                                    UPDATE public.bank_account
                                    SET title = ?
                                    WHERE id = ?
                                      AND bank_id = ?
                                    """,

                                    "Temporary uncommitted title",

                                    accountId,

                                    bankId
                            );

                            assertEquals(1, changed);

                            /*
                             * Confirm the temporary mutation is
                             * visible within this transaction.
                             */
                            assertEquals(

                                    "Temporary uncommitted title",

                                    readAccount().title()
                            );

                            /*
                             * Attempt maintenance on an unknown
                             * account within the authorized scope.
                             *
                             * The actual maintenance service must
                             * reject the request and schedule
                             * independent denial auditing.
                             */
                            service.maintainLifecycle(

                                    new BankAccountMaintenanceCommand.Lifecycle(

                                            unknownAccountId,

                                            1L,

                                            BankAccountStatus.SUSPENDED,

                                            REASON
                                    ),

                                    correlationId
                            );
                        }
                )
        );

        /*
         * Verify committed PostgreSQL state after the
         * rejected business transaction has completed.
         *
         * The temporary title must have been rolled back.
         */
        assertEquals(

                ORIGINAL_TITLE,

                readAccount().title()
        );

        assertAccountState(
                "ACTIVE",
                1L,
                1L
        );

        // No successful account mutation may be audited.
        assertEquals(0L, auditCount());

        /*
         * Read independently committed denial evidence.
         *
         * queryForMap fails if the query returns
         * zero rows or multiple rows.
         */
        var denial = jdbcTemplate.queryForMap(

                """
                SELECT bank_id,
                       company_id,
                       actor_ref,
                       action,
                       target_type,
                       target_ref,
                       outcome,
                       reason,
                       correlation_id,
                       before_state,
                       after_state
                FROM public.audit_log
                WHERE bank_id = ?
                  AND correlation_id = ?
                  AND outcome = 'DENIED'
                """,

                bankId,

                correlationId
        );

        // The denial belongs to the authenticated actor's bank.
        assertEquals(

                bankId,

                denial.get("bank_id")
        );

        assertEquals(

                "bank-admin:" + adminId,

                denial.get("actor_ref")
        );

        assertEquals(

                "BANK_ACCOUNT.MAINTAIN",

                denial.get("action")
        );

        assertEquals(

                "BANK_ACCOUNT",

                denial.get("target_type")
        );

        assertEquals(

                "DENIED",

                denial.get("outcome")
        );

        assertEquals(

                "RESOURCE_NOT_FOUND",

                denial.get("reason")
        );

        assertEquals(

                correlationId,

                denial.get("correlation_id")
        );

        /*
         * The denied operation has not established
         * access to any target account.
         *
         * Therefore, the audit must not expose target
         * ownership information or resource snapshots.
         */
        assertNull(denial.get("company_id"));

        assertNull(denial.get("target_ref"));

        assertNull(denial.get("before_state"));

        assertNull(denial.get("after_state"));

        /*
         * Verify exactly one audit record was generated
         * for this request, irrespective of outcome.
         *
         * Prevent duplicate denial or misleading success
         * records for the same maintenance attempt.
         */
        assertEquals(

                1L,

                jdbcTemplate.queryForObject(

                        """
                        SELECT COUNT(*)
                        FROM public.audit_log
                        WHERE bank_id = ?
                          AND correlation_id = ?
                        """,

                        Long.class,

                        bankId,

                        correlationId

                ).longValue()
        );
    }

    /**
     * Constructs a valid lifecycle command using
     * the current synthetic account identifier.
     */
    private BankAccountMaintenanceCommand.Lifecycle lifecycle(

            BankAccountStatus targetStatus,

            long version

    ) {

        return new BankAccountMaintenanceCommand.Lifecycle(

                accountId,

                version,

                targetStatus,

                REASON
        );
    }

    /**
     * Retrieves account state using JDBC.
     *
     * Inside a transaction, this observes transactional state.
     * Outside a transaction, it observes committed state.
     *
     * Avoids relying on Hibernate's persistence-context cache
     * when verifying transaction outcomes.
     */
    private PersistedAccount readAccount() {

        return jdbcTemplate.queryForObject(

                """
                SELECT title, purpose, status, version, epoch
                FROM public.bank_account
                WHERE id = ?
                  AND bank_id = ?
                """,

                (rs, rowNumber) -> new PersistedAccount(

                        rs.getString("title"),

                        rs.getString("purpose"),

                        rs.getString("status"),

                        rs.getLong("version"),

                        rs.getLong("epoch")
                ),

                accountId,

                bankId
        );
    }

    /**
     * Verifies the persisted account lifecycle,
     * resource version and authorization epoch.
     */
    private void assertAccountState(

            String status,

            long version,

            long epoch

    ) {

        PersistedAccount state = readAccount();

        assertNotNull(state);

        assertEquals(status, state.status());

        assertEquals(version, state.version());

        assertEquals(epoch, state.epoch());
    }

    /**
     * Counts only successful mutation audit records
     * for the current synthetic source account.
     *
     * Independent denial records are deliberately
     * excluded from this helper.
     */
    private long auditCount() {

        Long count = jdbcTemplate.queryForObject(

                """
                SELECT COUNT(*)
                FROM public.audit_log
                WHERE bank_id = ?
                  AND target_type = 'BANK_ACCOUNT'
                  AND target_ref = ?
                  AND outcome = 'SUCCESS'
                """,

                Long.class,

                bankId,

                accountId.toString()
        );

        return count.longValue();
    }

    /**
     * Verifies the actual stored JSONB snapshots,
     * actor identity, resource scope and correlation ID
     * of a successful account mutation.
     */
    private void assertAudit(

            UUID correlationId,

            String action,

            String beforeStatus,

            String afterStatus,

            long beforeVersion,

            long afterVersion,

            long beforeEpoch,

            long afterEpoch

    ) {

        var audit = jdbcTemplate.queryForMap(

                """
                SELECT action,
                       actor_ref,
                       reason,
                       company_id,
                       before_state ->> 'status' AS before_status,
                       after_state ->> 'status' AS after_status,
                       before_state ->> 'version' AS before_version,
                       after_state ->> 'version' AS after_version,
                       before_state ->> 'epoch' AS before_epoch,
                       after_state ->> 'epoch' AS after_epoch,
                       before_state ->> 'title' AS before_title,
                       after_state ->> 'title' AS after_title
                FROM public.audit_log
                WHERE bank_id = ?
                  AND target_type = 'BANK_ACCOUNT'
                  AND target_ref = ?
                  AND correlation_id = ?
                  AND outcome = 'SUCCESS'
                """,

                bankId,

                accountId.toString(),

                correlationId
        );

        assertEquals(action, audit.get("action"));

        assertEquals(

                "bank-admin:" + adminId,

                audit.get("actor_ref")
        );

        assertEquals(REASON, audit.get("reason"));

        // Source account maintenance is bank-scoped.
        assertNull(audit.get("company_id"));

        assertEquals(

                beforeStatus,

                audit.get("before_status")
        );

        assertEquals(

                afterStatus,

                audit.get("after_status")
        );

        assertEquals(

                Long.toString(beforeVersion),

                audit.get("before_version")
        );

        assertEquals(

                Long.toString(afterVersion),

                audit.get("after_version")
        );

        assertEquals(

                Long.toString(beforeEpoch),

                audit.get("before_epoch")
        );

        assertEquals(

                Long.toString(afterEpoch),

                audit.get("after_epoch")
        );

        assertEquals(

                ORIGINAL_TITLE,

                audit.get("before_title")
        );

        assertEquals(

                "BANK_ACCOUNT.UPDATE".equals(action)
                        ? UPDATED_TITLE
                        : ORIGINAL_TITLE,

                audit.get("after_title")
        );
    }

    /**
     * Safe, immutable representation of the actual
     * persisted account state.
     */
    private record PersistedAccount(

            String title,

            String purpose,

            String status,

            long version,

            long epoch

    ) {
    }

    /**
     * Removes only the synthetic fixtures created
     * by this integration test.
     *
     * Uses the controlled integration database owner,
     * never the application's runtime role.
     *
     * Both SUCCESS and DENIED audit records must be
     * removed before deleting the synthetic bank.
     *
     * Production audit deletion is not permitted.
     */
    @AfterEach
    void cleanUp() {

        SecurityContextHolder.clearContext();

        if (!fixturesCreated) {

            return;
        }

        ownerTransaction.executeWithoutResult(status -> {

            /*
             * UPDATED FOR INDEPENDENT DENIAL AUDITING.
             *
             * Delete audit records belonging exclusively
             * to the unique synthetic bank created by
             * this integration test.
             *
             * Denial records contain target_ref = NULL.
             * Filtering by account target_ref would leave
             * those records behind.
             *
             * This operation is restricted to the guarded
             * banking_test database owner connection.
             */
            ownerJdbc.update(

                    """
                    DELETE FROM public.audit_log
                    WHERE bank_id = ?
                    """,

                    bankId
            );

            // Remove the synthetic source account.
            ownerJdbc.update(

                    """
                    DELETE FROM public.bank_account
                    WHERE id = ?
                      AND bank_id = ?
                    """,

                    accountId,

                    bankId
            );

            // Remove the synthetic account product.
            ownerJdbc.update(

                    """
                    DELETE FROM public.account_type
                    WHERE id = ?
                      AND bank_id = ?
                    """,

                    productId,

                    bankId
            );

            // Remove the synthetic Bank Admin.
            ownerJdbc.update(

                    """
                    DELETE FROM public.bank_admin
                    WHERE id = ?
                      AND bank_id = ?
                    """,

                    adminId,

                    bankId
            );

            /*
             * Delete the synthetic bank last because
             * all dependent fixture records reference it.
             */
            ownerJdbc.update(

                    """
                    DELETE FROM public.bank
                    WHERE id = ?
                    """,

                    bankId
            );
        });

        fixturesCreated = false;
    }
    /**
     * TEST 7 — Concurrent source account maintenance.
     *
     * Starts two independent worker threads and database
     * transactions using the same expected resource version.
     *
     * One request attempts suspension, while the other
     * attempts permanent closure.
     *
     * Both operations are valid from the initial ACTIVE state.
     *
     * Expected behavior:
     * - Exactly one operation succeeds.
     * - Exactly one operation receives a stale-version error.
     * - Account version advances only once.
     * - Authorization epoch advances only once.
     * - Exactly one success audit is committed.
     *
     * Related requirements:
     * FR-037, BR-037, AT-037 and FR-038.
     */
    @Test
    void shouldAllowOnlyOneConcurrentMaintenanceAtSameVersion()
            throws Exception {

        UUID suspensionCorrelationId =
                UUID.randomUUID();

        UUID closureCorrelationId =
                UUID.randomUUID();

        /*
         * Both worker transactions must reach the barrier
         * before attempting account maintenance.
         *
         * This avoids testing only sequential requests.
         */
        CyclicBarrier transactionBarrier =
                new CyclicBarrier(2);

        ExecutorService executor =
                Executors.newFixedThreadPool(2);

        try {

            /*
             * Both requests use version 1.
             *
             * Neither worker knows which operation will
             * acquire the PostgreSQL account row lock first.
             */
            Future<ConcurrentOutcome> suspensionFuture =
                    executor.submit(() ->

                            executeConcurrentMaintenance(

                                    BankAccountStatus.SUSPENDED,

                                    suspensionCorrelationId,

                                    transactionBarrier
                            )
                    );

            Future<ConcurrentOutcome> closureFuture =
                    executor.submit(() ->

                            executeConcurrentMaintenance(

                                    BankAccountStatus.CLOSED,

                                    closureCorrelationId,

                                    transactionBarrier
                            )
                    );

            /*
             * Bounded waiting prevents the test from
             * hanging indefinitely if locking fails.
             */
            ConcurrentOutcome suspensionOutcome =
                    suspensionFuture.get(

                            30,

                            TimeUnit.SECONDS
                    );

            ConcurrentOutcome closureOutcome =
                    closureFuture.get(

                            30,

                            TimeUnit.SECONDS
                    );

            List<ConcurrentOutcome> outcomes =
                    List.of(

                            suspensionOutcome,

                            closureOutcome
                    );

            /*
             * Exactly one operation must commit
             * successfully.
             */
            List<ConcurrentOutcome> successful =
                    outcomes.stream()

                            .filter(outcome -> !outcome.stale())

                            .toList();

            /*
             * Exactly one operation must be rejected
             * because the expected version is stale.
             */
            List<ConcurrentOutcome> rejected =
                    outcomes.stream()

                            .filter(ConcurrentOutcome::stale)

                            .toList();

            assertEquals(1, successful.size());

            assertEquals(1, rejected.size());

            ConcurrentOutcome winner =
                    successful.getFirst();

            ConcurrentOutcome loser =
                    rejected.getFirst();

            assertNotNull(winner.result());

            assertNull(loser.result());

            assertEquals(

                    2L,

                    winner.result().version()
            );

            assertEquals(

                    winner.requestedStatus(),

                    winner.result().status()
            );

            /*
             * Verify committed PostgreSQL state.
             *
             * Both suspension and closure advance the
             * authorization epoch by one.
             *
             * The losing operation must not overwrite
             * the winner's committed account state.
             */
            assertAccountState(

                    winner.requestedStatus().name(),

                    2L,

                    2L
            );

            assertEquals(

                    ORIGINAL_TITLE,

                    readAccount().title()
            );

            // Only one successful mutation is permitted.
            assertEquals(1L, auditCount());

            String expectedAction =
                    winner.requestedStatus()
                            == BankAccountStatus.SUSPENDED

                            ? "BANK_ACCOUNT.SUSPEND"

                            : "BANK_ACCOUNT.CLOSE";

            /*
             * Verify that the committed audit belongs
             * to the operation that actually succeeded.
             */
            assertAudit(

                    winner.correlationId(),

                    expectedAction,

                    "ACTIVE",

                    winner.requestedStatus().name(),

                    1L,

                    2L,

                    1L,

                    2L
            );

            /*
             * Stale versions are not authorization denials.
             *
             * Under the existing implementation, the
             * losing request must not create a success
             * or denial audit record.
             */
            assertEquals(

                    0L,

                    jdbcTemplate.queryForObject(

                            """
                            SELECT COUNT(*)
                            FROM public.audit_log
                            WHERE bank_id = ?
                              AND correlation_id = ?
                            """,

                            Long.class,

                            bankId,

                            loser.correlationId()

                    ).longValue()
            );

            assertEquals(

                    1L,

                    jdbcTemplate.queryForObject(

                            """
                            SELECT COUNT(*)
                            FROM public.audit_log
                            WHERE bank_id = ?
                            """,

                            Long.class,

                            bankId

                    ).longValue()
            );

        } finally {

            /*
             * Ensure worker threads terminate before
             * the integration fixture cleanup begins.
             */
            executor.shutdownNow();

            assertTrue(

                    executor.awaitTermination(

                            30,

                            TimeUnit.SECONDS
                    ),

                    "Concurrent maintenance workers did not terminate"
            );
        }
    }
    /**
     * Executes one concurrent account maintenance request
     * inside its own database transaction.
     *
     * Each worker establishes its own security context
     * because Spring Security authentication is thread-local.
     *
     * Only expected optimistic version failures are
     * converted into a rejected test outcome.
     *
     * All unexpected failures propagate to the main
     * integration test through the Future.
     */
    private ConcurrentOutcome executeConcurrentMaintenance(

            BankAccountStatus targetStatus,

            UUID correlationId,

            CyclicBarrier transactionBarrier

    ) {

        authenticateBankAdministrator();

        try {

            TransactionTemplate transaction =
                    new TransactionTemplate(transactionManager);

            /*
             * Use the same transaction isolation level
             * as the production maintenance service.
             */
            transaction.setIsolationLevel(

                    TransactionDefinition
                            .ISOLATION_READ_COMMITTED
            );

            transaction.setTimeout(20);

            BankAccountMaintenanceResult result =
                    transaction.execute(transactionStatus -> {

                        /*
                         * PostgreSQL transaction-local timeouts
                         * prevent unexpected indefinite lock waits.
                         *
                         * They disappear when this transaction
                         * completes and do not modify database
                         * configuration permanently.
                         */
                        jdbcTemplate.execute(

                                "SET LOCAL lock_timeout = '10s'"
                        );

                        jdbcTemplate.execute(

                                "SET LOCAL statement_timeout = '15s'"
                        );

                        /*
                         * Ensure both independent database
                         * transactions are established before
                         * entering account maintenance.
                         */
                        awaitConcurrentTransactions(

                                transactionBarrier
                        );

                        /*
                         * Invoke the actual transactional service.
                         *
                         * Both workers deliberately submit the
                         * same expected version: 1.
                         */
                        return service.maintainLifecycle(

                                lifecycle(
                                        targetStatus,
                                        1L
                                ),

                                correlationId
                        );
                    });

            assertNotNull(result);

            /*
             * TransactionTemplate returns only after
             * successful transaction completion.
             */
            return new ConcurrentOutcome(

                    correlationId,

                    targetStatus,

                    result,

                    false
            );

        } catch (OptimisticLockException exception) {

            /*
             * The other transaction committed a newer
             * account version before this request could
             * perform its mutation.
             */
            return new ConcurrentOutcome(

                    correlationId,

                    targetStatus,

                    null,

                    true
            );

        } finally {

            /*
             * Worker threads must never retain
             * authentication after execution.
             */
            SecurityContextHolder.clearContext();
        }
    }
    /**
     * Waits until both independent worker transactions
     * are ready to attempt account maintenance.
     *
     * A timeout or broken barrier represents an
     * integration-test failure, not a business rejection.
     */
    private void awaitConcurrentTransactions(
            CyclicBarrier transactionBarrier
    ) {

        try {

            transactionBarrier.await(

                    10,

                    TimeUnit.SECONDS
            );

        } catch (InterruptedException exception) {

            Thread.currentThread().interrupt();

            throw new IllegalStateException(

                    "Concurrent maintenance worker interrupted",

                    exception
            );

        } catch (BrokenBarrierException
                 | TimeoutException exception) {

            throw new IllegalStateException(

                    "Concurrent maintenance synchronization failed",

                    exception
            );
        }
    }
    /**
     * Test-only immutable representation of a concurrent
     * maintenance transaction outcome.
     *
     * A successful operation contains its committed result.
     *
     * A stale operation has no result and is marked rejected.
     */
    private record ConcurrentOutcome(

            UUID correlationId,

            BankAccountStatus requestedStatus,

            BankAccountMaintenanceResult result,

            boolean stale

    ) {
    }
}
