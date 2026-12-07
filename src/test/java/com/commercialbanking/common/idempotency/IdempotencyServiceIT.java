package com.commercialbanking.common.idempotency;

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
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.SQLException;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * PostgreSQL integration tests for retry-safe command execution.
 *
 * Verifies actual transaction-level advisory locking,
 * scoped receipt persistence, authorized replay and
 * atomic rollback of business mutations.
 *
 * Uses synthetic authorization callbacks and product fixtures.
 * Does not replace production authentication and authorization tests.
 *
 * Related requirements: FR-038, FR-041 and BR-041.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT
)
@ActiveProfiles("integration")
class IdempotencyServiceIT {

    private static final Logger log =
            LoggerFactory.getLogger(IdempotencyServiceIT.class);

    private static final UUID TEST_BANK_ID =
            UUID.fromString(
                    "10000000-0000-0000-0000-000000000001"
            );

    private static final String ROUTE =
            "POST /api/v1/bank/account-types";

    @Autowired
    private IdempotencyService idempotencyService;

    @Autowired
    private CommandReceiptRepository receiptRepository;

    @Autowired
    private AuditPort auditPort;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private PlatformTransactionManager transactionManager;

    /**
     * Prevents accidental execution against the development
     * database and verifies the restricted runtime role.
     */
    @BeforeEach
    void verifyIntegrationEnvironment() {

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
     * Verifies that simultaneous identical requests execute
     * only one business mutation.
     *
     * Also verifies subsequent replay and changed-body
     * conflict handling after the original commit.
     */
    @Test
    void concurrentIdenticalCommandsCreateOnlyOneProduct()
            throws Exception {

        CommandScope scope = createScope(TEST_BANK_ID);

        String key = UUID.randomUUID().toString();

        byte[] bodyDigest = CommandDigests.bodyDigest(
                "integration-test.v1",
                "COMM_DDA"
        );

        ProductFixture firstProduct = createFixture();
        ProductFixture secondProduct = createFixture();

        CountDownLatch firstMutationCompleted =
                new CountDownLatch(1);

        CountDownLatch allowFirstCommit =
                new CountDownLatch(1);

        CompletableFuture<Integer> secondBackendPid =
                new CompletableFuture<>();

        ExecutorService executor =
                Executors.newFixedThreadPool(2);

        try {

            // Transaction A creates the product and audit,
            // then remains open while holding the command lock.
            Future<CommandResult> firstRequest =
                    executor.submit(() ->
                            transaction().execute(status -> {

                                configureTransactionTimeouts();

                                return idempotencyService.executeOnce(
                                        scope,
                                        key,
                                        bodyDigest,
                                        () -> {},
                                        result -> assertEquals(
                                                firstProduct.id().toString(),
                                                result.resultRef()
                                        ),
                                        () -> {

                                            CommandResult result =
                                                    createProductAndAudit(
                                                            firstProduct,
                                                            scope.actorRef()
                                                    );

                                            firstMutationCompleted.countDown();

                                            awaitLatch(allowFirstCommit);

                                            return result;
                                        }
                                );
                            })
                    );

            assertTrue(
                    firstMutationCompleted.await(
                            10, TimeUnit.SECONDS
                    ),
                    "First transaction did not reach mutation stage"
            );

            // Transaction B submits the same scoped key
            // and canonical body using another connection.
            Future<CommandResult> secondRequest =
                    executor.submit(() ->
                            transaction().execute(status -> {

                                configureTransactionTimeouts();

                                Integer backendPid =
                                        jdbcTemplate.queryForObject(
                                                "SELECT pg_backend_pid()",
                                                Integer.class
                                        );

                                secondBackendPid.complete(backendPid);

                                return idempotencyService.executeOnce(
                                        scope,
                                        key,
                                        bodyDigest,
                                        () -> {},
                                        result -> assertEquals(
                                                firstProduct.id().toString(),
                                                result.resultRef()
                                        ),
                                        () -> createProductAndAudit(
                                                secondProduct,
                                                scope.actorRef()
                                        )
                                );
                            })
                    );

            int backendPid = secondBackendPid.get(
                    5, TimeUnit.SECONDS
            );

            // Verify actual PostgreSQL lock contention.
            // Do not depend solely on Thread.sleep().
            assertTrue(
                    waitsForAdvisoryLock(backendPid),
                    "Second transaction did not wait for advisory lock"
            );

            log.info(
                    "Concurrent transaction waiting for command lock"
            );

            // Allow transaction A to insert its receipt
            // and commit all three records.
            allowFirstCommit.countDown();

            CommandResult firstResult =
                    firstRequest.get(15, TimeUnit.SECONDS);

            CommandResult secondResult =
                    secondRequest.get(15, TimeUnit.SECONDS);

            assertNotNull(firstResult);
            assertEquals(firstResult, secondResult);
            assertEquals(201, firstResult.responseStatus());

            assertEquals(
                    firstProduct.id().toString(),
                    firstResult.resultRef()
            );

            assertRecordCounts(firstProduct, 1L);
            assertRecordCounts(secondProduct, 0L);

            // Verify a later identical retry after commit.
            CommandResult replayResult =
                    transaction().execute(status ->
                            idempotencyService.executeOnce(
                                    scope,
                                    key,
                                    bodyDigest,
                                    () -> {},
                                    result -> assertEquals(
                                            firstResult, result
                                    ),
                                    () -> fail(
                                            "Replay must not execute mutation"
                                    )
                            )
                    );

            assertEquals(firstResult, replayResult);

            // Same scoped key with changed business input
            // must conflict without creating another product.
            byte[] changedBody = CommandDigests.bodyDigest(
                    "integration-test.v1",
                    "COMM_SAV"
            );

            assertThrows(
                    IdempotencyConflictException.class,
                    () -> transaction().execute(status ->
                            idempotencyService.executeOnce(
                                    scope,
                                    key,
                                    changedBody,
                                    () -> {},
                                    result -> fail(
                                            "Conflicting result disclosed"
                                    ),
                                    () -> fail(
                                            "Conflicting command executed"
                                    )
                            )
                    )
            );

            assertRecordCounts(firstProduct, 1L);
            assertRecordCounts(secondProduct, 0L);

            log.info(
                    "Concurrent execution, committed replay "
                            + "and changed-body conflict verified"
            );

        } finally {

            // Release the first transaction even if an
            // assertion fails, avoiding an abandoned lock.
            allowFirstCommit.countDown();

            executor.shutdownNow();

            executor.awaitTermination(
                    20, TimeUnit.SECONDS
            );
        }
    }

    /**
     * Verifies that the same idempotency key can belong to
     * two distinct authenticated actor scopes.
     *
     * Rolls back all synthetic records after verification.
     */
    @Test
    void isolatesReceiptsByActorScope() {

        CommandScope firstScope = createScope(TEST_BANK_ID);
        CommandScope secondScope = createScope(TEST_BANK_ID);

        String key = UUID.randomUUID().toString();

        byte[] bodyDigest = CommandDigests.bodyDigest(
                "integration-test.v1",
                "COMM_DDA"
        );

        byte[] keyDigest = CommandDigests.keyDigest(key);

        ProductFixture firstProduct = createFixture();
        ProductFixture secondProduct = createFixture();

        transaction().executeWithoutResult(status -> {

            configureTransactionTimeouts();

            CommandResult firstResult =
                    idempotencyService.executeOnce(
                            firstScope,
                            key,
                            bodyDigest,
                            () -> {},
                            result -> fail("Unexpected replay"),
                            () -> createProductAndAudit(
                                    firstProduct,
                                    firstScope.actorRef()
                            )
                    );

            CommandResult secondResult =
                    idempotencyService.executeOnce(
                            secondScope,
                            key,
                            bodyDigest,
                            () -> {},
                            result -> fail("Unexpected replay"),
                            () -> createProductAndAudit(
                                    secondProduct,
                                    secondScope.actorRef()
                            )
                    );

            assertNotEquals(
                    firstResult.resultRef(),
                    secondResult.resultRef()
            );

            CommandReceipt firstReceipt = receiptRepository
                    .findByScopeAndKey(firstScope, keyDigest)
                    .orElseThrow();

            CommandReceipt secondReceipt = receiptRepository
                    .findByScopeAndKey(secondScope, keyDigest)
                    .orElseThrow();

            assertEquals(
                    firstResult.resultRef(),
                    firstReceipt.getResultRef()
            );

            assertEquals(
                    secondResult.resultRef(),
                    secondReceipt.getResultRef()
            );

            assertRecordCounts(firstProduct, 1L);
            assertRecordCounts(secondProduct, 1L);

            status.setRollbackOnly();
        });

        assertRecordCounts(firstProduct, 0L);
        assertRecordCounts(secondProduct, 0L);

        log.info("Actor-scoped receipt isolation verified");
    }

    /**
     * Verifies that a real receipt persistence failure
     * rolls back the preceding product and audit writes.
     *
     * An unknown bank ID deliberately violates the
     * command_receipt foreign-key constraint.
     */
    @Test
    void receiptFailureRollsBackProductAndAudit() {

        ProductFixture product = createFixture();

        CommandScope invalidScope =
                createScope(UUID.randomUUID());

        String key = UUID.randomUUID().toString();

        byte[] bodyDigest = CommandDigests.bodyDigest(
                "integration-test.v1",
                "COMM_DDA"
        );

        DataIntegrityViolationException exception =
                assertThrows(
                        DataIntegrityViolationException.class,
                        () -> transaction().execute(status -> {

                            configureTransactionTimeouts();

                            return idempotencyService.executeOnce(
                                    invalidScope,
                                    key,
                                    bodyDigest,

                                    // Synthetic callback deliberately permits
                                    // an invalid scope for failure injection.
                                    () -> {},

                                    result -> fail("Unexpected replay"),

                                    () -> {

                                        CommandResult result =
                                                createProductAndAudit(
                                                        product,
                                                        invalidScope.actorRef()
                                                );

                                        // Confirm that both writes occurred
                                        // before the receipt insert fails.
                                        assertEquals(
                                                1L,
                                                countProducts(product.id())
                                        );

                                        assertEquals(
                                                1L,
                                                countAuditRecords(product.id())
                                        );

                                        return result;
                                    }
                            );
                        })
                );

        // SQLSTATE 23503 identifies a foreign-key violation.
        assertEquals(
                "23503",
                findSqlState(exception)
        );

        assertRecordCounts(product, 0L);

        log.info(
                "Receipt constraint failure rolled back "
                        + "product and audit records"
        );
    }

    /**
     * Verifies that retry-safe command processing requires
     * a Spring-managed business transaction.
     */
    @Test
    void rejectsExecutionWithoutTransaction() {

        CommandScope scope = createScope(TEST_BANK_ID);

        assertThrows(
                IllegalTransactionStateException.class,
                () -> idempotencyService.executeOnce(
                        scope,
                        UUID.randomUUID().toString(),
                        CommandDigests.bodyDigest(
                                "integration-test.v1",
                                "COMM_DDA"
                        ),
                        () -> {},
                        result -> fail("Unexpected replay"),
                        () -> fail("Unexpected business mutation")
                )
        );

        log.info(
                "Command execution without transaction rejected"
        );
    }

    /**
     * Creates a transaction using the isolation level
     * required by the advisory-lock replay protocol.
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
     * Bounds lock and statement execution time for tests
     * so a synchronization defect cannot wait indefinitely.
     */
    private void configureTransactionTimeouts() {

        jdbcTemplate.execute(
                "SET LOCAL lock_timeout = '20s'"
        );

        jdbcTemplate.execute(
                "SET LOCAL statement_timeout = '25s'"
        );
    }

    /**
     * Checks whether the specified PostgreSQL connection
     * is actually waiting for an advisory lock.
     */
    private boolean waitsForAdvisoryLock(int backendPid)
            throws InterruptedException {

        long deadline = System.nanoTime()
                + TimeUnit.SECONDS.toNanos(5);

        while (System.nanoTime() < deadline) {

            Boolean waiting = jdbcTemplate.queryForObject(
                    """
                    SELECT EXISTS (
                        SELECT 1
                        FROM pg_catalog.pg_locks
                        WHERE pid = ?
                          AND locktype = 'advisory'
                          AND granted = false
                    )
                    """,
                    Boolean.class,
                    backendPid
            );

            if (Boolean.TRUE.equals(waiting)) {
                return true;
            }

            Thread.sleep(25);
        }

        return false;
    }

    /**
     * Waits for test synchronization using a bounded timeout.
     */
    private void awaitLatch(CountDownLatch latch) {

        try {

            if (!latch.await(15, TimeUnit.SECONDS)) {

                throw new IllegalStateException(
                        "Test synchronization timed out"
                );
            }

        } catch (InterruptedException exception) {

            Thread.currentThread().interrupt();

            throw new IllegalStateException(
                    "Test execution interrupted",
                    exception
            );
        }
    }

    /**
     * Inserts a synthetic product and its mandatory success
     * audit using the current database transaction.
     */
    private CommandResult createProductAndAudit(
            ProductFixture product,
            String actorRef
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
                    ?, ?, ?, 'DDA', ?, false,
                    'ACTIVE', ?, now(), now(), 1
                )
                """,
                product.id(),
                TEST_BANK_ID,
                product.code(),
                product.displayName(),
                actorRef
        );

        AccountTypeCreatedAudit event =
                new AccountTypeCreatedAudit(
                        TEST_BANK_ID,
                        actorRef,
                        product.id(),
                        UUID.randomUUID(),
                        Instant.now(),
                        "Verify command transaction integrity",
                        product.code(),
                        "DDA",
                        product.displayName(),
                        false,
                        1L
                );

        // Use the real transactional audit implementation.
        auditPort.appendSuccess(event);

        return new CommandResult(
                product.id().toString(),
                201
        );
    }

    /**
     * Creates a unique synthetic administrator scope.
     */
    private CommandScope createScope(UUID bankId) {

        return new CommandScope(
                bankId,
                null,
                "bank-admin:" + UUID.randomUUID(),
                ROUTE
        );
    }

    /**
     * Creates unique product fixtures to avoid conflicts
     * with retained records from earlier test runs.
     */
    private ProductFixture createFixture() {

        UUID id = UUID.randomUUID();

        String suffix = id.toString()
                .replace("-", "")
                .substring(0, 16);

        return new ProductFixture(
                id,
                "IDEM_" + suffix,
                "Idempotency Test " + suffix
        );
    }

    /**
     * Verifies that product, audit and receipt records
     * have the same expected persistence outcome.
     */
    private void assertRecordCounts(
            ProductFixture product,
            long expected
    ) {

        assertEquals(expected, countProducts(product.id()));

        assertEquals(expected, countAuditRecords(product.id()));

        assertEquals(expected, countReceipts(product.id()));
    }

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

    private long countAuditRecords(UUID productId) {

        return jdbcTemplate.queryForObject(
                """
                SELECT count(*)
                FROM public.audit_log
                WHERE target_type = 'ACCOUNT_TYPE'
                  AND target_ref = ?
                  AND outcome = 'SUCCESS'
                """,
                Long.class,
                productId.toString()
        );
    }

    private long countReceipts(UUID productId) {

        return jdbcTemplate.queryForObject(
                """
                SELECT count(*)
                FROM public.command_receipt
                WHERE result_ref = ?
                  AND route = ?
                """,
                Long.class,
                productId.toString(),
                ROUTE
        );
    }

    /**
     * Extracts the database SQLSTATE from the translated
     * Spring/Hibernate persistence exception.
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

    /**
     * Immutable synthetic product test data.
     */
    private record ProductFixture(
            UUID id,
            String code,
            String displayName
    ) {
    }
}