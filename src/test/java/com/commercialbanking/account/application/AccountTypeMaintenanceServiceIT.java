package com.commercialbanking.account.application;

import com.commercialbanking.account.domain.AccountTypeStatus;
import com.commercialbanking.account.web.dto.AccountTypeUpdateRequest;
import com.commercialbanking.account.web.dto.AccountTypeResponse;

import jakarta.persistence.OptimisticLockException;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import com.commercialbanking.account.domain.AccountTypeFamily;
import com.commercialbanking.account.web.dto.AccountTypeCreateRequest;

import com.commercialbanking.audit.api.AccountTypeMaintainedAudit;
import com.commercialbanking.audit.infrastructure.persistence.AuditLogRepository;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import java.sql.SQLException;
import java.util.concurrent.*;

import static org.mockito.Mockito.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import org.springframework.test.context.ActiveProfiles;

import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * PostgreSQL integration tests for account product
 * maintenance, retirement and relationship preservation.
 *
 * Exercises the real authorization, JPA persistence
 * and transactional success audit implementations.
 *
 * Related requirements:
 * FR-002, FR-036, FR-037, FR-038 and AT-002.
 */
@SpringBootTest(
        webEnvironment =
                SpringBootTest.WebEnvironment.RANDOM_PORT
)
@ActiveProfiles("integration")
class AccountTypeMaintenanceServiceIT {

    private static final Logger log =
            LoggerFactory.getLogger(
                    AccountTypeMaintenanceServiceIT.class
            );

    private static final UUID BANK_A = UUID.fromString(
            "30000000-0000-0000-0000-000000000001"
    );

    private static final UUID ADMIN_A = UUID.fromString(
            "40000000-0000-0000-0000-000000000001"
    );

    private static final UUID PRODUCT_ID = UUID.fromString(
            "50000000-0000-0000-0000-000000000001"
    );

    private static final UUID COMPANY_ID = UUID.fromString(
            "60000000-0000-0000-0000-000000000001"
    );

    private static final UUID ACCOUNT_A = UUID.fromString(
            "70000000-0000-0000-0000-000000000001"
    );

    private static final UUID ACCOUNT_B = UUID.fromString(
            "70000000-0000-0000-0000-000000000002"
    );

    private static final UUID LINK_A = UUID.fromString(
            "80000000-0000-0000-0000-000000000001"
    );

    private static final UUID LINK_B = UUID.fromString(
            "80000000-0000-0000-0000-000000000002"
    );

    private static final String ORIGINAL_NAME =
            "Integration Maintenance Checking";

    private static final String UPDATED_NAME =
            "Integration Business Checking";

    private static final String REASON =
            "Verify account product maintenance";

    @Value("${app.identity.bank-staff.issuer-uri}")
    private String bankStaffIssuer;

    @Autowired
    private AccountTypeMaintenanceService maintenanceService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private AccountTypeCreationService creationService;

    /**
     * Wraps the real audit repository for controlled
     * database failure injection.
     */
    @MockitoSpyBean
    private AuditLogRepository auditLogRepository;

    @Autowired
    private PlatformTransactionManager transactionManager;

    /**
     * Protects non-test environments and verifies that
     * reusable synthetic fixtures have their expected state.
     */
    @BeforeEach
    void verifyEnvironment() {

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

        verifyOriginalProduct();

        List<Map<String, Object>> links =
                readExistingLinks();

        assertEquals(2, links.size());

        assertEquals(LINK_A, links.get(0).get("link_id"));
        assertEquals(LINK_B, links.get(1).get("link_id"));

        assertEquals(
                ACCOUNT_A,
                links.get(0).get("account_id")
        );

        assertEquals(
                ACCOUNT_B,
                links.get(1).get("account_id")
        );

        for (Map<String, Object> link : links) {

            assertEquals(
                    COMPANY_ID,
                    link.get("company_id")
            );

            assertEquals(
                    PRODUCT_ID,
                    link.get("account_type_id")
            );

            assertEquals("LINKED", link.get("link_status"));
            assertEquals("ACTIVE", link.get("account_status"));
        }
    }

    /**
     * Prevents authentication state from leaking
     * between independently executed tests.
     */
    @AfterEach
    void clearAuthentication() {

        SecurityContextHolder.clearContext();
    }

    /**
     * Verifies the persistence portion of AT-002:
     * product renaming preserves both existing account
     * identities, links and product references.
     */
    @Test
    void renamesProductWithoutChangingExistingLinks() {

        authenticate("it-product-admin-a");

        UUID correlationId = UUID.randomUUID();

        List<Map<String, Object>> originalLinks =
                readExistingLinks();

        transaction().executeWithoutResult(status -> {

            AccountTypeResponse response =
                    maintenanceService.maintainAccountType(
                            PRODUCT_ID,
                            new AccountTypeUpdateRequest(
                                    UPDATED_NAME,
                                    null,
                                    REASON
                            ),
                            1L,
                            correlationId
                    );

            assertEquals(PRODUCT_ID, response.id());

            assertEquals(
                    "IT_MNT_DDA",
                    response.productCode()
            );

            assertEquals(
                    UPDATED_NAME,
                    response.displayName()
            );

            assertEquals(
                    AccountTypeStatus.ACTIVE,
                    response.status()
            );

            assertEquals(2L, response.version());

            // Verify actual persisted product state,
            // rather than relying only on the response DTO.
            verifyProductState(
                    UPDATED_NAME,
                    "ACTIVE",
                    2L
            );

            // All existing relationship fields must
            // remain unchanged after product renaming.
            assertEquals(
                    originalLinks,
                    readExistingLinks()
            );

            // Joining through the preserved relationships
            // must return the updated product label.
            assertEquals(
                    List.of(UPDATED_NAME, UPDATED_NAME),
                    readLinkedProductLabels()
            );

            verifyMaintenanceAudit(
                    correlationId,
                    "ACCOUNT_TYPE.UPDATE",
                    UPDATED_NAME,
                    "ACTIVE"
            );

            // Preserve the original reusable fixtures.
            status.setRollbackOnly();
        });

        verifyOriginalProduct();

        assertEquals(originalLinks, readExistingLinks());

        assertEquals(0L, countSuccessAudits(correlationId));

        log.info(
                "Product rename, existing account links "
                        + "and before/after audit verified"
        );
    }

    /**
     * Verifies combined rename and retirement using
     * real Hibernate optimistic version management.
     */
    @Test
    void renamesAndRetiresProductWithSingleVersionIncrement() {

        authenticate("it-product-admin-a");

        UUID correlationId = UUID.randomUUID();

        List<Map<String, Object>> originalLinks =
                readExistingLinks();

        transaction().executeWithoutResult(status -> {

            AccountTypeResponse response =
                    maintenanceService.maintainAccountType(
                            PRODUCT_ID,
                            new AccountTypeUpdateRequest(
                                    UPDATED_NAME,
                                    AccountTypeStatus.RETIRED,
                                    REASON
                            ),
                            1L,
                            correlationId
                    );

            assertEquals(PRODUCT_ID, response.id());

            assertEquals(
                    AccountTypeStatus.RETIRED,
                    response.status()
            );

            // Both changes belong to one mutation
            // and must increment the version only once.
            assertEquals(2L, response.version());

            verifyProductState(
                    UPDATED_NAME,
                    "RETIRED",
                    2L
            );

            // Retirement must not delete or suspend
            // previously established account links.
            assertEquals(
                    originalLinks,
                    readExistingLinks()
            );

            verifyMaintenanceAudit(
                    correlationId,
                    "ACCOUNT_TYPE.RETIRE",
                    UPDATED_NAME,
                    "RETIRED"
            );

            status.setRollbackOnly();
        });

        verifyOriginalProduct();

        assertEquals(originalLinks, readExistingLinks());

        assertEquals(0L, countSuccessAudits(correlationId));

        log.info(
                "Combined rename and retirement "
                        + "with single version increment verified"
        );
    }

    /**
     * Verifies rejection of an outdated expected version
     * against the real persisted product.
     */
    @Test
    void rejectsStaleProductVersion() {

        authenticate("it-product-admin-a");

        UUID correlationId = UUID.randomUUID();

        // Version 2 is established by the first update.
        // A subsequent command still using version 1
        // must be rejected.
        assertThrows(
                OptimisticLockException.class,
                () -> transaction().executeWithoutResult(
                        status -> {

                            maintenanceService.maintainAccountType(
                                    PRODUCT_ID,
                                    new AccountTypeUpdateRequest(
                                            UPDATED_NAME,
                                            null,
                                            REASON
                                    ),
                                    1L,
                                    correlationId
                            );

                            verifyProductState(
                                    UPDATED_NAME,
                                    "ACTIVE",
                                    2L
                            );

                            maintenanceService.maintainAccountType(
                                    PRODUCT_ID,
                                    new AccountTypeUpdateRequest(
                                            null,
                                            AccountTypeStatus.RETIRED,
                                            REASON
                                    ),
                                    1L,
                                    UUID.randomUUID()
                            );
                        }
                )
        );

        // The test-controlled enclosing transaction
        // must roll back the earlier successful update.
        verifyOriginalProduct();

        assertEquals(0L, countSuccessAudits(correlationId));

        log.info("Stale product version rejected");
    }

    /**
     * Verifies that a legitimate administrator from
     * another bank cannot maintain Bank A's product.
     */
    @Test
    void rejectsForeignBankProductMaintenance() {

        authenticate("it-product-admin-b");

        UUID correlationId = UUID.randomUUID();

        assertThrows(
                AccountTypeNotFoundException.class,
                () -> maintenanceService.maintainAccountType(
                        PRODUCT_ID,
                        new AccountTypeUpdateRequest(
                                UPDATED_NAME,
                                null,
                                REASON
                        ),
                        1L,
                        correlationId
                )
        );

        verifyOriginalProduct();

        assertEquals(0L, countSuccessAudits(correlationId));

        log.info("Foreign-bank product maintenance rejected");
    }

    /**
     * Establishes synthetic authentication for testing
     * actual local administrator authorization.
     *
     * Cryptographic token validation is outside this
     * integration test's scope.
     */
    private void authenticate(String subject) {

        Instant now = Instant.now();

        Jwt jwt = Jwt.withTokenValue("synthetic-test-token")
                .header("alg", "RS256")
                .issuer(bankStaffIssuer)
                .subject(subject)
                .issuedAt(now)
                .expiresAt(now.plusSeconds(300))
                .claim("amr", List.of("pwd", "otp"))
                .claim(
                        "aud",
                        List.of("commercial-banking-api")
                )
                .build();

        SecurityContext context =
                SecurityContextHolder.createEmptyContext();

        context.setAuthentication(
                new JwtAuthenticationToken(
                        jwt,
                        List.of()
                )
        );

        SecurityContextHolder.setContext(context);
    }

    /**
     * Creates a writable transaction matching the
     * product maintenance transaction isolation level.
     */
    private TransactionTemplate transaction() {

        TransactionTemplate transaction =
                new TransactionTemplate(transactionManager);

        transaction.setIsolationLevel(
                TransactionDefinition.ISOLATION_READ_COMMITTED
        );

        transaction.setTimeout(30);

        return transaction;
    }

    /**
     * Reads actual account and link relationships.
     *
     * Includes identity, ownership, status, version
     * and timestamps so unintended changes are detected.
     */
    private List<Map<String, Object>> readExistingLinks() {

        return jdbcTemplate.queryForList(
                """
                SELECT
                    l.id AS link_id,
                    l.company_id,
                    l.bank_id,
                    l.status AS link_status,
                    l.version AS link_version,
                    l.ended_at,
                    l.updated_at AS link_updated_at,
                    a.id AS account_id,
                    a.account_type_id,
                    a.owner_customer_ref,
                    a.status AS account_status,
                    a.version AS account_version,
                    a.epoch AS account_epoch,
                    a.updated_at AS account_updated_at
                FROM public.company_account_link l
                JOIN public.bank_account a
                  ON a.id = l.account_id
                 AND a.bank_id = l.bank_id
                WHERE l.bank_id = ?
                  AND l.company_id = ?
                ORDER BY l.id
                """,
                BANK_A,
                COMPANY_ID
        );
    }

    /**
     * Reads current product labels through existing
     * company-account relationships.
     */
    private List<String> readLinkedProductLabels() {

        return jdbcTemplate.queryForList(
                """
                SELECT p.display_name
                FROM public.company_account_link l
                JOIN public.bank_account a
                  ON a.id = l.account_id
                 AND a.bank_id = l.bank_id
                JOIN public.account_type p
                  ON p.id = a.account_type_id
                 AND p.bank_id = a.bank_id
                WHERE l.bank_id = ?
                  AND l.company_id = ?
                ORDER BY l.id
                """,
                String.class,
                BANK_A,
                COMPANY_ID
        );
    }

    /**
     * Verifies that the initial fixture remains reusable.
     */
    private void verifyOriginalProduct() {

        verifyProductState(
                ORIGINAL_NAME,
                "ACTIVE",
                1L
        );
    }

    /**
     * Verifies persisted product metadata, immutable
     * classification and optimistic version.
     */
    private void verifyProductState(
            String displayName,
            String status,
            long version
    ) {

        assertEquals(
                1L,
                jdbcTemplate.queryForObject(
                        """
                        SELECT count(*)
                        FROM public.account_type
                        WHERE id = ?
                          AND bank_id = ?
                          AND product_code = 'IT_MNT_DDA'
                          AND family = 'DDA'
                          AND interest_bearing = false
                          AND display_name = ?
                          AND status = ?
                          AND version = ?
                        """,
                        Long.class,
                        PRODUCT_ID,
                        BANK_A,
                        displayName,
                        status,
                        version
                )
        );
    }

    /**
     * Verifies actual PostgreSQL JSONB before/after
     * audit evidence produced by the real AuditWriter.
     */
    private void verifyMaintenanceAudit(
            UUID correlationId,
            String action,
            String updatedName,
            String updatedStatus
    ) {

        assertEquals(
                1L,
                jdbcTemplate.queryForObject(
                        """
                        SELECT count(*)
                        FROM public.audit_log
                        WHERE bank_id = ?
                          AND company_id IS NULL
                          AND actor_ref = ?
                          AND target_type = 'ACCOUNT_TYPE'
                          AND target_ref = ?
                          AND correlation_id = ?
                          AND action = ?
                          AND outcome = 'SUCCESS'
                          AND reason = ?
                          AND before_state ->> 'displayName' = ?
                          AND before_state ->> 'status' = 'ACTIVE'
                          AND before_state ->> 'version' = '1'
                          AND after_state ->> 'displayName' = ?
                          AND after_state ->> 'status' = ?
                          AND after_state ->> 'version' = '2'
                          AND jsonb_typeof(
                              before_state -> 'version'
                          ) = 'number'
                          AND jsonb_typeof(
                              after_state -> 'version'
                          ) = 'number'
                        """,
                        Long.class,
                        BANK_A,
                        "bank-admin:" + ADMIN_A,
                        PRODUCT_ID.toString(),
                        correlationId,
                        action,
                        REASON,
                        ORIGINAL_NAME,
                        updatedName,
                        updatedStatus
                )
        );

        // Exactly one success audit is allowed for
        // this synthetic maintenance command.
        assertEquals(
                1L,
                countSuccessAudits(correlationId)
        );
    }

    /**
     * Counts success audits for the synthetic request.
     */
    private long countSuccessAudits(UUID correlationId) {

        return jdbcTemplate.queryForObject(
                """
                SELECT count(*)
                FROM public.audit_log
                WHERE correlation_id = ?
                  AND outcome = 'SUCCESS'
                """,
                Long.class,
                correlationId
        );
    }
    /**
     * Verifies that a genuine PostgreSQL audit persistence
     * failure rolls back product retirement and its version.
     *
     * Also verifies that the same maintenance operation
     * can succeed after the audit store recovers.
     *
     * Related requirements: FR-038 and BR-038.
     */
    @Test
    void auditFailureRollsBackRetirementAndAllowsRetry() {

        authenticate("it-product-admin-a");

        AccountTypeResponse original = createFreshProduct();

        UUID failedCorrelationId = UUID.randomUUID();

        AccountTypeUpdateRequest request =
                new AccountTypeUpdateRequest(
                        null,
                        AccountTypeStatus.RETIRED,
                        REASON
                );

        doAnswer(invocation -> {

            UUID auditId = invocation.getArgument(0);

            AccountTypeMaintainedAudit event =
                    invocation.getArgument(1);

            assertEquals(original.id(), event.productId());

            assertEquals(
                    failedCorrelationId,
                    event.correlationId()
            );

            // Confirm that Hibernate has already flushed
            // retirement and incremented the product version.
            verifyFreshProductState(
                    original.id(),
                    original.displayName(),
                    "RETIRED",
                    2L
            );

            // Execute the actual PostgreSQL audit insertion.
            invocation.callRealMethod();

            assertEquals(
                    1L,
                    countSuccessAudits(failedCorrelationId)
            );

            // Force a genuine PostgreSQL primary-key violation
            // inside the existing business transaction.
            jdbcTemplate.update(
                    """
                    INSERT INTO public.audit_log
                    SELECT *
                    FROM public.audit_log
                    WHERE id = ?
                    """,
                    auditId
            );

            return null;

        }).when(auditLogRepository)
                .insertProductMaintained(
                        any(UUID.class),
                        any(AccountTypeMaintainedAudit.class)
                );

        try {

            DataIntegrityViolationException failure =
                    assertThrows(
                            DataIntegrityViolationException.class,
                            () -> maintenanceService
                                    .maintainAccountType(
                                            original.id(),
                                            request,
                                            1L,
                                            failedCorrelationId
                                    )
                    );

            // Confirm an actual database uniqueness failure.
            assertEquals("23505", findSqlState(failure));

        } finally {

            // Restore normal audit persistence before testing
            // recovery using the same product.
            doCallRealMethod()
                    .when(auditLogRepository)
                    .insertProductMaintained(
                            any(UUID.class),
                            any(AccountTypeMaintainedAudit.class)
                    );
        }

        // Retirement and version increment must both
        // have been rolled back.
        verifyFreshProductState(
                original.id(),
                original.displayName(),
                "ACTIVE",
                1L
        );

        assertEquals(
                0L,
                countSuccessAudits(failedCorrelationId)
        );

        // Retry after recovery using the original version.
        // A failed transaction must not consume that version.
        UUID retryCorrelationId = UUID.randomUUID();

        AccountTypeResponse recovered =
                maintenanceService.maintainAccountType(
                        original.id(),
                        request,
                        1L,
                        retryCorrelationId
                );

        assertEquals(original.id(), recovered.id());

        assertEquals(
                AccountTypeStatus.RETIRED,
                recovered.status()
        );

        assertEquals(2L, recovered.version());

        verifyFreshProductState(
                original.id(),
                original.displayName(),
                "RETIRED",
                2L
        );

        verifyCommittedMaintenanceAudit(
                original,
                retryCorrelationId,
                "ACCOUNT_TYPE.RETIRE",
                original.displayName(),
                "RETIRED"
        );

        log.info(
                "Maintenance audit failure rollback "
                        + "and successful recovery verified"
        );
    }
    /**
     * Verifies that two competing maintenance transactions
     * using the same resource version cannot both succeed.
     *
     * Transaction A renames the product while transaction B
     * attempts retirement using the original version.
     *
     * Related requirements: FR-037, BR-037 and NFR-008.
     */
    @Test
    void concurrentMaintenanceAllowsOnlyOneWinner()
            throws Exception {

        authenticate("it-product-admin-a");

        AccountTypeResponse original = createFreshProduct();

        String updatedName =
                original.displayName() + " Renamed";

        UUID winnerCorrelationId = UUID.randomUUID();

        UUID loserCorrelationId = UUID.randomUUID();

        AccountTypeUpdateRequest renameRequest =
                new AccountTypeUpdateRequest(
                        updatedName,
                        null,
                        REASON
                );

        AccountTypeUpdateRequest retirementRequest =
                new AccountTypeUpdateRequest(
                        null,
                        AccountTypeStatus.RETIRED,
                        REASON
                );

        CountDownLatch firstMutationReady =
                new CountDownLatch(1);

        CountDownLatch allowFirstCommit =
                new CountDownLatch(1);

        CompletableFuture<Integer> firstBackendPid =
                new CompletableFuture<>();

        CompletableFuture<Integer> secondBackendPid =
                new CompletableFuture<>();

        ExecutorService executor =
                Executors.newFixedThreadPool(2);

        try {

            // Transaction A updates the product and writes
            // its audit but waits before committing.
            Future<AccountTypeResponse> first =
                    executor.submit(() ->
                            executeConcurrentMaintenance(
                                    original.id(),
                                    renameRequest,
                                    winnerCorrelationId,
                                    firstBackendPid,
                                    firstMutationReady,
                                    allowFirstCommit
                            )
                    );

            assertTrue(
                    firstMutationReady.await(
                            10,
                            TimeUnit.SECONDS
                    ),
                    "First mutation did not reach synchronization point"
            );

            // Transaction B attempts maintenance while
            // transaction A still holds the product row lock.
            Future<AccountTypeResponse> second =
                    executor.submit(() ->
                            executeConcurrentMaintenance(
                                    original.id(),
                                    retirementRequest,
                                    loserCorrelationId,
                                    secondBackendPid,
                                    null,
                                    null
                            )
                    );

            int firstPid = firstBackendPid.get(
                    5,
                    TimeUnit.SECONDS
            );

            int secondPid = secondBackendPid.get(
                    5,
                    TimeUnit.SECONDS
            );

            assertNotEquals(firstPid, secondPid);

            // Establish actual database contention before
            // releasing the first transaction.
            assertTrue(
                    waitsForTransaction(secondPid, firstPid),
                    "Competing product update did not wait"
            );

            log.info(
                    "Concurrent product update contention verified"
            );

            allowFirstCommit.countDown();

            AccountTypeResponse winner =
                    first.get(
                            15,
                            TimeUnit.SECONDS
                    );

            assertEquals(original.id(), winner.id());
            assertEquals(updatedName, winner.displayName());
            assertEquals(2L, winner.version());

            assertEquals(
                    AccountTypeStatus.ACTIVE,
                    winner.status()
            );

            // The losing transaction must fail rather than
            // silently overwrite the winning mutation.
            ExecutionException failure =
                    assertThrows(
                            ExecutionException.class,
                            () -> second.get(
                                    15,
                                    TimeUnit.SECONDS
                            )
                    );

            Throwable cause = failure.getCause();

            assertTrue(
                    cause instanceof OptimisticLockingFailureException
                            || cause instanceof OptimisticLockException,
                    "Expected an optimistic-lock conflict, received: "
                            + cause.getClass().getSimpleName()
            );

            // Verify committed state using a separate
            // database operation after both workers finish.
            verifyFreshProductState(
                    original.id(),
                    updatedName,
                    "ACTIVE",
                    2L
            );

            verifyCommittedMaintenanceAudit(
                    original,
                    winnerCorrelationId,
                    "ACCOUNT_TYPE.UPDATE",
                    updatedName,
                    "ACTIVE"
            );

            assertEquals(
                    0L,
                    countSuccessAudits(loserCorrelationId)
            );

            // Only one successful maintenance event may
            // exist for this freshly created product.
            assertEquals(
                    1L,
                    jdbcTemplate.queryForObject(
                            """
                            SELECT count(*)
                            FROM public.audit_log
                            WHERE bank_id = ?
                              AND target_type = 'ACCOUNT_TYPE'
                              AND target_ref = ?
                              AND outcome = 'SUCCESS'
                              AND action IN (
                                  'ACCOUNT_TYPE.UPDATE',
                                  'ACCOUNT_TYPE.RETIRE'
                              )
                            """,
                            Long.class,
                            BANK_A,
                            original.id().toString()
                    )
            );

            log.info(
                    "One-winner concurrent maintenance "
                            + "and audit integrity verified"
            );

        } finally {

            // Release the waiting worker even when a test
            // assertion fails.
            allowFirstCommit.countDown();

            executor.shutdownNow();

            assertTrue(
                    executor.awaitTermination(
                            30,
                            TimeUnit.SECONDS
                    ),
                    "Concurrent test workers did not terminate"
            );
        }
    }
    /**
     * Creates a committed synthetic product for tests
     * requiring independent database transactions.
     *
     * Does not alter the reusable account-link fixtures.
     */
    private AccountTypeResponse createFreshProduct() {

        String suffix = UUID.randomUUID()
                .toString()
                .replace("-", "")
                .substring(0, 16);

        AccountTypeCreateRequest request =
                new AccountTypeCreateRequest(
                        "IT_MNT_" + suffix,
                        AccountTypeFamily.DDA,
                        "Maintenance Test " + suffix,
                        false,
                        REASON
                );

        // Use the actual application creation service,
        // including its authorization, audit and receipt.
        AccountTypeResponse response =
                creationService.createAccountType(
                        request,
                        UUID.randomUUID().toString(),
                        UUID.randomUUID()
                );

        assertEquals(1L, response.version());

        verifyFreshProductState(
                response.id(),
                response.displayName(),
                "ACTIVE",
                1L
        );

        return response;
    }
    /**
     * Runs product maintenance using an independent
     * database transaction and authentication context.
     *
     * Both competing commands deliberately use version 1.
     */
    private AccountTypeResponse executeConcurrentMaintenance(
            UUID productId,
            AccountTypeUpdateRequest request,
            UUID correlationId,
            CompletableFuture<Integer> backendPid,
            CountDownLatch mutationReady,
            CountDownLatch allowCommit
    ) {

        try {

            // SecurityContextHolder is thread-local.
            // Each worker requires its own authentication.
            authenticate("it-product-admin-a");

            return transaction().execute(status -> {

                // Bound database waiting time during testing.
                jdbcTemplate.execute(
                        "SET LOCAL lock_timeout = '20s'"
                );

                jdbcTemplate.execute(
                        "SET LOCAL statement_timeout = '25s'"
                );

                backendPid.complete(
                        jdbcTemplate.queryForObject(
                                "SELECT pg_backend_pid()",
                                Integer.class
                        )
                );

                AccountTypeResponse response =
                        maintenanceService.maintainAccountType(
                                productId,
                                request,
                                1L,
                                correlationId
                        );

                if (mutationReady != null) {

                    // The product and audit have been written,
                    // but the transaction has not committed.
                    mutationReady.countDown();

                    awaitCommitPermission(allowCommit);
                }

                return response;
            });

        } finally {

            SecurityContextHolder.clearContext();
        }
    }
    /**
     * Checks whether PostgreSQL identifies the first
     * transaction as blocking the competing transaction.
     */
    private boolean waitsForTransaction(
            int waitingPid,
            int blockingPid
    ) throws InterruptedException {

        long deadline = System.nanoTime()
                + TimeUnit.SECONDS.toNanos(5);

        while (System.nanoTime() < deadline) {

            Boolean blocked = jdbcTemplate.queryForObject(
                    """
                    SELECT ? = ANY(pg_blocking_pids(?))
                    """,
                    Boolean.class,
                    blockingPid,
                    waitingPid
            );

            if (Boolean.TRUE.equals(blocked)) {

                return true;
            }

            Thread.sleep(25);
        }

        return false;
    }
    /**
     * Prevents indefinite waiting at the test-controlled
     * transaction commit boundary.
     */
    private void awaitCommitPermission(
            CountDownLatch latch
    ) {

        try {

            if (!latch.await(
                    15,
                    TimeUnit.SECONDS
            )) {

                throw new IllegalStateException(
                        "Transaction synchronization timed out"
                );
            }

        } catch (InterruptedException exception) {

            Thread.currentThread().interrupt();

            throw new IllegalStateException(
                    "Transaction execution interrupted",
                    exception
            );
        }
    }
    /**
     * Verifies actual database state for a synthetic product
     * without relying on a potentially cached JPA entity.
     */
    private void verifyFreshProductState(
            UUID productId,
            String displayName,
            String status,
            long version
    ) {

        assertEquals(
                1L,
                jdbcTemplate.queryForObject(
                        """
                        SELECT count(*)
                        FROM public.account_type
                        WHERE id = ?
                          AND bank_id = ?
                          AND display_name = ?
                          AND status = ?
                          AND version = ?
                        """,
                        Long.class,
                        productId,
                        BANK_A,
                        displayName,
                        status,
                        version
                )
        );
    }
    /**
     * Verifies the committed maintenance audit for a fresh
     * product, including the original and resulting versions.
     */
    private void verifyCommittedMaintenanceAudit(
            AccountTypeResponse original,
            UUID correlationId,
            String action,
            String updatedName,
            String updatedStatus
    ) {

        assertEquals(
                1L,
                jdbcTemplate.queryForObject(
                        """
                        SELECT count(*)
                        FROM public.audit_log
                        WHERE bank_id = ?
                          AND company_id IS NULL
                          AND actor_ref = ?
                          AND target_type = 'ACCOUNT_TYPE'
                          AND target_ref = ?
                          AND correlation_id = ?
                          AND action = ?
                          AND reason = ?
                          AND outcome = 'SUCCESS'
                          AND before_state ->> 'displayName' = ?
                          AND before_state ->> 'status' = 'ACTIVE'
                          AND before_state ->> 'version' = '1'
                          AND after_state ->> 'displayName' = ?
                          AND after_state ->> 'status' = ?
                          AND after_state ->> 'version' = '2'
                        """,
                        Long.class,
                        BANK_A,
                        "bank-admin:" + ADMIN_A,
                        original.id().toString(),
                        correlationId,
                        action,
                        REASON,
                        original.displayName(),
                        updatedName,
                        updatedStatus
                )
        );

        assertEquals(
                1L,
                countSuccessAudits(correlationId)
        );
    }
    /**
     * Extracts the underlying PostgreSQL SQLSTATE from
     * translated persistence exceptions.
     */
    private String findSqlState(Throwable exception) {

        Throwable current = exception;

        while (current != null) {

            if (current instanceof SQLException sqlException) {

                return sqlException.getSQLState();
            }

            current = current.getCause();
        }

        return null;
    }
}