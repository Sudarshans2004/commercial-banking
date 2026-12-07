package com.commercialbanking.account.application;

import com.commercialbanking.account.domain.AccountTypeFamily;
import com.commercialbanking.account.domain.AccountTypeStatus;
import com.commercialbanking.account.web.dto.AccountTypeCreateRequest;
import com.commercialbanking.account.web.dto.AccountTypeResponse;

import com.commercialbanking.bank.application.UnauthorizedBankAdminException;

import com.commercialbanking.common.idempotency.CommandDigests;
import com.commercialbanking.common.idempotency.IdempotencyConflictException;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import com.commercialbanking.audit.api.AccountTypeCreatedAudit;
import com.commercialbanking.audit.infrastructure.persistence.AuditLogRepository;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import java.sql.SQLException;
import java.util.concurrent.*;

import static org.mockito.Mockito.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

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
import java.util.Locale;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * PostgreSQL integration tests for account product creation.
 *
 * Exercises real JPA persistence, local Bank Admin authority,
 * transactional success auditing and command receipt storage.
 *
 * Uses synthetic JWT principals to isolate application-level
 * authorization from external identity-provider availability.
 *
 * Related requirements:
 * FR-002, FR-036, FR-038 and FR-041.
 */
@SpringBootTest(
        webEnvironment =
                SpringBootTest.WebEnvironment.RANDOM_PORT
)
@ActiveProfiles("integration")
class AccountTypeCreationServiceIT {

    private static final Logger log =
            LoggerFactory.getLogger(
                    AccountTypeCreationServiceIT.class
            );

    private static final UUID BANK_A = UUID.fromString(
            "30000000-0000-0000-0000-000000000001"
    );

    private static final UUID BANK_B = UUID.fromString(
            "30000000-0000-0000-0000-000000000002"
    );

    private static final UUID ADMIN_A = UUID.fromString(
            "40000000-0000-0000-0000-000000000001"
    );

    private static final UUID ADMIN_B = UUID.fromString(
            "40000000-0000-0000-0000-000000000002"
    );

    private static final UUID DISABLED_ADMIN = UUID.fromString(
            "40000000-0000-0000-0000-000000000003"
    );

    private static final String SUBJECT_A =
            "it-product-admin-a";

    private static final String SUBJECT_B =
            "it-product-admin-b";

    private static final String DISABLED_SUBJECT =
            "it-product-disabled";

    private static final String ROUTE =
            "POST /api/v1/bank/account-types";

    @Value("${app.identity.bank-staff.issuer-uri}")
    private String bankStaffIssuer;

    @Value("${app.identity.company.issuer-uri}")
    private String companyIssuer;

    @Autowired
    private AccountTypeCreationService creationService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private PlatformTransactionManager transactionManager;
    /**
     * Wraps the real audit repository so that individual tests
     * can introduce controlled database failures.
     */
    @MockitoSpyBean
    private AuditLogRepository auditLogRepository;


    /**
     * Prevents accidental execution against an incorrect
     * database or privileged application database user.
     *
     * Also verifies that all controlled fixtures are present.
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

        verifyAdminFixture(
                ADMIN_A, BANK_A, SUBJECT_A, "ACTIVE"
        );

        verifyAdminFixture(
                ADMIN_B, BANK_B, SUBJECT_B, "ACTIVE"
        );

        verifyAdminFixture(
                DISABLED_ADMIN,
                BANK_A,
                DISABLED_SUBJECT,
                "DISABLED"
        );
    }

    /**
     * Prevents thread-local authentication from leaking
     * between independently executed tests.
     */
    @AfterEach
    void clearAuthentication() {

        SecurityContextHolder.clearContext();
    }

    /**
     * Verifies real committed product creation,
     * authorized replay and changed-body conflict.
     *
     * Intentionally retains one uniquely named synthetic
     * product, audit and receipt in the integration database.
     */
    @Test
    void createsProductAndReplaysCommittedResult() {

        AccountTypeCreateRequest request = newRequest();

        String key = UUID.randomUUID().toString();

        UUID correlationId = UUID.randomUUID();

        authenticate(bankStaffIssuer, SUBJECT_A);

        // The service owns and commits its transaction.
        AccountTypeResponse original =
                creationService.createAccountType(
                        request,
                        key,
                        correlationId
                );

        assertNotNull(original.id());

        assertEquals(
                AccountTypeStatus.ACTIVE,
                original.status()
        );

        assertEquals(1L, original.version());

        assertEquals(
                request.productCode(),
                original.productCode()
        );

        assertEquals(
                request.displayName(),
                original.displayName()
        );

        verifySuccessfulWrites(
                BANK_A,
                ADMIN_A,
                original,
                key,
                correlationId
        );

        // Retry with the same key and canonical body
        // in a separate application transaction.
        UUID retryCorrelation = UUID.randomUUID();

        AccountTypeResponse replay =
                creationService.createAccountType(
                        request,
                        key,
                        retryCorrelation
                );

        assertEquals(original.id(), replay.id());
        assertEquals(original.version(), replay.version());

        // Replay must not generate another success audit.
        assertEquals(
                0L,
                countAuditByCorrelation(retryCorrelation)
        );

        AccountTypeCreateRequest changedRequest =
                new AccountTypeCreateRequest(
                        request.productCode(),
                        request.family(),
                        request.displayName() + " Changed",
                        request.interestBearing(),
                        request.reason()
                );

        assertThrows(
                IdempotencyConflictException.class,
                () -> creationService.createAccountType(
                        changedRequest,
                        key,
                        UUID.randomUUID()
                )
        );

        // Confirm that replay and conflict did not
        // introduce additional committed records.
        verifySuccessfulWrites(
                BANK_A,
                ADMIN_A,
                original,
                key,
                correlationId
        );

        log.info(
                "Committed product creation and replay verified"
        );
    }

    /**
     * Verifies that identical product codes and names are
     * permitted in different authorized bank scopes.
     *
     * Both synthetic products are rolled back after testing.
     */
    @Test
    void allowsSameProductAcrossDifferentBanks() {

        AccountTypeCreateRequest request = newRequest();

        String key = UUID.randomUUID().toString();

        transaction().executeWithoutResult(status -> {

            authenticate(bankStaffIssuer, SUBJECT_A);

            UUID correlationA = UUID.randomUUID();

            AccountTypeResponse productA =
                    creationService.createAccountType(
                            request,
                            key,
                            correlationA
                    );

            authenticate(bankStaffIssuer, SUBJECT_B);

            UUID correlationB = UUID.randomUUID();

            AccountTypeResponse productB =
                    creationService.createAccountType(
                            request,
                            key,
                            correlationB
                    );

            // Each bank must own a separate product record.
            assertNotEquals(productA.id(), productB.id());

            verifySuccessfulWrites(
                    BANK_A, ADMIN_A, productA,
                    key, correlationA
            );

            verifySuccessfulWrites(
                    BANK_B, ADMIN_B, productB,
                    key, correlationB
            );

            status.setRollbackOnly();
        });

        assertEquals(
                0L,
                countProducts(BANK_A, request.productCode())
        );

        assertEquals(
                0L,
                countProducts(BANK_B, request.productCode())
        );

        log.info("Cross-bank product isolation verified");
    }

    /**
     * Verifies that duplicate product codes cannot be
     * created within the same authenticated bank.
     */
    @Test
    void rejectsDuplicateProductCode() {

        AccountTypeCreateRequest original = newRequest();

        AccountTypeCreateRequest duplicate =
                new AccountTypeCreateRequest(
                        original.productCode(),
                        original.family(),
                        original.displayName() + " Other",
                        false,
                        original.reason()
                );

        authenticate(bankStaffIssuer, SUBJECT_A);

        assertThrows(
                DuplicateAccountTypeException.class,
                () -> transaction().executeWithoutResult(
                        status -> {

                            creationService.createAccountType(
                                    original,
                                    UUID.randomUUID().toString(),
                                    UUID.randomUUID()
                            );

                            // Different key means a new
                            // command, not an identical retry.
                            creationService.createAccountType(
                                    duplicate,
                                    UUID.randomUUID().toString(),
                                    UUID.randomUUID()
                            );
                        }
                )
        );

        assertEquals(
                0L,
                countProducts(
                        BANK_A,
                        original.productCode()
                )
        );

        log.info("Bank-scoped duplicate product rejected");
    }

    /**
     * Verifies the actual PostgreSQL normalized display-name
     * query rather than mocking its case-insensitive behavior.
     */
    @Test
    void rejectsDuplicateNormalizedDisplayName() {

        AccountTypeCreateRequest original = newRequest();

        AccountTypeCreateRequest duplicate =
                new AccountTypeCreateRequest(
                        newRequest().productCode(),
                        original.family(),

                        // Same name after normalization.
                        " " + original.displayName()
                                .toLowerCase(Locale.ROOT) + " ",

                        false,
                        original.reason()
                );

        authenticate(bankStaffIssuer, SUBJECT_A);

        assertThrows(
                DuplicateAccountTypeException.class,
                () -> transaction().executeWithoutResult(
                        status -> {

                            creationService.createAccountType(
                                    original,
                                    UUID.randomUUID().toString(),
                                    UUID.randomUUID()
                            );

                            creationService.createAccountType(
                                    duplicate,
                                    UUID.randomUUID().toString(),
                                    UUID.randomUUID()
                            );
                        }
                )
        );

        assertEquals(
                0L,
                countProducts(
                        BANK_A,
                        original.productCode()
                )
        );

        assertEquals(
                0L,
                countProducts(
                        BANK_A,
                        duplicate.productCode()
                )
        );

        log.info("Normalized display-name duplicate rejected");
    }

    /**
     * Verifies that a valid synthetic bank-staff identity
     * cannot perform mutations when its local administrator
     * record is disabled.
     */
    @Test
    void rejectsDisabledBankAdministrator() {

        AccountTypeCreateRequest request = newRequest();

        String key = UUID.randomUUID().toString();

        UUID correlationId = UUID.randomUUID();

        authenticate(
                bankStaffIssuer,
                DISABLED_SUBJECT
        );

        assertThrows(
                UnauthorizedBankAdminException.class,
                () -> creationService.createAccountType(
                        request,
                        key,
                        correlationId
                )
        );

        verifyNoSuccessfulWrites(
                BANK_A,
                DISABLED_ADMIN,
                request,
                key,
                correlationId
        );

        log.info("Disabled Bank Admin rejected");
    }

    /**
     * Verifies that company-realm identities cannot acquire
     * Bank Admin authority even when the subject matches
     * an existing local Bank Admin.
     */
    @Test
    void rejectsCompanyRealmPrincipal() {

        AccountTypeCreateRequest request = newRequest();

        String key = UUID.randomUUID().toString();

        UUID correlationId = UUID.randomUUID();

        // Identical subject, but different trusted issuer.
        authenticate(companyIssuer, SUBJECT_A);

        assertThrows(
                UnauthorizedBankAdminException.class,
                () -> creationService.createAccountType(
                        request,
                        key,
                        correlationId
                )
        );

        verifyNoSuccessfulWrites(
                BANK_A,
                ADMIN_A,
                request,
                key,
                correlationId
        );

        log.info("Company-realm product creation rejected");
    }

    /**
     * Verifies that the real JPA product mutation, JDBC audit
     * and JPA receipt participate in the same transaction.
     */
    @Test
    void rollsBackProductAuditAndReceiptTogether() {

        AccountTypeCreateRequest request = newRequest();

        String key = UUID.randomUUID().toString();

        UUID correlationId = UUID.randomUUID();

        authenticate(bankStaffIssuer, SUBJECT_A);

        transaction().executeWithoutResult(status -> {

            AccountTypeResponse response =
                    creationService.createAccountType(
                            request,
                            key,
                            correlationId
                    );

            // Establish that all three writes occurred.
            verifySuccessfulWrites(
                    BANK_A,
                    ADMIN_A,
                    response,
                    key,
                    correlationId
            );

            // Force rollback before the enclosing
            // transaction can commit.
            status.setRollbackOnly();
        });

        verifyNoSuccessfulWrites(
                BANK_A,
                ADMIN_A,
                request,
                key,
                correlationId
        );

        log.info(
                "Product, audit and receipt atomic rollback verified"
        );
    }

    /**
     * Establishes a synthetic JWT authentication context.
     *
     * Does not perform cryptographic token validation.
     * The real application services still validate the
     * issuer and local administrator binding.
     */
    private void authenticate(
            String issuer,
            String subject
    ) {

        Instant now = Instant.now();

        Jwt jwt = Jwt.withTokenValue("synthetic-test-token")
                .header("alg", "RS256")
                .issuer(issuer)
                .subject(subject)
                .issuedAt(now)
                .expiresAt(now.plusSeconds(300))
                .claim("amr", List.of("pwd", "otp"))
                .claim(
                        "aud",
                        List.of("commercial-banking-api")
                )
                .build();

        JwtAuthenticationToken authentication =
                new JwtAuthenticationToken(
                        jwt,
                        List.of()
                );

        SecurityContext context =
                SecurityContextHolder.createEmptyContext();

        context.setAuthentication(authentication);

        SecurityContextHolder.setContext(context);
    }

    /**
     * Creates unique synthetic business values so tests
     * can be repeated without conflicting with earlier runs.
     */
    private AccountTypeCreateRequest newRequest() {

        String suffix = UUID.randomUUID()
                .toString()
                .replace("-", "")
                .substring(0, 16);

        return new AccountTypeCreateRequest(
                "IT_CREATE_" + suffix,
                AccountTypeFamily.DDA,
                "Integration Checking " + suffix,
                false,
                "Verify account product creation"
        );
    }

    /**
     * Creates a writable transaction compatible with
     * the PostgreSQL idempotency locking protocol.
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
     * Verifies the expected local administrator identity
     * binding and status before executing test operations.
     */
    private void verifyAdminFixture(
            UUID adminId,
            UUID bankId,
            String subject,
            String status
    ) {

        assertEquals(
                1L,
                jdbcTemplate.queryForObject(
                        """
                        SELECT count(*)
                        FROM public.bank_admin
                        WHERE id = ?
                          AND bank_id = ?
                          AND issuer = ?
                          AND subject_ref = ?
                          AND status = ?
                        """,
                        Long.class,
                        adminId,
                        bankId,
                        bankStaffIssuer,
                        subject,
                        status
                )
        );
    }

    /**
     * Verifies persisted business state, audit evidence
     * and successful receipt consistency.
     */
    private void verifySuccessfulWrites(
            UUID bankId,
            UUID adminId,
            AccountTypeResponse response,
            String key,
            UUID correlationId
    ) {

        String actorRef = "bank-admin:" + adminId;

        assertEquals(
                1L,
                jdbcTemplate.queryForObject(
                        """
                        SELECT count(*)
                        FROM public.account_type
                        WHERE id = ?
                          AND bank_id = ?
                          AND created_by = ?
                          AND product_code = ?
                          AND display_name = ?
                          AND status = 'ACTIVE'
                          AND version = 1
                        """,
                        Long.class,
                        response.id(),
                        bankId,
                        actorRef,
                        response.productCode(),
                        response.displayName()
                )
        );

        // Verify both the audit identity and permitted
        // JSONB values written by the real audit service.
        assertEquals(
                1L,
                jdbcTemplate.queryForObject(
                        """
                        SELECT count(*)
                        FROM public.audit_log
                        WHERE bank_id = ?
                          AND company_id IS NULL
                          AND actor_ref = ?
                          AND target_ref = ?
                          AND correlation_id = ?
                          AND action = 'ACCOUNT_TYPE.CREATE'
                          AND target_type = 'ACCOUNT_TYPE'
                          AND outcome = 'SUCCESS'
                          AND before_state IS NULL
                          AND after_state ->> 'productCode' = ?
                          AND after_state ->> 'displayName' = ?
                          AND after_state ->> 'status' = 'ACTIVE'
                          AND after_state ->> 'version' = '1'
                        """,
                        Long.class,
                        bankId,
                        actorRef,
                        response.id().toString(),
                        correlationId,
                        response.productCode(),
                        response.displayName()
                )
        );

        // Ensure no additional success audits were created
        // for this product by an identical retry.
        assertEquals(
                1L,
                jdbcTemplate.queryForObject(
                        """
                        SELECT count(*)
                        FROM public.audit_log
                        WHERE bank_id = ?
                          AND target_ref = ?
                          AND action = 'ACCOUNT_TYPE.CREATE'
                          AND outcome = 'SUCCESS'
                        """,
                        Long.class,
                        bankId,
                        response.id().toString()
                )
        );

        assertEquals(
                1L,
                jdbcTemplate.queryForObject(
                        """
                        SELECT count(*)
                        FROM public.command_receipt
                        WHERE bank_id = ?
                          AND company_id IS NULL
                          AND actor_ref = ?
                          AND route = ?
                          AND key_digest = ?
                          AND result_ref = ?
                          AND response_status = 201
                        """,
                        Long.class,
                        bankId,
                        actorRef,
                        ROUTE,
                        CommandDigests.keyDigest(key),
                        response.id().toString()
                )
        );
    }

    /**
     * Verifies that rejected or rolled-back commands leave
     * no successful product, audit or receipt records.
     */
    private void verifyNoSuccessfulWrites(
            UUID bankId,
            UUID adminId,
            AccountTypeCreateRequest request,
            String key,
            UUID correlationId
    ) {

        assertEquals(
                0L,
                countProducts(bankId, request.productCode())
        );

        assertEquals(
                0L,
                countAuditByCorrelation(correlationId)
        );

        assertEquals(
                0L,
                jdbcTemplate.queryForObject(
                        """
                        SELECT count(*)
                        FROM public.command_receipt
                        WHERE bank_id = ?
                          AND company_id IS NULL
                          AND actor_ref = ?
                          AND route = ?
                          AND key_digest = ?
                        """,
                        Long.class,
                        bankId,
                        "bank-admin:" + adminId,
                        ROUTE,
                        CommandDigests.keyDigest(key)
                )
        );
    }

    /**
     * Counts products within the explicitly selected
     * synthetic bank scope.
     */
    private long countProducts(
            UUID bankId,
            String productCode
    ) {

        return jdbcTemplate.queryForObject(
                """
                SELECT count(*)
                FROM public.account_type
                WHERE bank_id = ?
                  AND product_code = ?
                """,
                Long.class,
                bankId,
                productCode
        );
    }

    /**
     * Counts successful audits for a synthetic correlation
     * identifier without exposing audit payloads in logs.
     */
    private long countAuditByCorrelation(
            UUID correlationId
    ) {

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
     * Verifies that a database failure during mandatory audit
     * persistence rolls back the preceding JPA product insertion.
     *
     * Deliberately attempts to insert the same audit primary
     * key twice inside the business transaction.
     *
     * Related requirements: FR-038 and BR-038.
     */
    @Test
    void auditDatabaseFailureRollsBackProductCreation() {

        AccountTypeCreateRequest request = newRequest();

        String key = UUID.randomUUID().toString();

        UUID correlationId = UUID.randomUUID();

        authenticate(bankStaffIssuer, SUBJECT_A);

        doAnswer(invocation -> {

            UUID auditId = invocation.getArgument(0);

            AccountTypeCreatedAudit event =
                    invocation.getArgument(1);

            // Confirm that the JPA product insertion has
            // already occurred in the current transaction.
            assertEquals(
                    1L,
                    countProducts(
                            BANK_A,
                            request.productCode()
                    )
            );

            assertEquals(
                    correlationId,
                    event.correlationId()
            );

            // Execute the real audit repository operation.
            invocation.callRealMethod();

            assertEquals(
                    1L,
                    countAuditByCorrelation(correlationId)
            );

            // Introduce an actual PostgreSQL primary-key
            // violation at the audit persistence boundary.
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
                .insertProductCreated(
                        any(UUID.class),
                        any(AccountTypeCreatedAudit.class)
                );

        DataIntegrityViolationException exception =
                assertThrows(
                        DataIntegrityViolationException.class,
                        () -> creationService.createAccountType(
                                request,
                                key,
                                correlationId
                        )
                );

        // SQLSTATE 23505 identifies a uniqueness violation.
        assertEquals("23505", findSqlState(exception));

        // Product, audit and receipt must all be absent
        // after the failed business transaction.
        verifyNoSuccessfulWrites(
                BANK_A,
                ADMIN_A,
                request,
                key,
                correlationId
        );

        log.info(
                "Audit database failure rolled back product creation"
        );
    }
    /**
     * Verifies that a database constraint failure during
     * command receipt insertion rolls back the product
     * mutation and its mandatory success audit.
     *
     * Injects a conflicting scoped receipt after the audit
     * write but before the real receipt repository executes.
     *
     * Related requirements: FR-038 and FR-041.
     */
    @Test
    void receiptDatabaseFailureRollsBackProductAndAudit() {

        AccountTypeCreateRequest request = newRequest();

        String key = UUID.randomUUID().toString();

        UUID correlationId = UUID.randomUUID();

        byte[] keyDigest = CommandDigests.keyDigest(key);

        byte[] bodyDigest = AccountTypeCreateCommand
                .from(request)
                .bodyDigest();

        authenticate(bankStaffIssuer, SUBJECT_A);

        doAnswer(invocation -> {

            AccountTypeCreatedAudit event =
                    invocation.getArgument(1);

            // Confirm that the product has already been
            // persisted within the current transaction.
            assertEquals(
                    1L,
                    countProducts(
                            BANK_A,
                            request.productCode()
                    )
            );

            // Execute the actual audit repository insertion.
            invocation.callRealMethod();

            assertEquals(
                    1L,
                    countAuditByCorrelation(correlationId)
            );

            // Insert a conflicting receipt within the same
            // transaction using the exact command scope.
            //
            // The actual JPA receipt insertion must subsequently
            // fail against uq_receipt_bank_scope.
            int insertedRows = jdbcTemplate.update(
                    """
                    INSERT INTO public.command_receipt (
                        id,
                        bank_id,
                        company_id,
                        actor_ref,
                        route,
                        key_digest,
                        body_digest,
                        result_ref,
                        response_status,
                        created_at
                    )
                    VALUES (
                        ?, ?, NULL, ?, ?, ?, ?, ?,
                        201, clock_timestamp()
                    )
                    """,
                    UUID.randomUUID(),
                    BANK_A,
                    "bank-admin:" + ADMIN_A,
                    ROUTE,
                    keyDigest,
                    bodyDigest,
                    event.productId().toString()
            );

            assertEquals(1, insertedRows);

            return null;

        }).when(auditLogRepository)
                .insertProductCreated(
                        any(UUID.class),
                        any(AccountTypeCreatedAudit.class)
                );

        // The real receipt repository remains unmocked.
        // Its insertion must encounter a unique-key violation.
        DataIntegrityViolationException exception =
                assertThrows(
                        DataIntegrityViolationException.class,
                        () -> creationService.createAccountType(
                                request,
                                key,
                                correlationId
                        )
                );

        // PostgreSQL uniqueness violation.
        assertEquals("23505", findSqlState(exception));

        // All records, including the deliberately injected
        // receipt, must disappear after transaction rollback.
        verifyNoSuccessfulWrites(
                BANK_A,
                ADMIN_A,
                request,
                key,
                correlationId
        );

        log.info(
                "Receipt database failure rolled back "
                        + "product and audit records"
        );
    }
    /**
     * Extracts the PostgreSQL SQLSTATE from a translated
     * Spring or Hibernate persistence exception.
     *
     * @param exception persistence failure
     * @return database SQLSTATE, if present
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
     * Verifies that a product creation transaction holding
     * current Bank Admin authority prevents a concurrent
     * administrator disable from committing first.
     */
    @Test
    void productCreationCompletesBeforeConcurrentDisable()
            throws Exception {

        exerciseAuthorityRace(true);
    }

    /**
     * Verifies that when an administrator disable commits first,
     * a waiting product creation transaction is rejected.
     */
    @Test
    void administratorDisablePreventsConcurrentCreation()
            throws Exception {

        exerciseAuthorityRace(false);
    }
    /**
     * Executes competing product creation and administrator
     * disable transactions in a controlled order.
     *
     * Uses real PostgreSQL connections and verifies that the
     * second transaction is actually blocked by the first.
     *
     * @param creationFirst true when product creation acquires
     *                      the authority lock first
     */
    private void exerciseAuthorityRace(
            boolean creationFirst
    ) throws Exception {

        AccountTypeCreateRequest request = newRequest();

        String key = UUID.randomUUID().toString();

        UUID correlationId = UUID.randomUUID();

        CountDownLatch firstOperationReady =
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

            // Transaction A completes its operation but
            // deliberately waits before committing.
            Future<AccountTypeResponse> firstRequest =
                    executor.submit(() -> executeRaceTransaction(
                            creationFirst,
                            request,
                            key,
                            correlationId,
                            firstBackendPid,
                            firstOperationReady,
                            allowFirstCommit
                    ));

            assertTrue(
                    firstOperationReady.await(
                            10,
                            TimeUnit.SECONDS
                    ),
                    "First transaction did not reach synchronization point"
            );

            // Transaction B attempts the competing operation
            // using an independent database connection.
            Future<AccountTypeResponse> secondRequest =
                    executor.submit(() -> executeRaceTransaction(
                            !creationFirst,
                            request,
                            key,
                            correlationId,
                            secondBackendPid,
                            null,
                            null
                    ));

            int firstPid = firstBackendPid.get(
                    5,
                    TimeUnit.SECONDS
            );

            int secondPid = secondBackendPid.get(
                    5,
                    TimeUnit.SECONDS
            );

            assertNotEquals(firstPid, secondPid);

            // Verify actual PostgreSQL blocking rather than
            // depending only on thread scheduling or sleep.
            assertTrue(
                    waitsForTransaction(secondPid, firstPid),
                    "Competing transaction did not wait for authority lock"
            );

            log.info(
                    "Concurrent administrator authority lock verified"
            );

            // Allow the first transaction to commit.
            allowFirstCommit.countDown();

            AccountTypeResponse firstResult =
                    firstRequest.get(
                            15,
                            TimeUnit.SECONDS
                    );

            if (creationFirst) {

                // Creation commits first. The administrator
                // disable must complete afterward.
                assertNotNull(firstResult);

                assertNull(
                        secondRequest.get(
                                15,
                                TimeUnit.SECONDS
                        )
                );

                verifySuccessfulWrites(
                        BANK_A,
                        ADMIN_A,
                        firstResult,
                        key,
                        correlationId
                );

                verifyAdminFixture(
                        ADMIN_A,
                        BANK_A,
                        SUBJECT_A,
                        "DISABLED"
                );

                // A retained successful receipt must not bypass
                // the administrator's newly disabled status.
                authenticate(bankStaffIssuer, SUBJECT_A);

                assertThrows(
                        UnauthorizedBankAdminException.class,
                        () -> creationService.createAccountType(
                                request,
                                key,
                                UUID.randomUUID()
                        )
                );

                // A new command must also be rejected.
                AccountTypeCreateRequest newCommand =
                        newRequest();

                String newKey =
                        UUID.randomUUID().toString();

                UUID newCorrelation =
                        UUID.randomUUID();

                assertThrows(
                        UnauthorizedBankAdminException.class,
                        () -> creationService.createAccountType(
                                newCommand,
                                newKey,
                                newCorrelation
                        )
                );

                verifyNoSuccessfulWrites(
                        BANK_A,
                        ADMIN_A,
                        newCommand,
                        newKey,
                        newCorrelation
                );

                log.info(
                        "Creation committed before administrator disable; "
                                + "subsequent access rejected"
                );

            } else {

                // Disable commits first. The competing
                // product creation must fail authorization.
                assertNull(firstResult);

                ExecutionException exception =
                        assertThrows(
                                ExecutionException.class,
                                () -> secondRequest.get(
                                        15,
                                        TimeUnit.SECONDS
                                )
                        );

                assertInstanceOf(
                        UnauthorizedBankAdminException.class,
                        exception.getCause()
                );

                verifyAdminFixture(
                        ADMIN_A,
                        BANK_A,
                        SUBJECT_A,
                        "DISABLED"
                );

                verifyNoSuccessfulWrites(
                        BANK_A,
                        ADMIN_A,
                        request,
                        key,
                        correlationId
                );

                log.info(
                        "Administrator disable committed first; "
                                + "product creation rejected"
                );
            }

        } finally {

            // Release the waiting worker even if a test fails.
            allowFirstCommit.countDown();

            executor.shutdownNow();

            boolean terminated = executor.awaitTermination(
                    30,
                    TimeUnit.SECONDS
            );

            // Do not restore the fixture while another worker
            // could still be modifying its database state.
            assertTrue(
                    terminated,
                    "Worker transactions did not terminate"
            );

            SecurityContextHolder.clearContext();

            restoreActiveAdministrator();
        }
    }
    /**
     * Executes either product creation or a synthetic
     * administrator status update in an independent transaction.
     *
     * Authentication is established separately on each worker
     * thread because Spring Security uses thread-local context.
     */
    private AccountTypeResponse executeRaceTransaction(
            boolean createProduct,
            AccountTypeCreateRequest request,
            String key,
            UUID correlationId,
            CompletableFuture<Integer> backendPid,
            CountDownLatch operationReady,
            CountDownLatch allowCommit
    ) {

        try {

            authenticate(bankStaffIssuer, SUBJECT_A);

            return transaction().execute(status -> {

                // Bound database waiting time during tests.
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

                AccountTypeResponse response = null;

                if (createProduct) {

                    // Execute the real application use case.
                    response =
                            creationService.createAccountType(
                                    request,
                                    key,
                                    correlationId
                            );

                } else {

                    // Simulate a concurrent authority change
                    // against the dedicated test administrator.
                    disableTestAdministrator();
                }

                if (operationReady != null) {

                    operationReady.countDown();

                    awaitCommitPermission(allowCommit);
                }

                return response;
            });

        } finally {

            // Never leak authentication between worker tasks.
            SecurityContextHolder.clearContext();
        }
    }
    /**
     * Simulates an administrator authority withdrawal using
     * only the dedicated integration-test fixture.
     *
     * This is test setup, not a production administrator
     * management operation.
     */
    private void disableTestAdministrator() {

        int updatedRows = jdbcTemplate.update(
                """
                UPDATE public.bank_admin
                SET status = 'DISABLED',
                    updated_at = clock_timestamp(),
                    version = version + 1
                WHERE id = ?
                  AND bank_id = ?
                  AND issuer = ?
                  AND subject_ref = ?
                  AND status = 'ACTIVE'
                """,
                ADMIN_A,
                BANK_A,
                bankStaffIssuer,
                SUBJECT_A
        );

        assertEquals(
                1,
                updatedRows,
                "Synthetic administrator status update failed"
        );
    }
    /**
     * Restores the dedicated synthetic administrator after
     * concurrency testing.
     *
     * Does not modify other administrators or reset versions.
     */
    private void restoreActiveAdministrator() {

        transaction().executeWithoutResult(status -> {

            jdbcTemplate.update(
                    """
                    UPDATE public.bank_admin
                    SET status = 'ACTIVE',
                        updated_at = clock_timestamp(),
                        version = version + 1
                    WHERE id = ?
                      AND bank_id = ?
                      AND issuer = ?
                      AND subject_ref = ?
                      AND status = 'DISABLED'
                    """,
                    ADMIN_A,
                    BANK_A,
                    bankStaffIssuer,
                    SUBJECT_A
            );
        });

        verifyAdminFixture(
                ADMIN_A,
                BANK_A,
                SUBJECT_A,
                "ACTIVE"
        );

        log.info(
                "Synthetic administrator fixture restored"
        );
    }
    /**
     * Determines whether one PostgreSQL backend is actually
     * blocked by the other backend.
     *
     * @param waitingPid waiting PostgreSQL process
     * @param blockingPid expected blocking process
     * @return true when actual blocking is observed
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
     * Waits for the test coordinator to permit transaction
     * completion without allowing an indefinite wait.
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
}