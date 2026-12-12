package com.commercialbanking.bankingservice.application;

import com.commercialbanking.bank.application.UnauthorizedBankAdminException;

import com.commercialbanking.bankingservice.domain.BankServiceCode;
import com.commercialbanking.bankingservice.domain.BankServiceScope;
import com.commercialbanking.bankingservice.domain.BankServiceStatus;
import com.commercialbanking.audit.api.BankServiceMaintainedAudit;
import com.commercialbanking.audit.api.BankServiceMaintainedAudit.ServiceState;
import com.commercialbanking.audit.infrastructure.persistence.AuditLogRepository;

import com.commercialbanking.bankingservice.domain.policy.BankServiceTransitionException;

import jakarta.persistence.OptimisticLockException;

import org.springframework.test.util.AopTestUtils;
import com.commercialbanking.bankingservice.infrastructure.persistence.BankServiceRepository;
import com.commercialbanking.bankingservice.web.dto.BankServiceResponse;
import org.springframework.test.util.AopTestUtils;
import com.commercialbanking.common.idempotency.CommandDigests;
import com.commercialbanking.common.idempotency.CommandReceipt;
import com.commercialbanking.common.idempotency.CommandReceiptRepository;
import com.commercialbanking.common.idempotency.IdempotencyConflictException;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import org.springframework.core.env.Environment;
import org.springframework.dao.DataAccessResourceFailureException;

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
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * Real PostgreSQL integration tests for retry-safe
 * bank service creation.
 *
 * Requirements:
 * FR-007, FR-036, FR-038 and FR-041.
 *
 * Uses actual production application services,
 * authorization policies, repositories, audit writer
 * and command receipt infrastructure.
 *
 * The receipt repository is spied only to support
 * controlled receipt-persistence failure injection.
 *
 * Successful scenarios commit their transactions
 * before subsequent replay requests are executed.
 */
@SpringBootTest(
        webEnvironment =
                SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "spring.datasource.url=jdbc:postgresql://127.0.0.1:5434/banking_test",
                "spring.datasource.username=banking_app",
                "spring.datasource.password=${TEST_DB_PASSWORD}",
                "spring.flyway.url=jdbc:postgresql://127.0.0.1:5434/banking_test",
                "spring.flyway.user=banking_owner",
                "spring.flyway.password=${TEST_DB_OWNER_PASSWORD}",
                "spring.jpa.hibernate.ddl-auto=validate",
                "spring.flyway.clean-disabled=true",
                "spring.sql.init.mode=never"
        }
)
@ActiveProfiles("integration")
class BankServiceCreationIT {

    private static final String TEST_URL =
            "jdbc:postgresql://127.0.0.1:5434/banking_test";

    private static final String FIXTURE_ACTOR =
            "p6-creation-it";

    private static final String ROUTE =
            "POST /api/v1/bank/services";

    private static final String KEY =
            "p6-service-creation-key";

    @Autowired
    private BankServiceCreationService creationService;

    @Autowired
    private BankServiceMaintenanceService maintenanceService;

    @Autowired
    private BankServiceRepository services;

    @Autowired
    private JdbcTemplate runtime;

    @Autowired
    private Environment environment;

    @Autowired
    private PlatformTransactionManager transactionManager;

    // Real repository behavior is preserved unless
    // explicitly overridden by the negative test.
    @MockitoSpyBean
    private CommandReceiptRepository receiptRepository;
    /**
     * Uses actual audit persistence by default.
     *
     * The spy allows controlled failure injection
     * during maintenance rollback verification.
     */
    @MockitoSpyBean
    private AuditLogRepository maintenanceAuditRepository;


    private JdbcTemplate owner;

    private TransactionTemplate ownerTransaction;

    private UUID bankId;

    private UUID adminId;

    private String subject;

    private String issuer;

    private boolean seeded;

    private boolean cleanupSafe = true;

    // -------------------------------------------------
    // Synthetic fixture preparation
    // -------------------------------------------------

    @BeforeEach
    void createFixtures() {

        SecurityContextHolder.clearContext();

        // Never run privileged fixture operations against
        // the development or production database.
        verifyConnection(runtime, "banking_app");

        var ownerDataSource =
                new DriverManagerDataSource();

        ownerDataSource.setUrl(TEST_URL);

        ownerDataSource.setUsername("banking_owner");

        ownerDataSource.setPassword(
                environment.getRequiredProperty(
                        "TEST_DB_OWNER_PASSWORD"
                )
        );

        owner = new JdbcTemplate(ownerDataSource);

        ownerTransaction = new TransactionTemplate(
                new DataSourceTransactionManager(
                        ownerDataSource
                )
        );

        verifyConnection(owner, "banking_owner");

        bankId = UUID.randomUUID();

        adminId = UUID.randomUUID();

        subject = "p6-create-" + adminId;

        // Match the issuer used by the existing
        // production BankScopePolicy configuration.
        issuer = environment.getRequiredProperty(
                "app.identity.bank-staff.issuer-uri"
        );

        // Uppercase bank code satisfies ck_bank_code.
        // Total length is 20 characters.
        String bankCode =
                "P6C_" + bankId.toString()
                        .replace("-", "")
                        .substring(0, 16)
                        .toUpperCase(Locale.ROOT);

        // Both fixture roots must commit together before
        // the application service resolves the actor.
        ownerTransaction.executeWithoutResult(status -> {

            owner.update(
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
                        ?, ?, ?, ?, ?,
                        CURRENT_TIMESTAMP,
                        CURRENT_TIMESTAMP,
                        1
                    )
                    """,
                    bankId,
                    bankCode,
                    "P6 Creation Integration Bank",
                    "support@example.invalid",
                    FIXTURE_ACTOR
            );

            owner.update(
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
                        ?, ?, ?, ?, ?,
                        'ACTIVE',
                        CURRENT_TIMESTAMP,
                        CURRENT_TIMESTAMP,
                        1
                    )
                    """,
                    adminId,
                    bankId,
                    issuer,
                    subject,
                    "P6 Synthetic Administrator"
            );
        });

        seeded = true;

        authenticate();
    }

    /**
     * Installs a synthetic authenticated identity.
     *
     * The actual application authorization components
     * must still resolve and validate the local
     * administrator record from PostgreSQL.
     *
     * JWT signature and live MFA/session enforcement
     * belong to existing security foundation tests.
     */
    private void authenticate() {

        authenticateAs(subject);
    }

    private void authenticateAs(String authenticatedSubject) {

        Instant now = Instant.now();

        Jwt jwt = Jwt.withTokenValue("p6-test-token")

                .header("alg", "RS256")

                .issuer(issuer)

                .subject(authenticatedSubject)

                .issuedAt(now.minusSeconds(1))

                .expiresAt(now.plusSeconds(600))

                .claim(
                        "aud",
                        List.of("commercial-banking-api")
                )

                .claim(
                        "amr",
                        List.of("pwd", "otp")
                )

                .build();

        var authentication =
                new JwtAuthenticationToken(
                        jwt,
                        List.of()
                );

        var context =
                SecurityContextHolder.createEmptyContext();

        context.setAuthentication(authentication);

        SecurityContextHolder.setContext(context);
    }

    // -------------------------------------------------
    // Test fixture cleanup
    // -------------------------------------------------

    @AfterEach
    void removeFixtures() {

        SecurityContextHolder.clearContext();

        if (!seeded) {

            return;
        }

        // Never remove fixtures while a concurrent
        // test transaction may still be running.
        assertTrue(
                cleanupSafe,
                "Concurrent test workers have not terminated"
        );

        verifyConnection(owner, "banking_owner");

        ownerTransaction.executeWithoutResult(status -> {

            // Verify ownership of this exact synthetic
            // bank before removing its dependent records.
            Integer fixtureCount = owner.queryForObject(
                    """
                    SELECT COUNT(*)
                    FROM public.bank
                    WHERE id = ?
                      AND created_by = ?
                    """,
                    Integer.class,
                    bankId,
                    FIXTURE_ACTOR
            );

            assertEquals(1, fixtureCount);

            // Test-only cleanup of committed records.
            // Never expose these deletes through
            // production repositories or runtime roles.

            owner.update(
                    """
                    DELETE FROM public.command_receipt
                    WHERE bank_id = ?
                      AND actor_ref = ?
                      AND route = ?
                    """,
                    bankId,
                    actorRef(),
                    ROUTE
            );

            owner.update(
                    """
                    DELETE FROM public.audit_log
                    WHERE bank_id = ?
                      AND actor_ref = ?
                            AND action IN (
                            'BANK_SERVICE.CREATE',
                            'BANK_SERVICE.UPDATE',
                            'BANK_SERVICE.RETIRE'
                            )                    """,
                    bankId,
                    actorRef()
            );

            // Remove only permission mappings belonging to services
// created by the current synthetic bank administrator.
            owner.update(
                    """
                    DELETE FROM public.service_permission
                    WHERE bank_id = ?
                      AND service_id IN (
                          SELECT id
                          FROM public.bank_service
                          WHERE bank_id = ?
                            AND created_by = ?
                      )
                    """,
                    bankId,
                    bankId,
                    actorRef()
            );
            owner.update(
                    """
                    DELETE FROM public.bank_service
                    WHERE bank_id = ?
                      AND created_by = ?
                    """,
                    bankId,
                    actorRef()
            );

            owner.update(
                    """
                    DELETE FROM public.bank_admin
                    WHERE id = ?
                      AND bank_id = ?
                      AND subject_ref = ?
                    """,
                    adminId,
                    bankId,
                    subject
            );

            owner.update(
                    """
                    DELETE FROM public.bank
                    WHERE id = ?
                      AND created_by = ?
                    """,
                    bankId,
                    FIXTURE_ACTOR
            );
        });

        seeded = false;
    }

    // -------------------------------------------------
    // Integration test cases
    // -------------------------------------------------

    /**
     * A committed creation must be recoverable using
     * the same authenticated actor, key and body.
     *
     * The retry must not create duplicate database
     * records or another successful audit event.
     */
    @Test
    void shouldCreateOnceAndReplayCommittedResult() {

        BankServiceCreateCommand command = command();

        var first = create(command, KEY);

        assertNotNull(first.id());

        assertEquals(
                BankServiceStatus.ACTIVE,
                first.status()
        );

        assertEquals(1L, first.version());

        // The first transaction has already committed.
        assertCounts(1, 2, 1, 1);

        var replay = create(command, KEY);

        assertEquals(first, replay);

        assertCounts(1, 2, 1, 1);

        // Verify actual persisted command receipt
        // scope, key digest and original result.
        Integer matchingReceipts = runtime.queryForObject(
                """
                SELECT COUNT(*)
                FROM public.command_receipt
                WHERE bank_id = ?
                  AND company_id IS NULL
                  AND actor_ref = ?
                  AND route = ?
                  AND key_digest = ?
                  AND body_digest = ?
                  AND result_ref = ?
                  AND response_status = 201
                """,
                Integer.class,
                bankId,
                actorRef(),
                ROUTE,
                CommandDigests.keyDigest(KEY),
                command.bodyDigest(),
                first.id().toString()
        );

        assertEquals(1, matchingReceipts);
    }

    /**
     * The same scoped key cannot be reused for
     * different business inputs.
     */
    @Test
    void shouldRejectChangedBodyWithSameKey() {

        create(command(), KEY);

        var changedCommand =
                new BankServiceCreateCommand(
                        BankServiceCode.STATEMENTS,
                        "Different Statements Service",
                        BankServiceScope.ACCOUNT,
                        List.of(
                                "STATEMENTS.VIEW",
                                "STATEMENTS.DOWNLOAD"
                        ),
                        "Approved service configuration"
                );

        assertThrows(
                IdempotencyConflictException.class,
                () -> create(changedCommand, KEY)
        );

        assertCounts(1, 2, 1, 1);
    }

    /**
     * A different idempotency key does not permit
     * duplicate creation of a bank-owned service code.
     */
    @Test
    void shouldRejectDuplicateServiceWithDifferentKey() {

        create(command(), KEY);

        assertThrows(
                DuplicateBankServiceException.class,
                () -> create(
                        command(),
                        "p6-different-key"
                )
        );

        assertCounts(1, 2, 1, 1);
    }

    /**
     * Verify the proposed historical replay behavior.
     *
     * The original receipt result must not overwrite
     * or reactivate a subsequently retired service.
     */
    @Test
    void shouldReplayOriginalResultAfterRetirement() {

        var first = create(command(), KEY);

        var transaction =
                new TransactionTemplate(transactionManager);

        // Simulate a subsequent persisted retirement.
        // The full maintenance use case and its audit
        // will be implemented separately in P6.5.7.
        transaction.executeWithoutResult(status -> {

            var persisted = services
                    .lockByIdAndBankId(
                            first.id(),
                            bankId
                    )
                    .orElseThrow();

            persisted.retire(
                    persisted.getUpdatedAt().plusSeconds(1)
            );

            services.saveAndFlush(persisted);
        });

        var replay = create(command(), KEY);

        // The retained creation response remains unchanged.
        assertEquals(first, replay);

        assertEquals(
                BankServiceStatus.ACTIVE,
                replay.status()
        );

        // Current database state must remain retired.
        String currentStatus = runtime.queryForObject(
                """
                SELECT status
                FROM public.bank_service
                WHERE id = ?
                  AND bank_id = ?
                """,
                String.class,
                first.id(),
                bankId
        );

        Long currentEpoch = runtime.queryForObject(
                """
                SELECT epoch
                FROM public.bank_service
                WHERE id = ?
                  AND bank_id = ?
                """,
                Long.class,
                first.id(),
                bankId
        );

        assertEquals("RETIRED", currentStatus);

        assertEquals(2L, currentEpoch);

        assertCounts(1, 2, 1, 1);
    }

    /**
     * A retained successful receipt cannot bypass
     * current administrator authorization.
     */
    @Test
    void shouldRejectReplayAfterAdministratorDisabled() {

        create(command(), KEY);

        // Modify only the synthetic local administrator.
        ownerTransaction.executeWithoutResult(status -> {

            int updated = owner.update(
                    """
                    UPDATE public.bank_admin
                    SET status = 'DISABLED',
                        updated_at = CURRENT_TIMESTAMP,
                        version = version + 1
                    WHERE id = ?
                      AND bank_id = ?
                      AND subject_ref = ?
                    """,
                    adminId,
                    bankId,
                    subject
            );

            assertEquals(1, updated);
        });

        assertThrows(
                UnauthorizedBankAdminException.class,
                () -> create(command(), KEY)
        );

        // Existing history is preserved, but no previous
        // success response is returned to the caller.
        assertCounts(1, 2, 1, 1);
    }

    /**
     * A receipt persistence failure must roll back
     * service creation, permission mappings and success audit.
     *
     * Configure failure injection on the underlying Mockito
     * spy rather than the Spring transactional proxy.
     */
    @Test
    void shouldRollbackEverythingWhenReceiptInsertionFails() {

        var failure =
                new DataAccessResourceFailureException(
                        "Simulated receipt insertion failure"
                );

        // Unwrap the Spring AOP proxy to obtain
        // the underlying repository spy.
        //
        // Otherwise, Mockito setup itself may invoke
        // the MANDATORY transaction interceptor.
        CommandReceiptRepository repositorySpy =
                AopTestUtils.getUltimateTargetObject(
                        receiptRepository
                );

        // Verify that we are configuring an actual spy,
        // not accidentally invoking a real repository.
        assertTrue(
                mockingDetails(repositorySpy).isSpy(),
                "Expected underlying Mockito repository spy"
        );

        try {

            doAnswer(invocation -> {

                // The production creation service has already
                // opened its business transaction at this point.
                //
                // Confirm that service, permission mappings
                // and audit exist inside that transaction.
                assertCounts(1, 2, 1, 0);

                // Simulate failure at the final receipt
                // persistence boundary.
                throw failure;

            }).when(repositorySpy)
                    .insert(any(CommandReceipt.class));

            var thrown = assertThrows(
                    DataAccessResourceFailureException.class,
                    () -> create(command(), KEY)
            );

            // Ensure that the expected injected failure
            // caused the transaction rollback.
            assertSame(failure, thrown);

            // These queries execute after transaction rollback.
            // No attempted business records may survive.
            assertCounts(0, 0, 0, 0);

        } finally {

            // Remove failure injection even if an assertion fails.
            //
            // Subsequent tests must use the spy's normal
            // real repository behavior.
            reset(repositorySpy);
        }
    }
    /**
     * Two independently submitted identical commands
     * must produce the same permitted result.
     */
    @Test
    void shouldSerializeConcurrentIdenticalCommands()
            throws Exception {

        var results = runConcurrent(KEY, KEY);

        var first = results.getFirst();

        var second = results.getLast();

        assertFalse(first.duplicate());

        assertFalse(second.duplicate());

        assertNotNull(first.response());

        assertEquals(
                first.response(),
                second.response()
        );

        assertCounts(1, 2, 1, 1);
    }

    /**
     * Different command keys do not bypass
     * the database service-code uniqueness constraint.
     */
    @Test
    void shouldRejectConcurrentDuplicateServiceCreation()
            throws Exception {

        var results = runConcurrent(
                "p6-concurrent-key-a",
                "p6-concurrent-key-b"
        );

        long successful = results.stream()
                .filter(result -> result.response() != null)
                .count();

        long duplicates = results.stream()
                .filter(Attempt::duplicate)
                .count();

        assertEquals(1L, successful);

        assertEquals(1L, duplicates);

        assertCounts(1, 2, 1, 1);
    }

    // -------------------------------------------------
    // Test helpers
    // -------------------------------------------------

    private BankServiceCreateCommand command() {

        return new BankServiceCreateCommand(
                BankServiceCode.STATEMENTS,
                "Account Statements",
                BankServiceScope.ACCOUNT,
                List.of(
                        "STATEMENTS.VIEW",
                        "STATEMENTS.DOWNLOAD"
                ),
                "Approved service configuration"
        );
    }

    private BankServiceResponse create(
            BankServiceCreateCommand command,
            String key
    ) {

        return creationService.create(
                command,
                key,
                UUID.randomUUID()
        );
    }

    private String actorRef() {

        return "bank-admin:" + adminId;
    }

    /**
     * Verifies actual PostgreSQL record counts.
     *
     * All queries are scoped to the synthetic bank
     * belonging to the current test.
     */
    private void assertCounts(
            int expectedServices,
            int expectedMappings,
            int expectedAudits,
            int expectedReceipts
    ) {

        assertEquals(
                expectedServices,
                runtime.queryForObject(
                        """
                        SELECT COUNT(*)
                        FROM public.bank_service
                        WHERE bank_id = ?
                        """,
                        Integer.class,
                        bankId
                )
        );

        assertEquals(
                expectedMappings,
                runtime.queryForObject(
                        """
                        SELECT COUNT(*)
                        FROM public.service_permission
                        WHERE bank_id = ?
                        """,
                        Integer.class,
                        bankId
                )
        );

        assertEquals(
                expectedAudits,
                runtime.queryForObject(
                        """
                        SELECT COUNT(*)
                        FROM public.audit_log
                        WHERE bank_id = ?
                          AND action = 'BANK_SERVICE.CREATE'
                          AND outcome = 'SUCCESS'
                        """,
                        Integer.class,
                        bankId
                )
        );

        assertEquals(
                expectedReceipts,
                runtime.queryForObject(
                        """
                        SELECT COUNT(*)
                        FROM public.command_receipt
                        WHERE bank_id = ?
                          AND route = ?
                        """,
                        Integer.class,
                        bankId,
                        ROUTE
                )
        );
    }

    /**
     * Submits two creation requests using independent
     * worker threads and application transactions.
     */
    private List<Attempt> runConcurrent(
            String firstKey,
            String secondKey
    ) throws Exception {

        var executor =
                Executors.newFixedThreadPool(2);

        var barrier = new CyclicBarrier(2);

        cleanupSafe = false;

        try {

            var first = executor.submit(
                    creationTask(firstKey, barrier)
            );

            var second = executor.submit(
                    creationTask(secondKey, barrier)
            );

            return List.of(
                    first.get(30, TimeUnit.SECONDS),
                    second.get(30, TimeUnit.SECONDS)
            );

        } finally {

            executor.shutdownNow();

            cleanupSafe = executor.awaitTermination(
                    30,
                    TimeUnit.SECONDS
            );

            assertTrue(
                    cleanupSafe,
                    "Concurrent creation workers did not terminate"
            );
        }
    }

    /**
     * Spring Security context is thread-local.
     *
     * Each simulated request must establish its
     * own authenticated identity.
     */
    private Callable<Attempt> creationTask(
            String key,
            CyclicBarrier barrier
    ) {

        return () -> {

            authenticate();

            try {

                // Both requests reach the starting point
                // before either calls the application service.
                barrier.await(10, TimeUnit.SECONDS);

                try {

                    return new Attempt(
                            create(command(), key),
                            false
                    );

                } catch (DuplicateBankServiceException exception) {

                    return new Attempt(null, true);
                }

            } finally {

                SecurityContextHolder.clearContext();
            }
        };
    }

    /**
     * Executes a maintenance request in an independent
     * thread with its own authenticated security context.
     */
    private Callable<MaintenanceAttempt> maintenanceTask(
            UUID serviceId,
            BankServiceMaintenanceCommand command,
            CyclicBarrier barrier
    ) {

        return () -> {

            authenticate();

            try {

                barrier.await(10, TimeUnit.SECONDS);

                try {

                    var response = maintenanceService.maintain(
                            serviceId,
                            command,
                            1L,
                            UUID.randomUUID()
                    );

                    return new MaintenanceAttempt(
                            response,
                            false
                    );

                } catch (OptimisticLockException exception) {

                    return new MaintenanceAttempt(
                            null,
                            true
                    );
                }

            } finally {

                SecurityContextHolder.clearContext();
            }
        };
    }

    private record Attempt(
            BankServiceResponse response,
            boolean duplicate
    ) {
    }
    /**
     * Outcome of one concurrent maintenance request.
     */
    private record MaintenanceAttempt(
            BankServiceResponse response,
            boolean stale
    ) {
    }

    private void verifyConnection(
            JdbcTemplate jdbc,
            String expectedUser
    ) {

        assertEquals(
                "banking_test",
                jdbc.queryForObject(
                        "SELECT current_database()",
                        String.class
                )
        );

        assertEquals(
                expectedUser,
                jdbc.queryForObject(
                        "SELECT current_user",
                        String.class
                )
        );
    }
    /**
     * Valid metadata maintenance command.
     */
    private BankServiceMaintenanceCommand renameCommand() {

        return new BankServiceMaintenanceCommand(
                "Monthly Statements",
                null,
                "Approved service name correction"
        );
    }

    /**
     * Valid service retirement command.
     */
    private BankServiceMaintenanceCommand retireCommand() {

        return new BankServiceMaintenanceCommand(
                null,
                BankServiceStatus.RETIRED,
                "Approved service retirement"
        );
    }
    /**
     * Verifies committed or transaction-visible PostgreSQL
     * service state independently of the returned DTO.
     */
    private void assertServiceState(
            UUID serviceId,
            String displayName,
            String status,
            long version,
            long epoch
    ) {

        Integer matchingServices = runtime.queryForObject(
                """
                SELECT COUNT(*)
                FROM public.bank_service
                WHERE id = ?
                  AND bank_id = ?
                  AND display_name = ?
                  AND status = ?
                  AND version = ?
                  AND epoch = ?
                  AND service_code = 'STATEMENTS'
                  AND scope = 'ACCOUNT'
                """,
                Integer.class,
                serviceId,
                bankId,
                displayName,
                status,
                version,
                epoch
        );

        assertEquals(
                1,
                matchingServices,
                "Unexpected persisted service state"
        );
    }
    /**
     * Counts successful maintenance audits separately
     * from the original service creation audit.
     */
    private void assertMaintenanceAuditCount(
            UUID serviceId,
            int expectedCount
    ) {

        Integer actualCount = runtime.queryForObject(
                """
                SELECT COUNT(*)
                FROM public.audit_log
                WHERE bank_id = ?
                  AND target_type = 'BANK_SERVICE'
                  AND target_ref = ?
                  AND outcome = 'SUCCESS'
                  AND action IN (
                      'BANK_SERVICE.UPDATE',
                      'BANK_SERVICE.RETIRE'
                  )
                """,
                Integer.class,
                bankId,
                serviceId.toString()
        );

        assertEquals(expectedCount, actualCount);
    }
    /**
     * Verifies the exact before/after JSONB snapshots
     * written by the actual maintenance application service.
     */
    private void assertMaintenanceEvidence(
            UUID serviceId,
            UUID correlationId,
            String action,
            String reason,
            ServiceState before,
            ServiceState after
    ) {

        Integer matchingAudits = runtime.queryForObject(
                """
                SELECT COUNT(*)
                FROM public.audit_log
                WHERE bank_id = ?
                  AND company_id IS NULL
                  AND actor_ref = ?
                  AND correlation_id = ?
                  AND target_type = 'BANK_SERVICE'
                  AND target_ref = ?
                  AND action = ?
                  AND outcome = 'SUCCESS'
                  AND reason = ?
                  AND before_state = jsonb_build_object(
                      'displayName', CAST(? AS text),
                      'status', CAST(? AS text),
                      'version', CAST(? AS bigint),
                      'epoch', CAST(? AS bigint)
                  )
                  AND after_state = jsonb_build_object(
                      'displayName', CAST(? AS text),
                      'status', CAST(? AS text),
                      'version', CAST(? AS bigint),
                      'epoch', CAST(? AS bigint)
                  )
                """,
                Integer.class,
                bankId,
                actorRef(),
                correlationId,
                serviceId.toString(),
                action,
                reason,

                before.displayName(),
                before.status(),
                before.version(),
                before.epoch(),

                after.displayName(),
                after.status(),
                after.version(),
                after.epoch()
        );

        assertEquals(
                1,
                matchingAudits,
                "Expected exactly one matching maintenance audit"
        );
    }
    /**
     * Metadata maintenance must advance the version
     * without invalidating the service review epoch.
     */
    @Test
    void shouldCommitServiceRename() {

        // Create and commit the initial service using
        // the actual production creation application service.
        var created = create(command(), KEY);

        UUID correlationId = UUID.randomUUID();

        var command = renameCommand();

        // Execute an independent maintenance transaction.
        var updated = maintenanceService.maintain(
                created.id(),
                command,
                1L,
                correlationId
        );

        assertEquals(created.id(), updated.id());

        assertEquals(
                "Monthly Statements",
                updated.displayName()
        );

        assertEquals(
                BankServiceStatus.ACTIVE,
                updated.status()
        );

        assertEquals(2L, updated.version());

        assertEquals(
                created.permissions(),
                updated.permissions()
        );

        // Query actual committed PostgreSQL state.
        assertServiceState(
                created.id(),
                "Monthly Statements",
                "ACTIVE",
                2L,
                1L
        );

        assertMaintenanceEvidence(
                created.id(),
                correlationId,
                "BANK_SERVICE.UPDATE",
                command.reason(),
                new ServiceState(
                        "Account Statements",
                        "ACTIVE",
                        1L,
                        1L
                ),
                new ServiceState(
                        "Monthly Statements",
                        "ACTIVE",
                        2L,
                        1L
                )
        );

        assertMaintenanceAuditCount(created.id(), 1);

        // Maintenance must not duplicate the original
        // creation receipt or permission mappings.
        assertCounts(1, 2, 1, 1);
    }
    /**
     * Retirement must advance the version and epoch
     * while preserving the original service identity
     * and permission mapping history.
     */
    @Test
    void shouldCommitServiceRetirement() {

        var created = create(command(), KEY);

        UUID correlationId = UUID.randomUUID();

        var command = retireCommand();

        var retired = maintenanceService.maintain(
                created.id(),
                command,
                1L,
                correlationId
        );

        assertEquals(created.id(), retired.id());

        assertEquals(
                BankServiceStatus.RETIRED,
                retired.status()
        );

        assertEquals(2L, retired.version());

        assertEquals(
                created.permissions(),
                retired.permissions()
        );

        assertServiceState(
                created.id(),
                "Account Statements",
                "RETIRED",
                2L,
                2L
        );

        assertMaintenanceEvidence(
                created.id(),
                correlationId,
                "BANK_SERVICE.RETIRE",
                command.reason(),
                new ServiceState(
                        "Account Statements",
                        "ACTIVE",
                        1L,
                        1L
                ),
                new ServiceState(
                        "Account Statements",
                        "RETIRED",
                        2L,
                        2L
                )
        );

        assertMaintenanceAuditCount(created.id(), 1);

        // Retirement must preserve historical mappings.
        assertCounts(1, 2, 1, 1);
    }
    /**
     * Multiple maintenance fields in one command
     * represent one persisted business mutation.
     */
    @Test
    void shouldCommitCombinedRenameAndRetirement() {

        var created = create(command(), KEY);

        UUID correlationId = UUID.randomUUID();

        var command = new BankServiceMaintenanceCommand(
                "Legacy Statements",
                BankServiceStatus.RETIRED,
                "Approved final service maintenance"
        );

        var updated = maintenanceService.maintain(
                created.id(),
                command,
                1L,
                correlationId
        );

        assertEquals(
                "Legacy Statements",
                updated.displayName()
        );

        assertEquals(
                BankServiceStatus.RETIRED,
                updated.status()
        );

        // Both changes must advance the version only once.
        assertEquals(2L, updated.version());

        assertServiceState(
                created.id(),
                "Legacy Statements",
                "RETIRED",
                2L,
                2L
        );

        assertMaintenanceEvidence(
                created.id(),
                correlationId,
                "BANK_SERVICE.RETIRE",
                command.reason(),
                new ServiceState(
                        "Account Statements",
                        "ACTIVE",
                        1L,
                        1L
                ),
                new ServiceState(
                        "Legacy Statements",
                        "RETIRED",
                        2L,
                        2L
                )
        );

        assertMaintenanceAuditCount(created.id(), 1);

        assertCounts(1, 2, 1, 1);
    }
    /**
     * Stale and unchanged maintenance requests must
     * not create another mutation or success audit.
     */
    @Test
    void shouldRejectStaleAndUnchangedMaintenance() {

        var created = create(command(), KEY);

        // Commit the first valid rename.
        maintenanceService.maintain(
                created.id(),
                renameCommand(),
                1L,
                UUID.randomUUID()
        );

        // Version 1 is no longer current.
        assertThrows(
                OptimisticLockException.class,
                () -> maintenanceService.maintain(
                        created.id(),
                        retireCommand(),
                        1L,
                        UUID.randomUUID()
                )
        );

        var unchanged = new BankServiceMaintenanceCommand(
                "Monthly Statements",
                BankServiceStatus.ACTIVE,
                "Unchanged maintenance verification"
        );

        // Even with the current version, no-op maintenance
        // must not produce another successful mutation.
        assertThrows(
                IllegalArgumentException.class,
                () -> maintenanceService.maintain(
                        created.id(),
                        unchanged,
                        2L,
                        UUID.randomUUID()
                )
        );

        assertServiceState(
                created.id(),
                "Monthly Statements",
                "ACTIVE",
                2L,
                1L
        );

        assertMaintenanceAuditCount(created.id(), 1);

        assertCounts(1, 2, 1, 1);
    }
    /**
     * A retired service remains terminal.
     *
     * Neither reactivation nor metadata editing may
     * silently restore or modify its historical state.
     */
    @Test
    void shouldRejectRetiredServiceMaintenance() {

        var created = create(command(), KEY);

        maintenanceService.maintain(
                created.id(),
                retireCommand(),
                1L,
                UUID.randomUUID()
        );

        var reactivate = new BankServiceMaintenanceCommand(
                null,
                BankServiceStatus.ACTIVE,
                "Reactivation rejection verification"
        );

        assertThrows(
                BankServiceTransitionException.class,
                () -> maintenanceService.maintain(
                        created.id(),
                        reactivate,
                        2L,
                        UUID.randomUUID()
                )
        );

        assertThrows(
                BankServiceTransitionException.class,
                () -> maintenanceService.maintain(
                        created.id(),
                        renameCommand(),
                        2L,
                        UUID.randomUUID()
                )
        );

        assertServiceState(
                created.id(),
                "Account Statements",
                "RETIRED",
                2L,
                2L
        );

        // Only the original successful retirement
        // audit must remain.
        assertMaintenanceAuditCount(created.id(), 1);

        assertCounts(1, 2, 1, 1);
    }
    /**
     * An active administrator of another bank must not
     * discover or modify the original bank's service.
     *
     * Foreign and nonexistent resources must produce
     * the same application-level not-found behavior.
     */
    @Test
    void shouldRejectForeignBankAndMissingService() {

        var created = create(command(), KEY);

        UUID foreignBankId = UUID.randomUUID();

        UUID foreignAdminId = UUID.randomUUID();

        String foreignSubject =
                "p6-foreign-" + foreignAdminId;

        String foreignBankCode =
                "P6F_" + foreignBankId.toString()
                        .replace("-", "")
                        .substring(0, 16)
                        .toUpperCase(Locale.ROOT);

        // Verify the privileged fixture connection before
        // inserting any additional synthetic records.
        verifyConnection(owner, "banking_owner");

        ownerTransaction.executeWithoutResult(status -> {

            owner.update(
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
                        ?, ?, ?, ?, ?,
                        CURRENT_TIMESTAMP,
                        CURRENT_TIMESTAMP,
                        1
                    )
                    """,
                    foreignBankId,
                    foreignBankCode,
                    "P6 Foreign Synthetic Bank",
                    "support@example.invalid",
                    FIXTURE_ACTOR
            );

            owner.update(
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
                        ?, ?, ?, ?, ?,
                        'ACTIVE',
                        CURRENT_TIMESTAMP,
                        CURRENT_TIMESTAMP,
                        1
                    )
                    """,
                    foreignAdminId,
                    foreignBankId,
                    issuer,
                    foreignSubject,
                    "Foreign Synthetic Administrator"
            );
        });

        try {

            // Authenticate as an actual active local
            // administrator of the second synthetic bank.
            authenticateAs(foreignSubject);

            var foreignFailure = assertThrows(
                    BankServiceNotFoundException.class,
                    () -> maintenanceService.maintain(
                            created.id(),
                            renameCommand(),
                            1L,
                            UUID.randomUUID()
                    )
            );

            var missingFailure = assertThrows(
                    BankServiceNotFoundException.class,
                    () -> maintenanceService.maintain(
                            UUID.randomUUID(),
                            renameCommand(),
                            1L,
                            UUID.randomUUID()
                    )
            );

            // Do not reveal whether the inaccessible
            // resource exists in another bank.
            assertEquals(
                    missingFailure.getMessage(),
                    foreignFailure.getMessage()
            );

            assertServiceState(
                    created.id(),
                    "Account Statements",
                    "ACTIVE",
                    1L,
                    1L
            );

            assertMaintenanceAuditCount(created.id(), 0);

            assertCounts(1, 2, 1, 1);

            Integer foreignSuccessAudits = runtime.queryForObject(
                    """
                    SELECT COUNT(*)
                    FROM public.audit_log
                    WHERE bank_id = ?
                      AND outcome = 'SUCCESS'
                      AND target_type = 'BANK_SERVICE'
                    """,
                    Integer.class,
                    foreignBankId
            );

            assertEquals(0, foreignSuccessAudits);

        } finally {

            // Restore the original test authentication.
            authenticate();

            // Cleanup only the second synthetic bank
            // and administrator created by this test.
            verifyConnection(owner, "banking_owner");

            ownerTransaction.executeWithoutResult(status -> {

                int removedAdmin = owner.update(
                        """
                        DELETE FROM public.bank_admin
                        WHERE id = ?
                          AND bank_id = ?
                          AND subject_ref = ?
                        """,
                        foreignAdminId,
                        foreignBankId,
                        foreignSubject
                );

                assertEquals(1, removedAdmin);

                int removedBank = owner.update(
                        """
                        DELETE FROM public.bank
                        WHERE id = ?
                          AND created_by = ?
                        """,
                        foreignBankId,
                        FIXTURE_ACTOR
                );

                assertEquals(1, removedBank);
            });
        }
    }
    /**
     * Verifies that service maintenance and successful
     * audit evidence are one atomic business operation.
     *
     * The injected failure occurs after the real audit
     * INSERT but before transaction commit.
     */
    @Test
    void shouldRollbackMaintenanceWhenAuditFails() {

        var created = create(command(), KEY);

        UUID correlationId = UUID.randomUUID();

        var failure = new DataAccessResourceFailureException(
                "Simulated maintenance audit failure"
        );

        // Unwrap any Spring AOP proxy before configuring
        // Mockito, following the correction from P6.5.5B.
        AuditLogRepository auditSpy =
                AopTestUtils.getUltimateTargetObject(
                        maintenanceAuditRepository
                );

        assertTrue(
                mockingDetails(auditSpy).isSpy(),
                "Expected underlying audit repository spy"
        );

        try {

            doAnswer(invocation -> {

                // Execute the actual PostgreSQL audit INSERT.
                invocation.callRealMethod();

                // Confirm that both service retirement and
                // its audit exist inside the active transaction.
                assertServiceState(
                        created.id(),
                        "Account Statements",
                        "RETIRED",
                        2L,
                        2L
                );

                assertMaintenanceAuditCount(created.id(), 1);

                // Fail before the enclosing transaction commits.
                throw failure;

            }).when(auditSpy)
                    .insertBankServiceMaintained(
                            any(UUID.class),
                            any(BankServiceMaintainedAudit.class)
                    );

            assertThrows(
                    DataAccessResourceFailureException.class,
                    () -> maintenanceService.maintain(
                            created.id(),
                            retireCommand(),
                            1L,
                            correlationId
                    )
            );

            // These queries execute after transaction rollback.
            // Neither lifecycle nor generation changes may survive.
            assertServiceState(
                    created.id(),
                    "Account Statements",
                    "ACTIVE",
                    1L,
                    1L
            );

            assertMaintenanceAuditCount(created.id(), 0);

            assertCounts(1, 2, 1, 1);

        } finally {

            // Restore normal audit repository behavior.
            reset(auditSpy);
        }

        // Recovery must allow a safe retry using the
        // original version because the first attempt rolled back.
        var recovered = maintenanceService.maintain(
                created.id(),
                retireCommand(),
                1L,
                UUID.randomUUID()
        );

        assertEquals(
                BankServiceStatus.RETIRED,
                recovered.status()
        );

        assertEquals(2L, recovered.version());

        assertServiceState(
                created.id(),
                "Account Statements",
                "RETIRED",
                2L,
                2L
        );

        assertMaintenanceAuditCount(created.id(), 1);

        assertCounts(1, 2, 1, 1);
    }
    /**
     * Two concurrent maintenance requests using the
     * same resource version must not both succeed.
     *
     * FR-037 / BR-037 / AT-037:
     * Prevent lost updates and duplicate success audits.
     */
    @Test
    void shouldRejectConcurrentStaleMaintenance()
            throws Exception {

        var created = create(command(), KEY);

        var firstCommand =
                new BankServiceMaintenanceCommand(
                        "Monthly Statements",
                        null,
                        "First concurrent maintenance"
                );

        var secondCommand =
                new BankServiceMaintenanceCommand(
                        "Quarterly Statements",
                        null,
                        "Second concurrent maintenance"
                );

        var executor = Executors.newFixedThreadPool(2);

        var barrier = new CyclicBarrier(2);

        List<MaintenanceAttempt> results;

        cleanupSafe = false;

        try {

            // Both requests use the same original version.
            // Each worker has its own authentication context
            // and independent business transaction.
            var first = executor.submit(
                    maintenanceTask(
                            created.id(),
                            firstCommand,
                            barrier
                    )
            );

            var second = executor.submit(
                    maintenanceTask(
                            created.id(),
                            secondCommand,
                            barrier
                    )
            );

            results = List.of(
                    first.get(30, TimeUnit.SECONDS),
                    second.get(30, TimeUnit.SECONDS)
            );

        } finally {

            executor.shutdownNow();

            cleanupSafe = executor.awaitTermination(
                    30,
                    TimeUnit.SECONDS
            );

            // Prevent cleanup while database transactions
            // might still be running.
            assertTrue(
                    cleanupSafe,
                    "Maintenance workers did not terminate"
            );
        }

        long successful = results.stream()
                .filter(result -> result.response() != null)
                .count();

        long stale = results.stream()
                .filter(MaintenanceAttempt::stale)
                .count();

        // Only one request may successfully mutate the service.
        assertEquals(1L, successful);

        assertEquals(1L, stale);

        BankServiceResponse winner = results.stream()
                .map(MaintenanceAttempt::response)
                .filter(response -> response != null)
                .findFirst()
                .orElseThrow();

        assertEquals(2L, winner.version());

        // Either concurrent request may win.
        assertTrue(
                List.of(
                        "Monthly Statements",
                        "Quarterly Statements"
                ).contains(winner.displayName())
        );

        // Verify actual committed PostgreSQL state.
        // Metadata maintenance must preserve the epoch.
        assertServiceState(
                created.id(),
                winner.displayName(),
                "ACTIVE",
                2L,
                1L
        );

        // Only one successful maintenance audit may exist.
        assertMaintenanceAuditCount(created.id(), 1);

        // Original service, mappings, creation audit
        // and command receipt must remain unchanged in count.
        assertCounts(1, 2, 1, 1);
    }
}