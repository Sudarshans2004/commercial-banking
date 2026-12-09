package com.commercialbanking.user;

import com.commercialbanking.CommercialBankingApplication;

import com.commercialbanking.user.application.CompanyUserMemberService;
import com.commercialbanking.user.application.CompanyUserSummary;
import com.commercialbanking.user.application.CreateCompanyUser;
import com.commercialbanking.user.application.MemberCommandException;

import com.commercialbanking.user.application.port.CompanyUserListAuthority;
import com.commercialbanking.user.application.port.CompanyUserCreationAuthority;
import com.commercialbanking.user.application.port.CompanyUserCreationAuthority.CreationScope;
import com.commercialbanking.user.application.port.CompanyUserCreationAudit;
import com.commercialbanking.user.application.port.CompanyUserCreationReceipts;

import com.commercialbanking.user.web.CompanyUserListErrors;
import com.commercialbanking.user.web.CompanyUserMemberController;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

import javax.sql.DataSource;

import org.junit.jupiter.api.*;

import org.springframework.boot.SpringApplication;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.support.GenericApplicationContext;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import org.springframework.security.access.AccessDeniedException;

import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import org.springframework.transaction.support.TransactionSynchronizationManager;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

// Constructs simulated HTTP POST requests.
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

// Verifies HTTP response status codes.
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// Verifies fields inside JSON responses.
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

// Stores the asynchronous results of concurrent operations.
import java.util.ArrayList;

// Represents a task that returns a result.
import java.util.concurrent.Callable;

// Synchronizes the starting point of multiple threads.
import java.util.concurrent.CyclicBarrier;

// Creates and manages worker threads.
import java.util.concurrent.Executors;

// Represents the result of an asynchronous operation.
import java.util.concurrent.Future;

// Defines timeout units for concurrent operations.
import java.util.concurrent.TimeUnit;
// Represents a database integrity constraint violation
// translated by Spring's persistence infrastructure.
import org.springframework.dao.DataIntegrityViolationException;

// Existing repository for tenant-scoped entity retrieval.
import com.commercialbanking.user.persistence.CompanyUserRepository;

// Defines Spring's transaction management abstraction.
import org.springframework.transaction.PlatformTransactionManager;

// Supports programmatic transaction management.
import org.springframework.transaction.support.TransactionTemplate;
import java.sql.SQLException;
import java.util.function.Consumer;

import org.springframework.dao.DataAccessException;

import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import org.springframework.transaction.IllegalTransactionStateException;
import com.commercialbanking.user.application.port.CompanyUserSessionActivity;

import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import java.util.concurrent.CompletableFuture;

import org.springframework.transaction.TransactionDefinition;
import com.commercialbanking.user.application.ProfilePatch;
import com.commercialbanking.user.application.ProfileService;


/**
 * PostgreSQL integration tests for company user creation.
 *
 * Uses the real Spring application, Hibernate, Flyway,
 * restricted runtime database role and transaction management.
 *
 * Authorization, audit and receipt adapters are test fixtures.
 * They must never be registered in production.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class CompanyUserCreationPostgresIT {

    // Holds the running Spring application context.
    private ConfigurableApplicationContext context;

    // Owner connection is used only for test setup,
    // verification and fixture cleanup.
    private JdbcTemplate owner;

    // Restricted banking_app connection used by test adapters.
    private JdbcTemplate runtime;

    // Actual Spring-managed service, including transaction proxy.
    private CompanyUserMemberService service;

    private MockMvc mvc;

    // Random identifiers isolate this test suite's data.
    private final UUID bank = UUID.randomUUID();
    private final UUID company = UUID.randomUUID();
    private final UUID foreign = UUID.randomUUID();

    // Allows tests to switch between authorized companies.
    private final AtomicReference<CreationScope> scope =
            new AtomicReference<>();

    // Flags used to simulate authorization and dependency failures.
    private final AtomicBoolean denied =
            new AtomicBoolean();

    private final AtomicBoolean auditFailure =
            new AtomicBoolean();

    private final AtomicBoolean receiptFailure =
            new AtomicBoolean();
    // Allows selected integration tests to use the real
    // database-backed administrator authorization mechanism.
    private final AtomicBoolean useProductionAuthority =
            new AtomicBoolean(false);

    // Test-only session activity adapter.
    //
    // Allows PostgreSQL integration tests to simulate
    // inactive sessions and unavailable session storage
    // without changing actual Redis session records.
    private final CompanyUserSessionActivity sessionActivity =
            mock(CompanyUserSessionActivity.class);

    /**
     * Start Spring Boot and initialize the database once
     * before executing the integration test methods.
     */
    @BeforeAll
    void start() {

        // Integration tests must fail when their dedicated database
// configuration is missing.
        String url = System.getenv("D22_TEST_DB_URL");

        assertNotNull(
                url,
                "D22_TEST_DB_URL must be configured"
        );

        assertFalse(
                url.isBlank(),
                "D22_TEST_DB_URL must not be blank"
        );

        // Safety check: prevent execution against banking_dev
        // or any database not dedicated to D2.2 testing.
        assertTrue(
                url.matches(
                        "jdbc:postgresql://[^/]+/d22_[a-z0-9_]+_test"),
                "Disposable d22_*_test database required"
        );

        String user =
                System.getenv("D22_TEST_DB_OWNER");

        String password =
                System.getenv("TEST_DB_OWNER_PASSWORD");
        // Validate credentials before initializing database fixtures.
        assertEquals(
                "banking_owner",
                user,
                "Integration tests require the banking_owner role"
        );

        assertNotNull(password, "TEST_DB_OWNER_PASSWORD is required");
        assertFalse(password.isBlank());

        String runtimePassword = System.getenv("TEST_DB_PASSWORD");

        assertNotNull(runtimePassword, "TEST_DB_PASSWORD is required");
        assertFalse(runtimePassword.isBlank());

        // Owner connection for test administration.
        owner = new JdbcTemplate(
                new DriverManagerDataSource(
                        url, user, password));

        // Prepare test-only shared adapters.
        var authority = mock(
                CompanyUserCreationAuthority.class);

        var readAuthority = mock(
                CompanyUserListAuthority.class);

        var audit = mock(
                CompanyUserCreationAudit.class);

        var receipts = mock(
                CompanyUserCreationReceipts.class);

        // Simulate creation authorization.
        when(authority.requireCreationScope())
                .thenAnswer(call -> {

                    // Delegate to real database-backed authorization
                    // when explicitly requested by an integration test.
                    if (useProductionAuthority.get()) {

                        return productionAuthority()
                                .requireCreationScope();
                    }

                    if (denied.get()) {

                        throw new AccessDeniedException("revoked");
                    }

                    var current = scope.get();
                    // Acquire a shared parent-row lock.
                    // Prevents the company's status from changing
                    // during the creation transaction.
                    String status = runtime.queryForObject("""
                            SELECT digital_status
                            FROM company
                            WHERE id = ?
                              AND bank_id = ?
                            FOR SHARE
                            """,
                            String.class,
                            current.companyId(),
                            current.bankId());

                    if (!"ACTIVE".equals(status)) {
                        throw new AccessDeniedException(
                                "inactive company");
                    }

                    return current;
                });

        // Simulate tenant-scoped detail authorization.
        when(readAuthority.requireActivePrimaryCompanyId())
                .thenAnswer(call -> {

                    if (denied.get()) {
                        throw new AccessDeniedException("revoked");
                    }

                    return scope.get().companyId();
                });

        // Test audit adapter that writes into real PostgreSQL.
        // Delegate successful auditing to the actual production
        // adapter while retaining controlled failure simulation.
        doAnswer(call -> {

            // Audit processing must participate in the existing
            // member creation transaction.
            assertTrue(
                    TransactionSynchronizationManager
                            .isActualTransactionActive());

            // Simulate an unavailable audit dependency.
            // Used to verify transaction rollback.
            if (auditFailure.get()) {
                throw MemberCommandException.unavailable();
            }

            CreationScope current = call.getArgument(0);

            UUID memberId = call.getArgument(1);

            Instant eventAt = call.getArgument(2);

            UUID correlationId = call.getArgument(3);

            // Resolve the real Spring-managed production adapter.
            // Use its bean name to avoid selecting the primary
            // test-only audit delegate again.
            CompanyUserCreationAudit productionAudit =
                    context.getBean(
                            "sharedCompanyUserCreationAudit",
                            CompanyUserCreationAudit.class
                    );

            // Execute the actual shared audit infrastructure.
            productionAudit.memberCreated(
                    current,
                    memberId,
                    eventAt,
                    correlationId
            );

            return null;

        }).when(audit).memberCreated(
                any(), any(), any(), any());

        // Delegate receipt coordination to a test helper
        // that uses the actual PostgreSQL receipt table.
        when(receipts.execute(
                any(), any(), any(), any(), any(), any()))
                .thenAnswer(call -> {

                    // Receipt processing must execute inside
                    // the member creation transaction.
                    assertTrue(
                            TransactionSynchronizationManager
                                    .isActualTransactionActive());

                    CreationScope current =
                            call.getArgument(0);

                    String route =
                            call.getArgument(1);

                    String idempotencyKey =
                            call.getArgument(2);

                    byte[] bodyDigest =
                            call.getArgument(3);

                    Instant now =
                            call.getArgument(4);

                    Supplier<UUID> create =
                            call.getArgument(5);

                    // Obtain the real production receipt adapter,
                    // including its Spring transaction proxy.
                    CompanyUserCreationReceipts productionReceipts =
                            context.getBean(
                                    "sharedCompanyUserCreationReceipts",
                                    CompanyUserCreationReceipts.class
                            );

                    return productionReceipts.execute(
                            current,
                            route,
                            idempotencyKey,
                            bodyDigest,
                            now,
                            () -> {

                                // Execute actual member creation
                                // and production success auditing.
                                UUID memberId = create.get();

                                // Simulate failure after member and audit
                                // writes, but before receipt persistence.
                                if (receiptFailure.get()) {
                                    throw MemberCommandException
                                            .unavailable();
                                }

                                return memberId;
                            }
                    );
                });

        var app = new SpringApplication(
                CommercialBankingApplication.class);

        // Register fixture beans before Spring refreshes
        // the application context.
        app.addInitializers(applicationContext -> {

            GenericApplicationContext ctx =
                    (GenericApplicationContext) applicationContext;

            ctx.registerBean(
                    "testCreationAuthority",
                    CompanyUserCreationAuthority.class,
                    () -> authority,
                    definition -> definition.setPrimary(true));

            // IMPORTANT:
            // Your current project already has a production
            // DatabaseCompanyUserListAuthority bean.
            //
            // Mark this test bean as primary to avoid
            // ambiguous dependency resolution.
            ctx.registerBean(
                    "testReadAuthority",
                    CompanyUserListAuthority.class,
                    () -> readAuthority,
                    definition -> definition.setPrimary(true));

            ctx.registerBean(
                    "testCreationAudit",
                    CompanyUserCreationAudit.class,
                    () -> audit,
                    definition -> definition.setPrimary(true));

            ctx.registerBean(
                    "testCreationReceipts",
                    CompanyUserCreationReceipts.class,
                    () -> receipts,
                    definition -> definition.setPrimary(true));
            // Replace the production session activity dependency
            // for this integration-test application context.
            //
            // The actual member service and its transactional
            // behavior remain unchanged.
            ctx.registerBean(
                    "testSessionActivity",
                    CompanyUserSessionActivity.class,
                    () -> sessionActivity,
                    definition -> definition.setPrimary(true));
        });


        // Start the actual Spring Boot application.
        // Activate the existing test properties for identity
        // and session-management configuration.
        context = app.run(
                "--server.port=0",
                "--spring.profiles.active=test",

                // Connect exclusively to the dedicated PostgreSQL
                // integration database using the runtime role.
                "--spring.datasource.url=" + url,
                "--spring.datasource.username=banking_app",
                "--spring.datasource.password=" + runtimePassword,

                // Use the dedicated PostgreSQL integration database.
                "--spring.datasource.driver-class-name=org.postgresql.Driver",
                "--spring.jpa.properties.hibernate.dialect="
                        + "org.hibernate.dialect.PostgreSQLDialect",

                // Hibernate must validate the Flyway-managed schema.
                // It must never create or drop integration tables.
                "--spring.jpa.hibernate.ddl-auto=validate",

                // Keep Flyway responsible for database schema management.
                "--spring.flyway.enabled=true",
                "--spring.flyway.url=" + url,
                "--spring.flyway.user=" + user,
                "--spring.flyway.password=" + password,
                "--spring.flyway.clean-disabled=true",

                // Isolate tests from development Redis sessions.
                "--spring.data.redis.database=1"
        );

        // Obtain the actual application DataSource.
        // JdbcTemplate will participate in Spring-managed
        // transactions using this DataSource.
        runtime = new JdbcTemplate(
                context.getBean(DataSource.class));

        // Obtain the real service through Spring.
        // Do not instantiate it manually using new.
        service = context.getBean(
                CompanyUserMemberService.class);

        // Prepare HTTP-level integration assertions
        // for the upcoming conflict tests.
        mvc = MockMvcBuilders.standaloneSetup(
                        new CompanyUserMemberController(service))
                .setControllerAdvice(
                        new CompanyUserListErrors())
                .build();

        seed();
    }

    /**
     * Creates one bank and two active companies.
     * Uses the migration owner only for fixture creation.
     */
    private void seed() {

        owner.update("""
                INSERT INTO bank (
                    id, bank_code, legal_name,
                    support_email, created_by,
                    created_at, updated_at
                )
                VALUES (
                    ?, ?, 'Test Bank',
                    'support@example.test',
                    'test', now(), now()
                )
                """,
                bank,
                bank.toString()
                        .substring(0, 16)
                        .toUpperCase(Locale.ROOT));

        // Seed two tenants to support cross-company tests.
        for (UUID tenant : List.of(company, foreign)) {

            owner.update("""
                    INSERT INTO company (
                        id, bank_id, customer_ref,
                        legal_name, entity_type,
                        contact_name, contact_email,
                        representative_ref,
                        relationship_status, digital_status,
                        activated_at, created_by,
                        created_at, updated_at
                    )
                    VALUES (
                        ?, ?, ?, 'Test Company',
                        'LLC', 'Test', 'test@example.test',
                        'verified', 'APPROVED', 'ACTIVE',
                        now(), 'test', now(), now()
                    )
                    """,
                    tenant,
                    bank,
                    tenant.toString());
        }
    }

    /**
     * Restore the normal authorization scope and failure
     * flags before every test.
     */
    @BeforeEach
    void resetScope() {

        scope.set(new CreationScope(
                bank,
                company,
                "test-primary"));

        denied.set(false);
        auditFailure.set(false);
        receiptFailure.set(false);
        useProductionAuthority.set(false);

        // Remove previous session activity stubbing
        // and recorded mock invocations.
        //
        // By default, the mock accepts activity so existing
        // successful creation tests continue to work.
        reset(sessionActivity);
    }

    /**
     * Remove only the records created by this test suite.
     * Flyway history and database schema are preserved.
     */
    @AfterAll
    void cleanup() {

        try {
            if (owner != null && context != null) {

                // Remove dependent records before their parents.
                owner.update("""
                        DELETE FROM command_receipt
                        WHERE bank_id = ?
                        """, bank);

                owner.update("""
                        DELETE FROM audit_log
                        WHERE bank_id = ?
                        """, bank);

                owner.update("""
                        DELETE FROM company_user
                        WHERE company_id IN (?, ?)
                        """, company, foreign);

                owner.update("""
                        DELETE FROM company
                        WHERE bank_id = ?
                        """, bank);

                owner.update("""
                        DELETE FROM bank
                        WHERE id = ?
                        """, bank);
            }
        } finally {

            // Release Spring and database connection resources.
            if (context != null) {
                context.close();
            }
        }
    }

    /**
     * Helper for creating a company user through the real
     * transactional application service.
     */
    private CompanyUserSummary create(
            String username,
            String key) {

        return service.create(
                new CreateCompanyUser(
                        "Emma",
                        "Wilson",
                        username,
                        "emma@example.test",
                        null),
                key,
                UUID.randomUUID());
    }

    /**
     * Counts matching database records.
     *
     * Table and column names must be fixed test literals,
     * never values supplied by an API client.
     */
    private int count(
            String table,
            String column,
            Object value) {

        return owner.queryForObject(
                "SELECT count(*) FROM " + table
                        + " WHERE " + column + " = ?",
                Integer.class,
                value);
    }
    /**
     * Verifies that a session activity failure rolls back
     * member creation, success auditing and command receipts.
     *
     * Also verifies that a previously rolled-back command
     * can be retried using the same idempotency key.
     */
    private void assertCreationRollsBackOnSessionFailure(
            RuntimeException failure,
            String username,
            String key) {

        // Capture the UUID assigned to the member before
        // the transaction is rolled back.
        AtomicReference<UUID> attemptedMemberId =
                new AtomicReference<>();


        // STEP 1:
        // Simulate a session activity failure at the end
        // of the transactional creation command.
        doAnswer(invocation -> {

            // Session activity must execute before the
            // PostgreSQL transaction completes.
            assertTrue(
                    TransactionSynchronizationManager
                            .isActualTransactionActive()
            );


            // Verify that the new member already exists
            // inside the current uncommitted transaction.
            UUID memberId = runtime.queryForObject("""
                SELECT id
                FROM company_user
                WHERE company_id = ?
                  AND username = ?
                """,
                    UUID.class,
                    company,
                    username
            );

            assertNotNull(memberId);

            attemptedMemberId.set(memberId);


            // Verify that the success audit was inserted
            // before session activity was attempted.
            assertEquals(
                    1,
                    runtime.queryForObject("""
                        SELECT count(*)
                        FROM audit_log
                        WHERE bank_id = ?
                          AND company_id = ?
                          AND target_ref = ?
                        """,
                            Integer.class,
                            bank,
                            company,
                            memberId.toString())
            );


            // Verify that the command receipt was also
            // inserted inside the same transaction.
            assertEquals(
                    1,
                    runtime.queryForObject("""
                        SELECT count(*)
                        FROM command_receipt
                        WHERE bank_id = ?
                          AND company_id = ?
                          AND result_ref = ?
                        """,
                            Integer.class,
                            bank,
                            company,
                            memberId.toString())
            );


            // Simulate the session failure only after
            // confirming that all three writes occurred.
            throw failure;

        }).when(sessionActivity).recordCreationActivity();


        // STEP 2:
        // Execute the actual Spring-managed member service.
        // The session exception must propagate to the caller.
        var exception = assertThrows(
                failure.getClass(),
                () -> create(username, key)
        );

        assertSame(failure, exception);

        verify(sessionActivity, times(1))
                .recordCreationActivity();


        // STEP 3:
        // Obtain the UUID assigned before rollback.
        UUID memberId = attemptedMemberId.get();

        assertNotNull(memberId);


        // STEP 4:
        // Use the separate owner connection to inspect
        // committed database state after transaction rollback.

        // No newly created company member must remain.
        assertEquals(
                0,
                count("company_user", "id", memberId)
        );

        // No success audit must remain for the failed member.
        assertEquals(
                0,
                count("audit_log",
                        "target_ref",
                        memberId.toString())
        );

        // No successful command receipt must remain.
        assertEquals(
                0,
                count("command_receipt",
                        "result_ref",
                        memberId.toString())
        );


        // STEP 5:
        // Simulate a subsequent request with an eligible,
        // active session or restored session-storage access.
        doNothing()
                .when(sessionActivity)
                .recordCreationActivity();


        // Retry the exact same command and idempotency key.
        // The previous rolled-back command must not leave
        // a receipt that prevents a legitimate retry.
        var retry = create(username, key);

        assertNotNull(retry.id());


        // STEP 6:
        // Verify that the successful retry committed
        // exactly one member, audit and command receipt.
        assertEquals(
                1,
                count("company_user", "id", retry.id())
        );

        assertEquals(
                1,
                count("audit_log",
                        "target_ref",
                        retry.id().toString())
        );

        assertEquals(
                1,
                count("command_receipt",
                        "result_ref",
                        retry.id().toString())
        );

        // Both the failed attempt and successful retry
        // must have reached the session activity adapter.
        verify(sessionActivity, times(2))
                .recordCreationActivity();
    }


    /**
     * Executes two company user creation operations concurrently.
     *
     * Both worker threads wait at a synchronization barrier
     * before invoking their respective application operations.
     *
     * Returns either the successful CompanyUserSummary or
     * the exception produced by each operation.
     */
    private List<Object> race(
            Callable<CompanyUserSummary> first,
            Callable<CompanyUserSummary> second)
            throws Exception {

        // Create a synchronization barrier for two worker threads.
        // Neither thread proceeds until both reach the barrier.
        var barrier = new CyclicBarrier(2);

        // Create a thread pool containing exactly two worker threads.
        // Java 21 supports automatically closing ExecutorService
        // through try-with-resources.
        try (var executor = Executors.newFixedThreadPool(2)) {

            // Store the asynchronous result of each submitted task.
            List<Future<Object>> futures = new ArrayList<>();

            // Submit both creation operations to the thread pool.
            for (var work : List.of(first, second)) {

                futures.add(executor.submit(() -> {

                    // Wait until both worker threads are ready.
                    // Fail if the other thread does not arrive
                    // within ten seconds.
                    barrier.await(10, TimeUnit.SECONDS);

                    try {

                        // Execute the real transactional service
                        // operation on this worker thread.
                        return work.call();

                    } catch (Exception e) {

                        // Return the exception as a result so the
                        // test can inspect both operations independently.
                        return e;
                    }
                }));
            }

            // Wait for both asynchronous operations to finish.
            // Each Future has a maximum waiting period of 20 seconds.
            return List.of(
                    futures.get(0).get(20, TimeUnit.SECONDS),
                    futures.get(1).get(20, TimeUnit.SECONDS)
            );
        }
    }
    /**
     * Identifies the administrator and protected role binding
     * created specifically for production authority testing.
     */
    private record PrimaryAdminFixture(
            UUID memberId,
            UUID bindingId
    ) {
    }
    /**
     * Creates a temporary primary administrator with real
     * PostgreSQL membership and authorization records.
     *
     * Always removes the fixture and authentication context
     * after the test completes.
     */
    private void withPrimaryAdmin(
            Consumer<PrimaryAdminFixture> test) {

        UUID memberId = UUID.randomUUID();
        UUID bindingId = UUID.randomUUID();

        // Use the same configured issuer as the real identity resolver.
        String issuer = context.getEnvironment()
                .getRequiredProperty(
                        "app.identity.company.issuer-uri");

        // Generate a unique provider subject for this test identity.
        String subject = UUID.randomUUID().toString();

        try {

            // STEP 1:
            // Create an activated administrator membership.
            // Use the existing second company fixture to avoid
            // interfering with ordinary member creation tests.
            assertEquals(
                    1,
                    owner.update("""
                        INSERT INTO company_user (
                            id, company_id,
                            first_name, last_name,
                            username, email,
                            identity_issuer, subject_ref,
                            mfa_status, status,
                            activated_at,
                            created_by, created_at, updated_at
                        )
                        VALUES (
                            ?, ?,
                            'Test', 'Administrator',
                            ?, 'admin@example.test',
                            ?, ?,
                            'ENROLLED', 'ACTIVE',
                            now(),
                            'test', now(), now()
                        )
                        """,
                            memberId,
                            foreign,
                            "admin-" + memberId,
                            issuer,
                            subject)
            );


            // STEP 2:
            // Assign the protected primary administrator role.
            // Reuse the fixed role already installed by Flyway V2.
            assertEquals(
                    1,
                    owner.update("""
                        INSERT INTO user_role (
                            id, company_id, user_id,
                            role_id, binding_kind,
                            appointment_ref, status,
                            created_by, created_at, updated_at
                        )
                        SELECT
                            ?, ?, ?, r.id, 'PRIMARY',
                            'test-appointment', 'CURRENT',
                            'test', now(), now()
                        FROM public.role r
                        WHERE r.role_code = 'COMPANY_ADMIN'
                          AND r.role_kind = 'PRIMARY'
                        """,
                            bindingId,
                            foreign,
                            memberId)
            );


            // STEP 3:
            // Establish an authenticated identity in Spring Security.
            // This is a test-only JWT object, not a signed Keycloak token.
            Jwt jwt = Jwt.withTokenValue("authority-test-token")
                    .header("alg", "RS256")
                    .issuer(issuer)
                    .subject(subject)
                    .build();

            SecurityContextHolder.getContext()
                    .setAuthentication(
                            new JwtAuthenticationToken(jwt, List.of()));


            // STEP 4:
            // Execute the supplied test with the prepared fixture.
            test.accept(
                    new PrimaryAdminFixture(memberId, bindingId));

        } finally {

            // Prevent the authentication from leaking into other tests.
            SecurityContextHolder.clearContext();

            // Restore the original company status if a negative
            // authorization scenario temporarily suspended it.
            owner.update("""
                UPDATE company
                SET digital_status = 'ACTIVE'
                WHERE id = ?
                """, foreign);

            // Remove dependent authorization records first
            // to respect the existing foreign-key constraints.
            owner.update("""
                DELETE FROM user_role
                WHERE id = ?
                """, bindingId);

            owner.update("""
                DELETE FROM company_user
                WHERE id = ?
                """, memberId);
        }
    }
    /**
     * Retrieves the actual production adapter instead of
     * the primary mocked authority used by earlier tests.
     */
    private CompanyUserCreationAuthority productionAuthority() {

        return context.getBean(
                "databaseCompanyUserCreationAuthority",
                CompanyUserCreationAuthority.class
        );
    }
    /**
     * Creates a transaction using the application's actual
     * Spring-managed transaction manager.
     */
    private TransactionTemplate authorityTransaction() {

        return new TransactionTemplate(
                context.getBean(PlatformTransactionManager.class)
        );
    }
    /**
     * Verifies that another database connection cannot acquire
     * an exclusive row lock while the authority transaction
     * holds its shared lock.
     *
     * The SQL must be a fixed test statement containing NOWAIT.
     */
    private void assertAuthorityRowLocked(
            String sql,
            UUID rowId) {

        // The owner JdbcTemplate uses a separate DataSource.
        // Therefore, it attempts to acquire a lock from a
        // different PostgreSQL connection.
        var failure = assertThrows(
                DataAccessException.class,
                () -> owner.queryForList(sql, rowId)
        );

        // Inspect the underlying database exception rather than
        // assuming a particular Spring exception translation.
        var sqlFailure = assertInstanceOf(
                SQLException.class,
                failure.getMostSpecificCause()
        );

        // PostgreSQL SQLSTATE 55P03 means lock_not_available.
        assertEquals("55P03", sqlFailure.getSQLState());
    }
    /**
     * Waits until PostgreSQL confirms that the authorization
     * transaction is blocked by the suspension transaction.
     *
     * Avoids relying on arbitrary thread sleep durations
     * to determine whether the race condition occurred.
     */
    private void awaitBlockedBy(
            int waitingPid,
            int blockingPid) throws InterruptedException {

        long deadline = System.nanoTime()
                + TimeUnit.SECONDS.toNanos(5);

        while (System.nanoTime() < deadline) {

            // Ask PostgreSQL which database sessions are
            // blocking the authorization transaction.
            Boolean blocked = owner.queryForObject("""
                SELECT CAST(? AS integer)
                    = ANY(pg_blocking_pids(CAST(? AS integer)))
                """,
                    Boolean.class,
                    blockingPid,
                    waitingPid
            );

            if (Boolean.TRUE.equals(blocked)) {
                return;
            }

            // Brief polling interval, not a synchronization
            // assumption about when the worker starts.
            Thread.sleep(50);
        }

        fail("Authorization transaction did not wait "
                + "for the suspension transaction");
    }

    /**
     * Test 1:
     * Verify database defaults and ensure company user
     * creation does not prematurely provision access.
     */
    @Test
    void initializesDefaultsAndDoesNotCreateAccessOrInvitation() {

        // Create a member through the real application service.
        var result = create("initial", "initial-key");

        // Retrieve the actual committed PostgreSQL record.
        var row = owner.queryForMap("""
                SELECT *
                FROM company_user
                WHERE id = ?
                """, result.id());

        // Verify initial lifecycle and optimistic-locking version.
        assertEquals("INVITED", result.status());
        assertEquals(1L, result.version());

        // MFA enrollment has not been completed.
        assertEquals("PENDING", row.get("mfa_status"));

        // PostgreSQL must initialize the authorization epoch.
        assertEquals(1L, row.get("epoch"));

        // No external identity binding exists yet.
        assertNull(row.get("identity_issuer"));
        assertNull(row.get("subject_ref"));

        // Creation and modification timestamps initially match.
        assertEquals(
                row.get("created_at"),
                row.get("updated_at"));

        // Verify the trusted administrator reference.
        assertEquals(
                "test-primary",
                row.get("created_by"));

        // Verify that the real repository retrieves the member
        // through the authorized detail operation.
        assertEquals(
                result,
                service.detail(result.id()));

        // Exactly one success audit must exist.
        assertEquals(
                1,
                count(
                        "audit_log",
                        "target_ref",
                        result.id().toString()));

        // Exactly one command receipt must exist.
        assertEquals(
                1,
                count(
                        "command_receipt",
                        "result_ref",
                        result.id().toString()));

        // D2.2 creates membership only.
        // Invitations, roles, account assignments, permissions
        // and transaction limits belong to separate operations.
        for (String table : List.of(
                "invitation",
                "user_role",
                "user_account_access",
                "user_service_permission",
                "user_transaction_limit")) {

            assertEquals(
                    0,
                    count(table, "company_id", company),
                    table);
        }
    }
    /**
     * Verifies three important idempotency and security rules:
     *
     * 1. Same key and same request return the existing member.
     * 2. Same key with a changed request body produces a conflict.
     * 3. Revoked authority prevents replay of an earlier command.
     */
    @Test
    void sameKeyReplaysAndChangedBodyConflictsAndRevocationBlocksReplay() {

        // STEP 1: Execute the original creation command.
        // This creates a member, success audit and command receipt.
        var result = create("retry", "retry-key");

        // STEP 2: Repeat the exact same creation request.
        // The receipt adapter must return the original member ID
        // without executing the creation callback again.
        assertEquals(
                result,
                create("retry", "retry-key")
        );

        // STEP 3: Reuse the same key with a different username.
        // The changed request body produces a different digest.
        // The receipt adapter must reject this with HTTP 409.
        assertEquals(
                409,
                assertThrows(
                        MemberCommandException.class,
                        () -> create("different", "retry-key")
                ).getStatus()
        );

        // STEP 4: Verify that the original member has exactly
        // one success audit record in the actual PostgreSQL database.
        // Replaying the command must not produce duplicate auditing.
        assertEquals(
                1,
                count(
                        "audit_log",
                        "target_ref",
                        result.id().toString()
                )
        );

        // STEP 5: Simulate revocation of administrator authority.
        // This flag is used by our test-only authorization adapter.
        denied.set(true);

        // STEP 6: Retry the original successful command.
        // Even though a valid receipt exists, the administrator
        // must be authorized again before accessing the result.
        assertThrows(
                AccessDeniedException.class,
                () -> create("retry", "retry-key")
        );
    }
    /**
     * Verifies case-insensitive username uniqueness and
     * tenant isolation using actual PostgreSQL constraints.
     *
     * The same username must not exist twice within one company,
     * but different companies may use the same username.
     */
    @Test
    void caseInsensitiveUniquenessIsTenantScopedAndReturns409()
            throws Exception {

        // STEP 1:
        // Create the original member within Company A.
        // The default authorization scope is configured
        // by the @BeforeEach resetScope() method.
        create("CaseName", "case-one");


        // STEP 2:
        // Attempt to create another member in Company A
        // using the same username with different capitalization.
        //
        // Use a different idempotency key to ensure this
        // is treated as a new creation command, not a replay.
        mvc.perform(post("/api/v1/company/users")

                        .header("Idempotency-Key", "case-two")

                        .contentType("application/json")

                        .content("""
                            {
                                "firstName": "Emma",
                                "lastName": "Wilson",
                                "username": "casename",
                                "email": "emma@example.test"
                            }
                            """))

                // PostgreSQL must reject the duplicate username.
                // The exception handler must translate the
                // database constraint violation into HTTP 409.
                .andExpect(status().isConflict())

                // Verify the standardized application error code.
                .andExpect(jsonPath("$.error.code")
                        .value("STATE_CONFLICT"));


        // STEP 3:
        // Switch the test authorization scope to Company B.
        // This simulates a different authorized administrator.
        scope.set(new CreationScope(
                bank,
                foreign,
                "foreign-primary"
        ));


        // STEP 4:
        // Create the same username within Company B.
        // This must succeed because username uniqueness
        // is restricted to an individual company.
        var foreignMember = create(
                "casename",
                "case-one"
        );


        // STEP 5:
        // Restore authorization to Company A.
        scope.set(new CreationScope(
                bank,
                company,
                "test-primary"
        ));


        // STEP 6:
        // Attempt to retrieve Company B's member while
        // authorized only for Company A.
        //
        // The service must perform a tenant-scoped lookup
        // and return 404 without exposing foreign member data.
        assertEquals(
                404,
                assertThrows(
                        MemberCommandException.class,
                        () -> service.detail(foreignMember.id())
                ).getStatus()
        );
    }
    /**
     * Verifies that member creation, success auditing and command
     * receipt persistence behave as one atomic transaction.
     *
     * Failure in either the audit or receipt adapter must roll back
     * all database writes performed by the creation command.
     */
    @Test
    void auditAndReceiptFailuresEachRollbackAllWrites() {

        // SCENARIO 1: Audit failure.
        // Allow member insertion but deliberately fail the audit operation.
        auditFailure.set(true);

        // The exception must propagate outside the transactional service,
        // causing Spring to roll back the member insertion.
        assertThrows(
                MemberCommandException.class,
                () -> create("auditfail", "auditfail")
        );


        // SCENARIO 2: Command receipt failure.
        // Restore normal audit behavior.
        auditFailure.set(false);

        // Allow member and audit insertion,
        // but fail before persisting the command receipt.
        receiptFailure.set(true);

        // Both the member and audit writes must be rolled back.
        assertThrows(
                MemberCommandException.class,
                () -> create("receiptfail", "receiptfail")
        );


        // Verify that neither failed command left a company user
        // record in the actual PostgreSQL database.
        for (String username : List.of("auditfail", "receiptfail")) {

            assertEquals(
                    0,
                    count("company_user", "username", username)
            );
        }


        // Verify that no orphaned audit records exist
        // within the test bank.
        //
        // An orphaned audit record would reference a member
        // that does not exist in the company_user table.
        assertEquals(
                0,
                owner.queryForObject("""
                    SELECT count(*)
                    FROM audit_log a
                    WHERE a.bank_id = ?
                      AND NOT EXISTS (
                          SELECT 1
                          FROM company_user u
                          WHERE u.id::text = a.target_ref
                      )
                    """,
                        Integer.class,
                        bank)
        );


        // Verify that no orphaned command receipts exist.
        //
        // A successful receipt must never reference a member
        // whose creation transaction was rolled back.
        assertEquals(
                0,
                owner.queryForObject("""
                    SELECT count(*)
                    FROM command_receipt r
                    WHERE r.bank_id = ?
                      AND NOT EXISTS (
                          SELECT 1
                          FROM company_user u
                          WHERE u.id::text = r.result_ref
                      )
                    """,
                        Integer.class,
                        bank)
        );
    }
    /**
     * Verifies that two concurrent requests using the same
     * idempotency key create exactly one company member,
     * one success audit and one command receipt.
     */
    @Test
    void simultaneousSameKeyCreatesExactlyOneMemberAuditAndReceipt()
            throws Exception {

        // STEP 1:
        // Execute two identical creation requests concurrently.
        // Both requests use the same company, actor, username
        // and idempotency key.
        var results = race(
                () -> create("concurrent", "same-key"),
                () -> create("concurrent", "same-key")
        );


        // STEP 2:
        // Verify that both concurrent operations succeeded.
        // If either returned an exception, the test must fail.
        var first = assertInstanceOf(
                CompanyUserSummary.class,
                results.getFirst()
        );

        var second = assertInstanceOf(
                CompanyUserSummary.class,
                results.getLast()
        );


        // STEP 3:
        // Both requests must return the same company member.
        // This verifies that the second operation replayed
        // the original successful creation result.
        assertEquals(first, second);


        // STEP 4:
        // Verify that exactly one company user was committed
        // to the real PostgreSQL database.
        assertEquals(
                1,
                count(
                        "company_user",
                        "username",
                        "concurrent"
                )
        );


        // STEP 5:
        // Verify that duplicate success audits were not created.
        assertEquals(
                1,
                count(
                        "audit_log",
                        "target_ref",
                        first.id().toString()
                )
        );


        // STEP 6:
        // Verify that exactly one successful command receipt
        // references the created member.
        assertEquals(
                1,
                count(
                        "command_receipt",
                        "result_ref",
                        first.id().toString()
                )
        );
    }
    /**
     * Verifies that concurrent requests with different idempotency
     * keys cannot create duplicate case-insensitive usernames
     * within the same company.
     *
     * Exactly one request must succeed, while the other must
     * fail because of PostgreSQL's unique username index.
     */
    @Test
    void simultaneousDifferentKeysCannotDuplicateUsername()
            throws Exception {

        // STEP 1:
        // Execute two independent creation commands concurrently.
        //
        // Different idempotency keys prevent receipt replay.
        // Different capitalization still represents the same
        // username according to the PostgreSQL unique index.
        var results = race(
                () -> create("racingname", "race-one"),
                () -> create("RacingName", "race-two")
        );


        // STEP 2:
        // Exactly one concurrent request must return a
        // successful company member response.
        assertEquals(
                1L,
                results.stream()
                        .filter(CompanyUserSummary.class::isInstance)
                        .count()
        );


        // STEP 3:
        // Exactly one request must fail with a database
        // integrity violation because of the duplicate username.
        assertEquals(
                1L,
                results.stream()
                        .filter(DataIntegrityViolationException.class::isInstance)
                        .count()
        );


        // STEP 4:
        // Retrieve the successful result without assuming
        // which worker thread completed successfully.
        var result = (CompanyUserSummary) results.stream()
                .filter(CompanyUserSummary.class::isInstance)
                .findFirst()
                .orElseThrow();


        // STEP 5:
        // Verify that only one case-insensitive username
        // exists within the authorized company.
        assertEquals(
                1,
                owner.queryForObject("""
                    SELECT count(*)
                    FROM company_user
                    WHERE company_id = ?
                      AND lower(username) = ?
                    """,
                        Integer.class,
                        company,
                        "racingname")
        );


        // STEP 6:
        // Verify that only one success audit was recorded
        // for the successfully created member.
        assertEquals(
                1,
                count(
                        "audit_log",
                        "target_ref",
                        result.id().toString()
                )
        );


        // STEP 7:
        // Verify that exactly one successful command receipt
        // references the newly created member.
        assertEquals(
                1,
                count(
                        "command_receipt",
                        "result_ref",
                        result.id().toString()
                )
        );
    }
    /**
     * Verifies that Hibernate automatically increments the
     * optimistic-locking version after PostgreSQL initializes it.
     *
     * Ordinary profile modifications must not automatically
     * increment the authorization epoch.
     */
    @Test
    void hibernateManagesNextVersionAfterDatabaseDefault()
            throws Exception {

        // STEP 1:
        // Create a member through the actual application service.
        // PostgreSQL initializes version and epoch to 1.
        var result = create("versioned", "versioned-key");


        // STEP 2:
        // Obtain Spring's actual transaction manager and create
        // a TransactionTemplate for programmatic transactions.
        var tx = new TransactionTemplate(
                context.getBean(PlatformTransactionManager.class)
        );


        // STEP 3:
        // Execute the entity modification inside a transaction.
        // Hibernate must manage the entity throughout this operation.
        tx.executeWithoutResult(status -> {

            // Retrieve the member using both its ID and company ID.
            // The returned entity is managed by Hibernate.
            var entity = context
                    .getBean(CompanyUserRepository.class)
                    .findByIdAndCompanyId(result.id(), company)
                    .orElseThrow();


            // Verify that PostgreSQL initialized the version correctly.
            assertEquals(1L, entity.getVersion());

            // Verify the initial authorization generation.
            assertEquals(1L, entity.getEpoch());


            // STEP 4:
            // Test-only reflection is used because the production
            // member-editing operation has not yet been implemented.
            //
            // Modify the private firstName field without introducing
            // a production setter just for this integration test.
            try {

                var field = entity.getClass()
                        .getDeclaredField("firstName");

                // Allow reflective access to the private field.
                field.setAccessible(true);

                // Modify the managed entity.
                field.set(entity, "Changed");

            } catch (ReflectiveOperationException e) {

                // Fail the test if the reflective modification fails.
                throw new AssertionError(e);
            }

            // No explicit save() or UPDATE statement is required.
            // Hibernate detects the modification through dirty checking
            // and flushes it when the transaction commits.
        });


        // STEP 5:
        // Retrieve the committed member through the actual service.
        var updated = service.detail(result.id());


        // Verify that Hibernate persisted the modified first name.
        assertEquals("Changed", updated.firstName());

        // Verify that Hibernate automatically incremented the version.
        assertEquals(2L, updated.version());


        // STEP 6:
        // Independently inspect the authorization epoch in PostgreSQL.
        // Ordinary profile changes must not advance this generation.
        assertEquals(
                1L,
                owner.queryForObject("""
                    SELECT epoch
                    FROM company_user
                    WHERE id = ?
                      AND company_id = ?
                    """,
                        Long.class,
                        result.id(),
                        company)
        );
    }
    /**
     * Verifies that a company administrator cannot create
     * new members when the company's digital banking access
     * is suspended.
     *
     * The test temporarily suspends the fixture company,
     * verifies authorization denial, and restores its
     * original ACTIVE status.
     */
    @Test
    void inactiveCompanyCannotCreate() {

        // STEP 1:
        // Temporarily suspend the test company's digital access.
        // Use the database owner connection only to prepare
        // the required integration test condition.
        owner.update("""
            UPDATE company
            SET digital_status = 'SUSPENDED'
            WHERE id = ?
            """,
                company
        );


        try {

            // STEP 2:
            // Attempt to create a member within the suspended company.
            //
            // The creation authority must reject the operation
            // before receipt coordination, persistence or auditing.
            assertThrows(
                    AccessDeniedException.class,
                    () -> create("blocked", "blocked-key")
            );

        } finally {

            // STEP 3:
            // Restore the company's original ACTIVE status.
            //
            // The finally block executes even if the assertion fails,
            // preventing this test from affecting subsequent tests.
            owner.update("""
                UPDATE company
                SET digital_status = 'ACTIVE'
                WHERE id = ?
                """,
                    company
            );
        }
        // STEP 4:
        // Verify that the denied creation attempt did not leave
        // an unauthorized member in the PostgreSQL database.
        assertEquals(
                0,
                count(
                        "company_user",
                        "username",
                        "blocked"
                )
        );
    }
    /**
     * Verifies real primary administrator authorization and
     * confirms that all mutable authority records remain
     * locked until the transaction completes.
     */
    @Test
    void productionAuthorityReturnsScopeAndHoldsLocks() {

        withPrimaryAdmin(fixture -> {

            var authority = productionAuthority();

            var tx = authorityTransaction();

            // Execute authorization inside a real transaction.
            tx.executeWithoutResult(status -> {

                var result = authority.requireCreationScope();

                // Verify that all scope values are derived
                // from the authenticated database membership.
                assertEquals(bank, result.bankId());

                assertEquals(foreign, result.companyId());

                assertEquals(
                        fixture.memberId().toString(),
                        result.actorRef()
                );


                // Verify that another connection cannot obtain
                // a conflicting lock on the company record.
                assertAuthorityRowLocked("""
                    SELECT id
                    FROM company
                    WHERE id = ?
                    FOR UPDATE NOWAIT
                    """, foreign);


                // Verify that the administrator membership
                // is protected from conflicting modification.
                assertAuthorityRowLocked("""
                    SELECT id
                    FROM company_user
                    WHERE id = ?
                    FOR UPDATE NOWAIT
                    """, fixture.memberId());


                // Verify that the protected primary binding
                // cannot be withdrawn during authorization.
                assertAuthorityRowLocked("""
                    SELECT id
                    FROM user_role
                    WHERE id = ?
                    FOR UPDATE NOWAIT
                    """, fixture.bindingId());
            });


            // The authority transaction has now committed.
            // Its shared row locks must have been released.
            assertEquals(
                    1,
                    owner.queryForList("""
                        SELECT id
                        FROM company
                        WHERE id = ?
                        FOR UPDATE NOWAIT
                        """, foreign).size()
            );

            assertEquals(
                    1,
                    owner.queryForList("""
                        SELECT id
                        FROM company_user
                        WHERE id = ?
                        FOR UPDATE NOWAIT
                        """, fixture.memberId()).size()
            );

            assertEquals(
                    1,
                    owner.queryForList("""
                        SELECT id
                        FROM user_role
                        WHERE id = ?
                        FOR UPDATE NOWAIT
                        """, fixture.bindingId()).size()
            );
        });
    }
    /**
     * Verifies that production authorization rejects
     * invalid company, membership, MFA and primary
     * administrator binding states.
     */
    @Test
    void productionAuthorityRejectsInvalidDatabaseStates() {

        withPrimaryAdmin(fixture -> {

            var authority = productionAuthority();

            var tx = authorityTransaction();


            // Establish that the original fixture is authorized.
            assertNotNull(
                    tx.execute(status ->
                            authority.requireCreationScope())
            );


            // SCENARIO 1:
            // The bank suspends the company's digital access.
            owner.update("""
                UPDATE company
                SET digital_status = 'SUSPENDED'
                WHERE id = ?
                """, foreign);

            assertThrows(
                    AccessDeniedException.class,
                    () -> tx.execute(status ->
                            authority.requireCreationScope())
            );


            // Restore company eligibility before testing
            // another independent authorization condition.
            owner.update("""
                UPDATE company
                SET digital_status = 'ACTIVE'
                WHERE id = ?
                """, foreign);


            // SCENARIO 2:
            // The administrator's membership becomes suspended.
            owner.update("""
                UPDATE company_user
                SET status = 'SUSPENDED'
                WHERE id = ?
                """, fixture.memberId());

            assertThrows(
                    AccessDeniedException.class,
                    () -> tx.execute(status ->
                            authority.requireCreationScope())
            );

            // Restore membership before checking MFA.
            owner.update("""
                UPDATE company_user
                SET status = 'ACTIVE'
                WHERE id = ?
                """, fixture.memberId());


            // SCENARIO 3:
            // Local MFA enrollment is no longer valid.
            owner.update("""
                UPDATE company_user
                SET mfa_status = 'RESET_REQUIRED'
                WHERE id = ?
                """, fixture.memberId());

            assertThrows(
                    AccessDeniedException.class,
                    () -> tx.execute(status ->
                            authority.requireCreationScope())
            );

            // Restore MFA enrollment before checking the role.
            owner.update("""
                UPDATE company_user
                SET mfa_status = 'ENROLLED'
                WHERE id = ?
                """, fixture.memberId());


            // SCENARIO 4:
            // The protected administrator appointment ends.
            owner.update("""
                UPDATE user_role
                SET status = 'ENDED'
                WHERE id = ?
                """, fixture.bindingId());

            assertThrows(
                    AccessDeniedException.class,
                    () -> tx.execute(status ->
                            authority.requireCreationScope())
            );
        });
    }
    /**
     * Verifies that the production authority cannot execute
     * outside an existing Spring-managed transaction.
     */
    @Test
    void productionAuthorityRequiresExistingTransaction() {

        // Retrieve the Spring-managed transactional proxy.
        var authority = productionAuthority();

        // Calling the adapter without an existing transaction
        // must fail before its business method executes.
        assertThrows(
                IllegalTransactionStateException.class,
                authority::requireCreationScope
        );
    }
    /**
     * Verifies that creation authority is denied when a
     * concurrent company suspension commits before the
     * authorization transaction acquires its company lock.
     */
    @Test
    void concurrentCompanySuspensionInvalidatesCreationAuthority() {

        withPrimaryAdmin(fixture -> {

            // Capture the test authentication established
            // by the existing primary administrator fixture.
            var authentication = SecurityContextHolder
                    .getContext()
                    .getAuthentication();

            assertNotNull(authentication);

            var authority = productionAuthority();

            // Communicates the worker's PostgreSQL backend ID
            // to the main test thread.
            var workerPid = new CompletableFuture<Integer>();


            assertDoesNotThrow(() -> {

                try (var executor =
                             Executors.newSingleThreadExecutor()) {

                    Future<?> worker;


                    // CONNECTION A:
                    // Simulates a concurrent company suspension
                    // using the independent test owner connection.
                    try (var suspension =
                                 owner.getDataSource().getConnection()) {

                        suspension.setAutoCommit(false);

                        try {

                            int suspensionPid;

                            // Identify the PostgreSQL connection
                            // holding the suspension transaction.
                            try (var statement =
                                         suspension.createStatement();

                                 var rows = statement.executeQuery(
                                         "SELECT pg_backend_pid()")) {

                                assertTrue(rows.next());

                                suspensionPid = rows.getInt(1);
                            }


                            // Suspend the company but intentionally
                            // leave the update uncommitted.
                            try (var update =
                                         suspension.prepareStatement("""
                                             UPDATE company
                                             SET digital_status = 'SUSPENDED'
                                             WHERE id = ?
                                             """)) {

                                update.setObject(1, foreign);

                                assertEquals(
                                        1,
                                        update.executeUpdate()
                                );
                            }


                            // CONNECTION B:
                            // Attempts to authorize a company
                            // administrator on a separate thread.
                            worker = executor.submit(() -> {

                                // Spring Security authentication is
                                // thread-local. Install the test identity
                                // explicitly on this worker thread.
                                var securityContext =
                                        SecurityContextHolder
                                                .createEmptyContext();

                                securityContext.setAuthentication(
                                        authentication
                                );

                                SecurityContextHolder.setContext(
                                        securityContext
                                );

                                try {

                                    var tx = authorityTransaction();

                                    // Match the member creation
                                    // transaction isolation policy.
                                    tx.setIsolationLevel(
                                            TransactionDefinition
                                                    .ISOLATION_READ_COMMITTED
                                    );

                                    tx.setTimeout(20);


                                    // The production authority must
                                    // reject the operation after the
                                    // suspension transaction commits.
                                    assertThrows(
                                            AccessDeniedException.class,
                                            () -> tx.executeWithoutResult(
                                                    status -> {

                                                        // Bound database lock
                                                        // waiting during testing.
                                                        runtime.execute("""
                                                            SET LOCAL
                                                            lock_timeout = '12s'
                                                            """);

                                                        Integer pid =
                                                                runtime.queryForObject(
                                                                        "SELECT pg_backend_pid()",
                                                                        Integer.class
                                                                );

                                                        workerPid.complete(pid);

                                                        // Execute the actual
                                                        // production authority.
                                                        authority.requireCreationScope();
                                                    })
                                    );

                                } finally {

                                    // Prevent authentication leaking
                                    // into any subsequent worker task.
                                    SecurityContextHolder.clearContext();
                                }
                            });


                            // Wait until the authorization worker
                            // has started its database transaction.
                            int waitingPid = workerPid.get(
                                    5,
                                    TimeUnit.SECONDS
                            );


                            // Confirm that authorization is actually
                            // blocked by the uncommitted suspension.
                            awaitBlockedBy(
                                    waitingPid,
                                    suspensionPid
                            );


                            // Make the company suspension permanent
                            // for this test scenario.
                            suspension.commit();

                        } finally {

                            // Release database locks if the test
                            // encounters an unexpected failure.
                            suspension.rollback();
                        }
                    }


                    // Authorization must finish with the expected
                    // AccessDeniedException assertion satisfied.
                    worker.get(20, TimeUnit.SECONDS);
                }
            });


            // Confirm the company suspension really committed.
            assertEquals(
                    "SUSPENDED",
                    owner.queryForObject("""
                        SELECT digital_status
                        FROM company
                        WHERE id = ?
                        """,
                            String.class,
                            foreign
                    )
            );

            // The existing withPrimaryAdmin() helper restores
            // the company status and removes the test fixtures.
        });
    }
    /**
     * A session may become inactive between initial
     * authentication and completion of a business command.
     *
     * The entire creation transaction must be rolled back.
     */
    @Test
    void inactiveSessionRollsBackMemberAuditAndReceipt() {

        assertCreationRollsBackOnSessionFailure(

                new InvalidBearerTokenException(
                        "Banking session is inactive"
                ),

                "inactive-session-user",

                "inactive-session-key"
        );
    }
    /**
     * Session storage failure must never be interpreted
     * as successful session validation.
     *
     * All uncommitted creation records must be rolled back.
     */
    @Test
    void unavailableSessionStorageRollsBackMemberAuditAndReceipt() {

        assertCreationRollsBackOnSessionFailure(

                MemberCommandException.unavailable(),

                "unavailable-session-user",

                "unavailable-session-key"
        );
    }
    /**
     * An expired receipt must not authorize another mutation.
     *
     * Until controlled receipt cleanup is implemented,
     * an expired key cannot be reused.
     */
    @Test
    void expiredReceiptRejectsReuseWithoutDuplicateWrites() {

        String username = "expired-receipt-user";

        String key = "expired-receipt-key";

        // Create the original member, audit and receipt
        // using the production infrastructure.
        var original = create(username, key);

        // Use the database owner only to prepare an expired
        // receipt condition in the isolated test database.
        int updated = owner.update("""
            UPDATE public.command_receipt
            SET created_at =
                clock_timestamp() - INTERVAL '25 hours'
            WHERE bank_id = ?
              AND company_id = ?
              AND result_ref = ?
              AND route = ?
            """,
                bank,
                company,
                original.id().toString(),
                "POST /api/v1/company/users"
        );

        assertEquals(1, updated);

        // The production shared service must reject
        // reuse of this expired idempotency key.
        MemberCommandException exception = assertThrows(
                MemberCommandException.class,
                () -> create(username, key)
        );

        assertEquals(409, exception.getStatus());

        assertEquals(
                "STATE_CONFLICT",
                exception.getCode()
        );

        // Verify that the original member remains intact.
        assertEquals(
                1,
                count(
                        "company_user",
                        "id",
                        original.id()
                )
        );

        // The rejected retry must not generate another audit.
        assertEquals(
                1,
                count(
                        "audit_log",
                        "target_ref",
                        original.id().toString()
                )
        );

        // The expired receipt remains retained.
        assertEquals(
                1,
                count(
                        "command_receipt",
                        "result_ref",
                        original.id().toString()
                )
        );
    }
    /**
     * Verifies that profile maintenance updates the actual
     * PostgreSQL record, increments the shared version,
     * preserves the epoch and generates correct audit evidence.
     */
    @Test
    void profileUsesSharedVersionAndAtomicAudit() {

        // STEP 1:
        // Create a member through the existing D2.2 service.
        var original = create(
                "d23profile",
                "d23-profile-key"
        );

        assertEquals(1L, original.version());

        UUID correlationId = UUID.randomUUID();


        // STEP 2:
        // Update only the first name and phone number.
        // The omitted last name must remain unchanged.
        var updated = updateProfile(
                original,
                """
                {
                    "firstName": "Ada",
                    "phone": "+12025550123"
                }
                """,
                correlationId
        );


        // STEP 3:
        // Verify the actual application service response.
        assertEquals(original.id(), updated.id());

        assertEquals("Ada", updated.firstName());

        assertEquals(
                original.lastName(),
                updated.lastName()
        );

        assertEquals(
                original.version() + 1,
                updated.version()
        );


        // STEP 4:
        // Independently inspect the committed PostgreSQL record
        // using the migration owner's connection.
        //
        // Do not rely only on the returned Java object.
        var persisted = owner.queryForMap("""
            SELECT
                first_name,
                last_name,
                phone,
                username,
                status,
                version,
                epoch
            FROM company_user
            WHERE id = ?
              AND company_id = ?
            """,
                original.id(),
                company
        );

        assertEquals(
                "Ada",
                persisted.get("first_name")
        );

        assertEquals(
                original.lastName(),
                persisted.get("last_name")
        );

        assertEquals(
                "+12025550123",
                persisted.get("phone")
        );

        assertEquals(
                original.username(),
                persisted.get("username")
        );

        assertEquals(
                original.status(),
                persisted.get("status")
        );

        assertEquals(
                2L,
                ((Number) persisted.get("version"))
                        .longValue()
        );

        // Profile maintenance must not advance the
        // authorization and session generation.
        assertEquals(
                1L,
                ((Number) persisted.get("epoch"))
                        .longValue()
        );


        // STEP 5:
        // Verify exactly one success audit for this request.
        assertEquals(
                1,
                count(
                        "audit_log",
                        "correlation_id",
                        correlationId
                )
        );


        // STEP 6:
        // Verify the actual audit evidence written through
        // AuditPort, AuditWriter and AuditLogRepository.
        //
        // Exact JSONB comparison also ensures that raw names
        // and phone numbers were not included in audit state.
        Boolean correctAudit = owner.queryForObject("""
            SELECT EXISTS (
                SELECT 1
                FROM audit_log
                WHERE correlation_id = ?
                  AND bank_id = ?
                  AND company_id = ?
                  AND target_ref = ?
                  AND actor_ref = 'test-primary'
                  AND action = 'COMPANY_USER_PROFILE_UPDATED'
                  AND target_type = 'COMPANY_USER'
                  AND outcome = 'SUCCESS'
                  AND before_state =
                      '{"version": 1}'::jsonb
                  AND after_state =
                      '{
                          "version": 2,
                          "firstNameChanged": true,
                          "lastNameChanged": false,
                          "phoneChanged": true
                      }'::jsonb
            )
            """,
                Boolean.class,
                correlationId,
                bank,
                company,
                original.id().toString()
        );

        assertEquals(Boolean.TRUE, correctAudit);


        // STEP 7:
        // Profile maintenance uses version-based concurrency,
        // not a new command receipt.
        //
        // The original D2.2 creation receipt must remain intact.
        assertEquals(
                1,
                count(
                        "command_receipt",
                        "result_ref",
                        original.id().toString()
                )
        );


        // STEP 8:
        // Retry with the original member's stale ETag.
        UUID staleCorrelationId = UUID.randomUUID();

        MemberCommandException exception = assertThrows(
                MemberCommandException.class,

                () -> updateProfile(
                        original,
                        "{\"firstName\":\"Old\"}",
                        staleCorrelationId
                )
        );

        assertEquals(412, exception.getStatus());

        assertEquals(
                "PRECONDITION_FAILED",
                exception.getCode()
        );


        // STEP 9:
        // The rejected stale request must not change
        // the committed profile or create a success audit.
        var current = service.detail(original.id());

        assertEquals("Ada", current.firstName());

        assertEquals(2L, current.version());

        assertEquals(
                0,
                count(
                        "audit_log",
                        "correlation_id",
                        staleCorrelationId
                )
        );
    }
    /**
     * Verifies that an administrator cannot modify a member
     * belonging to another company, even when the member ID
     * and its valid ETag are known.
     */
    @Test
    void profileRejectsCrossTenantModification() {

        // STEP 1:
        // Create a member in the currently authorized company.
        var original = create(
                "d23foreign",
                "d23-foreign-key"
        );

        UUID correlationId = UUID.randomUUID();


        // STEP 2:
        // Simulate an administrator belonging to the other
        // company already created by the seed() method.
        CreationScope originalScope = scope.get();

        scope.set(
                new CreationScope(
                        bank,
                        foreign,
                        "foreign-primary"
                )
        );

        try {

            // The target member belongs to the original company,
            // not the administrator's newly selected company.
            MemberCommandException exception = assertThrows(
                    MemberCommandException.class,

                    () -> updateProfile(
                            original,
                            "{\"firstName\":\"Unauthorized\"}",
                            correlationId
                    )
            );

            // Return 404 instead of revealing that a member
            // exists in another tenant.
            assertEquals(404, exception.getStatus());

        } finally {

            // Restore the original test authorization scope.
            scope.set(originalScope);
        }


        // STEP 3:
        // Verify that the target member was not modified.
        var persisted = service.detail(original.id());

        assertEquals(
                original.firstName(),
                persisted.firstName()
        );

        assertEquals(
                original.version(),
                persisted.version()
        );


        // STEP 4:
        // No successful audit evidence may be generated
        // for the rejected cross-tenant modification.
        assertEquals(
                0,
                count(
                        "audit_log",
                        "correlation_id",
                        correlationId
                )
        );
    }
    /**
     * Verifies that protected-field modifications, invalid
     * contact values and no-op requests do not generate
     * database changes or successful audit evidence.
     */
    @Test
    void profileRejectsInvalidAndProtectedChangesWithoutWrites() {

        // Create an actual member in PostgreSQL.
        var original = create(
                "d23protected",
                "d23-protected-key"
        );

        UUID protectedCorrelation = UUID.randomUUID();

        UUID invalidCorrelation = UUID.randomUUID();

        UUID noOpCorrelation = UUID.randomUUID();


        // STEP 1:
        // A valid profile field must not allow a protected
        // lifecycle modification to bypass validation.
        assertThrows(
                AccessDeniedException.class,

                () -> updateProfile(
                        original,
                        """
                        {
                            "firstName": "Unauthorized",
                            "status": "ACTIVE"
                        }
                        """,
                        protectedCorrelation
                )
        );


        // STEP 2:
        // Reject an invalid phone number.
        MemberCommandException invalid = assertThrows(
                MemberCommandException.class,

                () -> updateProfile(
                        original,
                        "{\"phone\":\"12345\"}",
                        invalidCorrelation
                )
        );

        assertEquals(422, invalid.getStatus());


        // STEP 3:
        // Reject an update that contains the existing value.
        // A no-op request must not increment the version.
        MemberCommandException noOp = assertThrows(
                MemberCommandException.class,

                () -> updateProfile(
                        original,
                        "{\"firstName\":\"Emma\"}",
                        noOpCorrelation
                )
        );

        assertEquals(422, noOp.getStatus());


        // STEP 4:
        // Independently verify the committed database state.
        var persisted = owner.queryForMap("""
            SELECT
                first_name,
                last_name,
                phone,
                status,
                version,
                epoch
            FROM company_user
            WHERE id = ?
              AND company_id = ?
            """,
                original.id(),
                company
        );

        assertEquals(
                original.firstName(),
                persisted.get("first_name")
        );

        assertEquals(
                original.lastName(),
                persisted.get("last_name")
        );

        assertNull(persisted.get("phone"));

        assertEquals(
                original.status(),
                persisted.get("status")
        );

        assertEquals(
                original.version(),
                ((Number) persisted.get("version"))
                        .longValue()
        );

        assertEquals(
                1L,
                ((Number) persisted.get("epoch"))
                        .longValue()
        );


        // STEP 5:
        // None of the rejected operations may produce
        // successful profile-maintenance audit records.
        for (UUID correlationId : List.of(
                protectedCorrelation,
                invalidCorrelation,
                noOpCorrelation
        )) {

            assertEquals(
                    0,
                    count(
                            "audit_log",
                            "correlation_id",
                            correlationId
                    )
            );
        }
    }

    /**
     * Executes profile maintenance through the real Spring-managed
     * application service, including its transaction proxy.
     *
     * The member's current version is used to construct If-Match.
     */
    private CompanyUserSummary updateProfile(
            CompanyUserSummary member,
            String body,
            UUID correlationId
    ) {

        // Obtain the actual Spring-managed service.
        // Do not instantiate ProfileService manually.
        ProfileService profileService =
                context.getBean(ProfileService.class);

        return profileService.update(
                member.id(),
                List.of(
                        ProfilePatch.tag(
                                member.id(),
                                member.version()
                        )
                ),
                body,
                correlationId
        );
    }
    /**
     * Executes a profile update in an independent database transaction.
     *
     * Both worker transactions must load the same entity version
     * before either worker attempts to modify it.
     */
    private int concurrentProfileUpdate(
            CompanyUserSummary original,
            String body,
            UUID correlationId,
            CyclicBarrier barrier
    ) {

        var transaction = authorityTransaction();

        // Prevent indefinitely waiting database transactions.
        transaction.setTimeout(15);

        try {

            return transaction.execute(transactionStatus -> {

                var repository = context.getBean(
                        CompanyUserRepository.class
                );

                // Load the entity into this transaction's
                // persistence context before synchronizing.
                var member = repository.findByIdAndCompanyId(
                        original.id(),
                        company
                ).orElseThrow();

                assertEquals(
                        original.version(),
                        member.getVersion()
                );

                // Both transactions must observe the same version.
                // This prevents the test from becoming merely
                // two sequential profile updates.
                try {

                    barrier.await(10, TimeUnit.SECONDS);

                } catch (InterruptedException exception) {

                    Thread.currentThread().interrupt();

                    throw new IllegalStateException(
                            "Concurrent profile test interrupted",
                            exception
                    );

                } catch (Exception exception) {

                    throw new IllegalStateException(
                            "Concurrent profile synchronization failed",
                            exception
                    );
                }

                // Join the current transaction and execute
                // the actual Spring-managed profile service.
                updateProfile(
                        original,
                        body,
                        correlationId
                );

                return 200;
            });

        } catch (MemberCommandException exception) {

            // Catch outside the transaction so the failed
            // transaction is rolled back before returning.
            if (exception.getStatus() == 412) {
                return 412;
            }

            throw exception;
        }
    }
    /**
     * Verifies that a real audit persistence failure rolls back
     * an already flushed company user profile modification.
     */
    @Test
    void profileAuditFailureRollsBackProfileUpdate() {

        var original = create(
                "d23auditfailure",
                "d23-audit-failure-key"
        );

        UUID correlationId = UUID.randomUUID();

        // Generate a unique, safe SQL identifier for this test.
        String constraintName = "d23_audit_failure_"
                + correlationId.toString().replace("-", "");

        // Capture committed database state before modification.
        var before = owner.queryForMap("""
            SELECT first_name, last_name, phone,
                   version, epoch, updated_at
            FROM company_user
            WHERE id = ?
            """,
                original.id()
        );

        try {

            // Install a temporary constraint in the isolated
            // integration-test database.
            //
            // NOT VALID avoids validating existing records,
            // but PostgreSQL still checks new inserts.
            owner.execute("""
                ALTER TABLE public.audit_log
                ADD CONSTRAINT %s
                CHECK (correlation_id <> '%s'::uuid)
                NOT VALID
                """.formatted(
                            constraintName,
                            correlationId
                    )
            );

            // The real profile service must reach audit insertion
            // after successfully flushing the member update.
            var failure = assertThrows(
                    DataIntegrityViolationException.class,

                    () -> updateProfile(
                            original,
                            "{\"firstName\":\"Rollback\"}",
                            correlationId
                    )
            );

            // Verify that PostgreSQL rejected the audit insert
            // because of the deliberately installed constraint.
            var sqlFailure = assertInstanceOf(
                    java.sql.SQLException.class,
                    failure.getMostSpecificCause()
            );

            assertEquals(
                    "23514",
                    sqlFailure.getSQLState()
            );

            assertTrue(
                    sqlFailure.getMessage()
                            .contains(constraintName)
            );

            // Inspect committed state using a separate connection.
            var after = owner.queryForMap("""
                SELECT first_name, last_name, phone,
                       version, epoch, updated_at
                FROM company_user
                WHERE id = ?
                """,
                    original.id()
            );

            // Every affected field, including version and timestamp,
            // must retain its original committed value.
            assertEquals(before, after);

            // No successful profile audit may remain.
            assertEquals(
                    0,
                    count(
                            "audit_log",
                            "correlation_id",
                            correlationId
                    )
            );

        } finally {

            // Always remove the test-only constraint.
            // Never leave temporary failure conditions behind.
            owner.execute("""
                ALTER TABLE public.audit_log
                DROP CONSTRAINT IF EXISTS %s
                """.formatted(constraintName)
            );
        }
    }

    /**
     * Verifies that two transactions cannot successfully overwrite
     * the same company user version.
     */
    @Test
    void concurrentProfileUpdatesAllowOnlyOneWinner()
            throws Exception {

        var original = create(
                "d23concurrent",
                "d23-concurrent-key"
        );

        UUID firstCorrelation = UUID.randomUUID();

        UUID secondCorrelation = UUID.randomUUID();

        // Synchronize both independent transactions after
        // they have loaded the original entity version.
        var barrier = new CyclicBarrier(2);

        int firstStatus;

        int secondStatus;

        try (var executor = Executors.newFixedThreadPool(2)) {

            var first = executor.submit(() ->
                    concurrentProfileUpdate(
                            original,
                            "{\"firstName\":\"Alice\"}",
                            firstCorrelation,
                            barrier
                    )
            );

            var second = executor.submit(() ->
                    concurrentProfileUpdate(
                            original,
                            "{\"firstName\":\"Bob\"}",
                            secondCorrelation,
                            barrier
                    )
            );

            firstStatus = first.get(25, TimeUnit.SECONDS);

            secondStatus = second.get(25, TimeUnit.SECONDS);
        }

        // Exactly one transaction must succeed.
        var results = List.of(firstStatus, secondStatus);

        assertTrue(results.contains(200));

        assertTrue(results.contains(412));

        // Identify the transaction that successfully committed.
        boolean firstWon = firstStatus == 200;

        UUID winningCorrelation = firstWon
                ? firstCorrelation
                : secondCorrelation;

        UUID losingCorrelation = firstWon
                ? secondCorrelation
                : firstCorrelation;

        String expectedName = firstWon
                ? "Alice"
                : "Bob";

        // Independently retrieve the committed database state.
        var persisted = service.detail(original.id());

        assertEquals(expectedName, persisted.firstName());

        // The version must increase exactly once.
        assertEquals(
                original.version() + 1,
                persisted.version()
        );

        // Ordinary profile maintenance must preserve epoch.
        assertEquals(
                1L,
                owner.queryForObject("""
                    SELECT epoch
                    FROM company_user
                    WHERE id = ?
                    """,
                        Long.class,
                        original.id()
                )
        );

        // Only the winning transaction may produce success evidence.
        assertEquals(
                1,
                count(
                        "audit_log",
                        "correlation_id",
                        winningCorrelation
                )
        );

        assertEquals(
                0,
                count(
                        "audit_log",
                        "correlation_id",
                        losingCorrelation
                )
        );
    }
    /**
     * Verifies rollback when session validation fails after
     * profile persistence and successful audit insertion.
     */
    private void assertProfileRollsBackOnSessionFailure(
            RuntimeException failure,
            String username,
            String key
    ) {

        // Create the original member before enabling
        // session failure simulation.
        var original = create(username, key);

        UUID correlationId = UUID.randomUUID();

        var before = owner.queryForMap("""
            SELECT first_name, last_name, phone,
                   version, epoch, updated_at
            FROM company_user
            WHERE id = ?
            """,
                original.id()
        );

        // Remove interactions recorded by the creation operation.
        reset(sessionActivity);

        doAnswer(invocation -> {

            // Session activity must execute while the profile
            // database transaction is still active.
            assertTrue(
                    TransactionSynchronizationManager
                            .isActualTransactionActive()
            );

            // The runtime JdbcTemplate participates in the
            // current transaction and can see uncommitted writes.
            assertEquals(
                    "Rollback",
                    runtime.queryForObject("""
                        SELECT first_name
                        FROM company_user
                        WHERE id = ?
                        """,
                            String.class,
                            original.id()
                    )
            );

            // Confirm Hibernate has already incremented the version.
            assertEquals(
                    original.version() + 1,
                    runtime.queryForObject("""
                        SELECT version
                        FROM company_user
                        WHERE id = ?
                        """,
                            Long.class,
                            original.id()
                    )
            );

            // Confirm successful audit evidence has already
            // been inserted inside this same transaction.
            assertEquals(
                    1,
                    runtime.queryForObject("""
                        SELECT count(*)
                        FROM audit_log
                        WHERE correlation_id = ?
                        """,
                            Integer.class,
                            correlationId
                    )
            );

            // Simulate session failure after both database writes.
            throw failure;

        }).when(sessionActivity).recordCreationActivity();

        try {

            var exception = assertThrows(
                    failure.getClass(),

                    () -> updateProfile(
                            original,
                            "{\"firstName\":\"Rollback\"}",
                            correlationId
                    )
            );

            // The service must propagate the failure.
            assertSame(failure, exception);

            verify(sessionActivity, times(1))
                    .recordCreationActivity();

            // Read committed state from a separate connection
            // after the failed transaction has rolled back.
            var after = owner.queryForMap("""
                SELECT first_name, last_name, phone,
                       version, epoch, updated_at
                FROM company_user
                WHERE id = ?
                """,
                    original.id()
            );

            assertEquals(before, after);

            // The uncommitted success audit must also disappear.
            assertEquals(
                    0,
                    count(
                            "audit_log",
                            "correlation_id",
                            correlationId
                    )
            );

            // The original D2.2 creation receipt is unaffected.
            assertEquals(
                    1,
                    count(
                            "command_receipt",
                            "result_ref",
                            original.id().toString()
                    )
            );

        } finally {

            // Restore normal behaviour for subsequent tests.
            reset(sessionActivity);
        }
    }
    /**
     * A Redis dependency failure must never result in a
     * successfully committed profile modification.
     */
    @Test
    void unavailableSessionStorageRollsBackProfileAndAudit() {

        assertProfileRollsBackOnSessionFailure(

                MemberCommandException.unavailable(),

                "d23unavailable",
                "d23-unavailable-key"
        );
    }
    /**
     * Verifies that a real primary company administrator can
     * edit their own permitted contact profile fields without
     * changing their protected authorization binding.
     */
    @Test
    void primaryAdministratorCanEditOwnContactProfile() {

        // Reuse the existing fixture that creates an ACTIVE
        // administrator, protected primary role and JWT identity.
        withPrimaryAdmin(fixture -> {

            UUID memberId = fixture.memberId();

            UUID correlationId = UUID.randomUUID();

            // Capture identity and authorization state before editing.
            var before = owner.queryForMap("""
                SELECT first_name, last_name, username,
                       email, identity_issuer, subject_ref,
                       status, mfa_status, version, epoch
                FROM company_user
                WHERE id = ?
                """,
                    memberId
            );

            var bindingBefore = owner.queryForMap("""
                SELECT *
                FROM user_role
                WHERE id = ?
                """,
                    fixture.bindingId()
            );

            long originalVersion =
                    ((Number) before.get("version"))
                            .longValue();

            // Enable the real production authorization adapter.
            useProductionAuthority.set(true);

            try {

                ProfileService profileService =
                        context.getBean(ProfileService.class);

                // Execute self-edit through the actual transactional
                // application service and production authority.
                var updated = profileService.update(

                        memberId,

                        List.of(
                                ProfilePatch.tag(
                                        memberId,
                                        originalVersion
                                )
                        ),

                        """
                        {
                            "firstName": "UpdatedAdmin",
                            "phone": "+12025550123"
                        }
                        """,

                        correlationId
                );

                assertEquals(
                        memberId,
                        updated.id()
                );

                assertEquals(
                        "UpdatedAdmin",
                        updated.firstName()
                );

                assertEquals(
                        originalVersion + 1,
                        updated.version()
                );

                // Independently verify committed profile data.
                var after = owner.queryForMap("""
                    SELECT first_name, last_name, phone,
                           username, email, identity_issuer,
                           subject_ref, status, mfa_status,
                           version, epoch
                    FROM company_user
                    WHERE id = ?
                    """,
                        memberId
                );

                assertEquals(
                        "UpdatedAdmin",
                        after.get("first_name")
                );

                assertEquals(
                        "+12025550123",
                        after.get("phone")
                );

                // All identity, lifecycle and authorization-related
                // fields must remain unchanged during self-edit.
                for (String field : List.of(
                        "last_name",
                        "username",
                        "email",
                        "identity_issuer",
                        "subject_ref",
                        "status",
                        "mfa_status",
                        "epoch"
                )) {

                    assertEquals(
                            before.get(field),
                            after.get(field),
                            field
                    );
                }

                // The protected primary administrator binding
                // must remain exactly as it was before editing.
                var bindingAfter = owner.queryForMap("""
                    SELECT *
                    FROM user_role
                    WHERE id = ?
                    """,
                        fixture.bindingId()
                );

                assertEquals(
                        bindingBefore,
                        bindingAfter
                );

                // Self-edit audit evidence must identify the
                // authenticated administrator as both actor and target.
                assertEquals(
                        1,
                        owner.queryForObject("""
                            SELECT count(*)
                            FROM audit_log
                            WHERE correlation_id = ?
                              AND bank_id = ?
                              AND company_id = ?
                              AND actor_ref = ?
                              AND target_ref = ?
                              AND action =
                                  'COMPANY_USER_PROFILE_UPDATED'
                              AND outcome = 'SUCCESS'
                            """,
                                Integer.class,
                                correlationId,
                                bank,
                                foreign,
                                memberId.toString(),
                                memberId.toString()
                        )
                );

            } finally {

                // Restore the normal test authorization adapter,
                // even if the profile update or an assertion fails.
                useProductionAuthority.set(false);

                // TEST FIXTURE CLEANUP ONLY:
                // The temporary administrator is removed by withPrimaryAdmin().
                // Remove the profile audit generated by this specific test first
                // so that it cannot contaminate subsequent rollback tests.
                owner.update("""
        DELETE FROM audit_log
        WHERE correlation_id = ?
          AND bank_id = ?
          AND company_id = ?
          AND target_ref = ?
          AND action = 'COMPANY_USER_PROFILE_UPDATED'
        """,
                        correlationId,
                        bank,
                        foreign,
                        memberId.toString()
                );
            }
        });
    }
    /**
     * Verifies concurrent profile maintenance when the target
     * member is also the authenticated primary administrator.
     *
     * Unlike ordinary member concurrency tests, this scenario
     * exercises the actual production authorization row locks.
     */
    @Test
    void concurrentAdministratorSelfEditRejectsStaleVersion() {

        withPrimaryAdmin(fixture -> {

            UUID memberId = fixture.memberId();

            UUID firstCorrelation = UUID.randomUUID();
            UUID secondCorrelation = UUID.randomUUID();

            // Capture the same authenticated administrator
            // for both independent request transactions.
            var authentication = SecurityContextHolder
                    .getContext()
                    .getAuthentication();

            assertNotNull(authentication);

            long originalVersion = owner.queryForObject("""
            SELECT version
            FROM company_user
            WHERE id = ?
            """,
                    Long.class,
                    memberId
            );

            String originalTag =
                    ProfilePatch.tag(memberId, originalVersion);

            ProfileService profileService =
                    context.getBean(ProfileService.class);

            // Exercise real database-backed authorization.
            useProductionAuthority.set(true);

            try {

                assertDoesNotThrow(() -> {

                    try (var executor =
                                 Executors.newSingleThreadExecutor()) {

                        var firstTransaction =
                                authorityTransaction();

                        firstTransaction.setTimeout(25);

                        var workerPid =
                                new CompletableFuture<Integer>();

                        // TRANSACTION A:
                        // Acquire the production authorization locks
                        // before allowing the competing request to run.
                        Future<Integer> second = firstTransaction.execute(
                                status -> {

                                    runtime.execute("""
                                    SET LOCAL lock_timeout = '12s'
                                    """);

                                    productionAuthority()
                                            .requireCreationScope();

                                    int firstPid = runtime.queryForObject(
                                            "SELECT pg_backend_pid()",
                                            Integer.class
                                    );

                                    // TRANSACTION B:
                                    // Execute the competing profile update
                                    // on a separate worker thread.
                                    var worker = executor.submit(() -> {

                                        // Authentication is thread-local.
                                        // Explicitly establish it here.
                                        var securityContext =
                                                SecurityContextHolder
                                                        .createEmptyContext();

                                        securityContext.setAuthentication(
                                                authentication
                                        );

                                        SecurityContextHolder.setContext(
                                                securityContext
                                        );

                                        try {

                                            var secondTransaction =
                                                    authorityTransaction();

                                            secondTransaction.setTimeout(25);

                                            return secondTransaction.execute(
                                                    secondStatus -> {

                                                        runtime.execute("""
                                                        SET LOCAL
                                                        lock_timeout = '12s'
                                                        """);

                                                        workerPid.complete(
                                                                runtime.queryForObject(
                                                                        "SELECT pg_backend_pid()",
                                                                        Integer.class
                                                                )
                                                        );

                                                        profileService.update(
                                                                memberId,
                                                                List.of(originalTag),
                                                                """
                                                                {"firstName":"Bob"}
                                                                """,
                                                                secondCorrelation
                                                        );

                                                        return 200;
                                                    }
                                            );

                                        } catch (MemberCommandException exception) {

                                            // The competing request should
                                            // fail with a stale precondition.
                                            if (exception.getStatus() == 412) {
                                                return 412;
                                            }

                                            throw exception;

                                        } finally {

                                            SecurityContextHolder.clearContext();
                                        }
                                    });

                                    // Confirm actual lock contention rather
                                    // than relying on arbitrary sleep times.
                                    assertDoesNotThrow(() ->
                                            awaitBlockedBy(
                                                    workerPid.get(
                                                            5,
                                                            TimeUnit.SECONDS
                                                    ),
                                                    firstPid
                                            )
                                    );

                                    // Attempt the first administrator's
                                    // profile update while B is waiting.
                                    profileService.update(
                                            memberId,
                                            List.of(originalTag),
                                            """
                                            {"firstName":"Alice"}
                                            """,
                                            firstCorrelation
                                    );

                                    return worker;
                                }
                        );

                        // Transaction A has committed at this point.
                        // The competing request must now reject v1.
                        assertEquals(
                                412,
                                second.get(30, TimeUnit.SECONDS)
                        );
                    }
                });

                // Exactly one profile modification must persist.
                var persisted = owner.queryForMap("""
                SELECT first_name, version, epoch
                FROM company_user
                WHERE id = ?
                """,
                        memberId
                );

                assertEquals(
                        "Alice",
                        persisted.get("first_name")
                );

                assertEquals(
                        originalVersion + 1,
                        ((Number) persisted.get("version")).longValue()
                );

                // Contact profile editing must not advance epoch.
                assertEquals(
                        1L,
                        ((Number) persisted.get("epoch")).longValue()
                );

                // Only the successful transaction may produce
                // a committed success audit record.
                assertEquals(
                        1,
                        count(
                                "audit_log",
                                "correlation_id",
                                firstCorrelation
                        )
                );

                assertEquals(
                        0,
                        count(
                                "audit_log",
                                "correlation_id",
                                secondCorrelation
                        )
                );

            } finally {

                useProductionAuthority.set(false);

                // TEST FIXTURE CLEANUP ONLY:
                // Remove audit evidence belonging exclusively
                // to these temporary integration-test operations.
                owner.update("""
                DELETE FROM audit_log
                WHERE bank_id = ?
                  AND company_id = ?
                  AND target_ref = ?
                  AND correlation_id IN (?, ?)
                  AND action = 'COMPANY_USER_PROFILE_UPDATED'
                """,
                        bank,
                        foreign,
                        memberId.toString(),
                        firstCorrelation,
                        secondCorrelation
                );
            }
        });
    }

}