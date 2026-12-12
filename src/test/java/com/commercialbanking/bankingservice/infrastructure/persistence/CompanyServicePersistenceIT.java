package com.commercialbanking.bankingservice.infrastructure.persistence;

import com.commercialbanking.bankingservice.application.CompanyServiceCreationService;
import com.commercialbanking.bankingservice.application.CompanyServiceCreationResult;
import com.commercialbanking.bankingservice.application.CompanyServiceProvisioningCommand;

import com.commercialbanking.audit.infrastructure.persistence.AuditLogRepository;

import com.commercialbanking.common.idempotency.CommandReceiptRepository;
import com.commercialbanking.common.idempotency.IdempotencyConflictException;

import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.AopTestUtils;
import org.springframework.dao.DataAccessResourceFailureException;
import com.commercialbanking.bankingservice.application.CompanyServiceMaintenanceService;
import com.commercialbanking.bankingservice.application.CompanyServiceMaintenanceCommand;
import com.commercialbanking.bankingservice.application.CompanyServiceMaintenanceResult;
import com.commercialbanking.bankingservice.application.CompanyServiceNoChangeException;

import jakarta.persistence.OptimisticLockException;

import java.util.concurrent.ExecutionException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.mockito.Mockito.*;
import com.commercialbanking.bankingservice.domain.CompanyService;
import com.commercialbanking.bankingservice.domain.CompanyServiceStatus;

import jakarta.persistence.EntityManager;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import com.commercialbanking.bank.application.BankActor;
import com.commercialbanking.bank.application.CompanyProvisioningFacade;
import com.commercialbanking.bank.application.UnauthorizedBankAdminException;
import com.commercialbanking.bankingservice.application.CompanyServiceListingService;
import com.commercialbanking.bankingservice.application.CompanyServiceCursor;
import com.commercialbanking.bankingservice.application.CompanyServiceQueryException;
import com.commercialbanking.bankingservice.domain.policy.CompanyServicePolicyException;

import com.commercialbanking.bankingservice.application.CompanyServiceProvisioningGuard;
import com.commercialbanking.bankingservice.domain.BankServiceStatus;
import com.commercialbanking.bankingservice.domain.policy.CompanyServicePolicyException;

import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import org.springframework.transaction.TransactionDefinition;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import org.springframework.core.env.Environment;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;

import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * PostgreSQL integration tests for company service
 * provisioning persistence.
 *
 * Uses the existing Flyway schema and restricted
 * banking_app runtime database role.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT
)
@ActiveProfiles("integration")
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:postgresql://127.0.0.1:5434/banking_test",
        "spring.datasource.username=banking_app",
        "spring.datasource.password=${TEST_DB_PASSWORD}",
        "spring.flyway.url=jdbc:postgresql://127.0.0.1:5434/banking_test",
        "spring.flyway.user=banking_owner",
        "spring.flyway.password=${TEST_DB_OWNER_PASSWORD}",
        "spring.jpa.hibernate.ddl-auto=validate",
        "spring.flyway.clean-disabled=true",
        "spring.sql.init.mode=never"
})
class CompanyServicePersistenceIT {

    private static final String TEST_URL =
            "jdbc:postgresql://127.0.0.1:5434/banking_test";

    private static final String ACTOR =
            "p6-company-service-it";

    private static final String REASON =
            "Approved test service provisioning";

    private static final Instant CREATED =
            Instant.parse("2026-12-11T06:00:00Z");

    private static final Instant CHANGED =
            CREATED.plusSeconds(60);

    private static final Instant RESTORED =
            CREATED.plusSeconds(120);

    @Autowired
    private CompanyServiceRepository repository;

    @Autowired
    private CompanyServiceMaintenanceService maintenanceService;

    @Autowired
    private CompanyServiceCreationService creationService;

    @MockitoSpyBean
    private AuditLogRepository creationAuditRepository;

    @MockitoSpyBean
    private CommandReceiptRepository creationReceiptRepository;

    @Autowired
    private EntityManager entityManager;

    @Autowired
    private JdbcTemplate runtimeJdbc;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private Environment environment;

    @Autowired
    private CompanyServiceProvisioningGuard provisioningGuard;

    @Autowired
    private CompanyProvisioningFacade companyFacade;
    @Autowired
    private CompanyServiceListingService listingService;

    private UUID provisioningAdminId;

    private String provisioningAdminSubject;

    private boolean committedProvisioningFixtures;

    private JdbcTemplate ownerJdbc;

    private TransactionTemplate ownerTransaction;

    private UUID bankId;
    private UUID foreignBankId;

    private UUID companyId;
    private UUID otherCompanyId;
    private UUID foreignCompanyId;

    private UUID serviceId;
    private UUID otherServiceId;
    private UUID foreignServiceId;

    private boolean seeded;

    // ==================================================
    // Isolated test fixtures
    // ==================================================

    @BeforeEach
    void createFixtures() {

        /*
         * Safety guard: never create fixtures against
         * the development or production database.
         */
        assertEquals(
                TEST_URL,
                environment.getRequiredProperty(
                        "spring.datasource.url"
                )
        );

        verifyDatabase(runtimeJdbc, "banking_app");

        DriverManagerDataSource ownerDataSource =
                new DriverManagerDataSource();

        ownerDataSource.setUrl(TEST_URL);
        ownerDataSource.setUsername("banking_owner");

        ownerDataSource.setPassword(
                environment.getRequiredProperty(
                        "TEST_DB_OWNER_PASSWORD"
                )
        );

        ownerJdbc = new JdbcTemplate(ownerDataSource);

        ownerTransaction = new TransactionTemplate(
                new DataSourceTransactionManager(ownerDataSource)
        );

        verifyDatabase(ownerJdbc, "banking_owner");

        bankId = UUID.randomUUID();
        foreignBankId = UUID.randomUUID();

        companyId = UUID.randomUUID();
        otherCompanyId = UUID.randomUUID();
        foreignCompanyId = UUID.randomUUID();

        serviceId = UUID.randomUUID();
        otherServiceId = UUID.randomUUID();
        foreignServiceId = UUID.randomUUID();

        /*
         * Only bank-root creation requires the owner role.
         * Both synthetic banks are committed atomically.
         */
        ownerTransaction.executeWithoutResult(status -> {
            insertBank(bankId);
            insertBank(foreignBankId);
        });

        seeded = true;
    }
    /**
     * Creates a provisioning fixture with a deterministic ID.
     *
     * Fixed identifiers allow us to verify PostgreSQL UUID
     * ordering rather than relying on randomly generated IDs.
     */
    private CompanyService persistListingFixture(
            UUID id,
            UUID ownerBankId,
            UUID targetCompanyId,
            UUID targetServiceId,
            boolean suspended
    ) {

        CompanyService record = CompanyService.create(
                id,
                ownerBankId,
                targetCompanyId,
                targetServiceId,
                ACTOR,
                REASON,
                CREATED
        );

        record = repository.saveAndFlush(record);

        if (suspended) {

            record.suspend(
                    "Approved pagination test suspension",
                    CHANGED
            );

            record = repository.saveAndFlush(record);
        }

        return record;
    }
    /**
     * Creates committed synthetic parents for multi-transaction
     * provisioning tests.
     *
     * The bank roots are already created by @BeforeEach.
     *
     * Only the administrator fixture requires owner privileges.
     * Normal company, service and permission associations
     * are inserted using the restricted banking_app role.
     */
    private BankActor prepareCommittedProvisioningFixtures() {

        verifyDatabase(runtimeJdbc, "banking_app");

        verifyDatabase(ownerJdbc, "banking_owner");

        provisioningAdminId = UUID.randomUUID();

        provisioningAdminSubject =
                "p6-company-service-admin-" + provisioningAdminId;

        String issuer = environment.getRequiredProperty(
                "app.identity.bank-staff.issuer-uri"
        );

        /*
         * Mark fixtures before beginning setup so cleanup
         * also covers partially completed initialization.
         */
        committedProvisioningFixtures = true;

        ownerTransaction.executeWithoutResult(status -> {

            int inserted = ownerJdbc.update("""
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
                    'P6 Provisioning Test Administrator',
                    'ACTIVE',
                    ?, ?, 1
                )
                """,
                    provisioningAdminId,
                    bankId,
                    issuer,
                    provisioningAdminSubject,
                    Timestamp.from(CREATED),
                    Timestamp.from(CREATED)
            );

            assertEquals(1, inserted);
        });

        newReadCommittedTransaction()
                .executeWithoutResult(status -> {

                    insertCompany(companyId, bankId);

                    insertCompany(
                            foreignCompanyId,
                            foreignBankId
                    );

                    insertService(
                            serviceId,
                            bankId,
                            "STATEMENTS"
                    );

                    /*
                     * Reuse the fixed permission catalog.
                     *
                     * Do not modify the globally seeded
                     * permission definitions.
                     */
                    insertServicePermission(
                            "STATEMENTS.VIEW"
                    );

                    insertServicePermission(
                            "STATEMENTS.DOWNLOAD"
                    );
                });

        return new BankActor(
                bankId,
                provisioningAdminId
        );
    }

    /**
     * Creates a valid service/action association using
     * the existing Flyway V2 permission catalog.
     */
    private void insertServicePermission(
            String permissionCode
    ) {

        int inserted = runtimeJdbc.update("""
            INSERT INTO public.service_permission (
                id,
                bank_id,
                service_id,
                permission_id,
                version
            )
            SELECT ?, ?, ?, p.id, 1
            FROM public.permission p
            WHERE p.permission_code = ?
              AND p.scope = 'ACCOUNT'
            """,
                UUID.randomUUID(),
                bankId,
                serviceId,
                permissionCode
        );

        assertEquals(
                1,
                inserted,
                "Required fixed permission must exist"
        );
    }

    /**
     * Each transaction uses READ_COMMITTED isolation.
     *
     * REQUIRES_NEW allows the tests to create a second,
     * independent database transaction while another
     * transaction retains its parent locks.
     */
    private TransactionTemplate newReadCommittedTransaction() {

        TransactionTemplate transaction =
                new TransactionTemplate(transactionManager);

        transaction.setPropagationBehavior(
                TransactionDefinition.PROPAGATION_REQUIRES_NEW
        );

        transaction.setIsolationLevel(
                TransactionDefinition.ISOLATION_READ_COMMITTED
        );

        transaction.setTimeout(30);

        return transaction;
    }

    @AfterEach
    void cleanFixtures() {

        if (!seeded) {
            return;
        }

        verifyDatabase(ownerJdbc, "banking_owner");

        ownerTransaction.executeWithoutResult(status -> {

            /*
             * Remove committed child fixtures first.
             * Earlier rollback-only tests have no
             * committed children to remove.
             */
            cleanCommittedProvisioningFixtures();

            int deleted = ownerJdbc.update("""
                DELETE FROM public.bank
                WHERE id IN (?, ?)
                  AND created_by = ?
                """,
                    bankId,
                    foreignBankId,
                    ACTOR
            );

            assertEquals(2, deleted);
        });

        seeded = false;

        committedProvisioningFixtures = false;
    }
    /**
     * Verifies the actual database failure through
     * Spring and Hibernate exception wrappers.
     */
    private void assertSqlState(
            Throwable failure,
            String expectedSqlState
    ) {

        Throwable current = failure;

        while (current != null) {

            if (current instanceof SQLException sqlException
                    && expectedSqlState.equals(
                    sqlException.getSQLState()
            )) {

                return;
            }

            current = current.getCause();
        }

        fail(
                "Expected PostgreSQL SQLState: "
                        + expectedSqlState,
                failure
        );
    }

    /**
     * Counts the exact provisioning pair belonging
     * to this test's synthetic bank and company.
     */
    private int countProvisioningPair() {

        return runtimeJdbc.queryForObject("""
            SELECT COUNT(*)
            FROM public.company_service
            WHERE bank_id = ?
              AND company_id = ?
              AND service_id = ?
            """,
                Integer.class,
                bankId,
                companyId,
                serviceId
        );
    }

    private void verifyDatabase(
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
     * Establishes a synthetic authenticated principal for
     * application-layer integration testing.
     *
     * This does not bypass the local administrator authority
     * check: the actual guard still verifies the administrator
     * against PostgreSQL.
     *
     * JWT signature, MFA and HTTP authentication remain
     * covered by the existing security integration tests.
     */
    private void withProvisioningAuthentication(
            Runnable work
    ) {

        var previousContext =
                SecurityContextHolder.getContext();

        try {

            String issuer = environment.getRequiredProperty(
                    "app.identity.bank-staff.issuer-uri"
            );

            Instant now = Instant.now();

            Jwt jwt = Jwt.withTokenValue(
                            "p6-company-service-integration-test"
                    )
                    .header("alg", "RS256")
                    .issuer(issuer)
                    .subject(provisioningAdminSubject)
                    .issuedAt(now)
                    .expiresAt(now.plusSeconds(300))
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

            work.run();

        } finally {

            /*
             * Never leak synthetic authentication into
             * subsequent integration tests.
             */
            SecurityContextHolder.setContext(previousContext);
        }
    }
    /**
     * Removes only the committed synthetic fixtures
     * owned by the current integration test.
     *
     * Called inside the existing owner cleanup transaction.
     *
     * Never delete global reference permissions or
     * unrelated company/service records.
     */
    private void cleanCommittedProvisioningFixtures() {

        if (!committedProvisioningFixtures) {
            return;
        }

        /*
         * Remove only records belonging to this test's
         * generated bank/company fixture.
         *
         * Audit and receipt deletion is permitted here
         * exclusively through the integration database owner.
         */
        ownerJdbc.update("""
        DELETE FROM public.command_receipt
        WHERE bank_id = ?
          AND company_id = ?
          AND route = ?
        """,
                bankId,
                companyId,
                "POST /api/v1/bank/companies/{companyId}/services"
        );

        /*
         * Remove creation and maintenance audit evidence
         * belonging exclusively to the current test fixture.
         *
         * Production audit records remain append-only.
         * This deletion is restricted to integration fixtures.
         */
        ownerJdbc.update("""
        DELETE FROM public.audit_log
        WHERE bank_id = ?
          AND company_id = ?
          AND target_type = 'COMPANY_SERVICE'
          AND action IN (
              'COMPANY_SERVICE.CREATE',
              'COMPANY_SERVICE.SUSPEND',
              'COMPANY_SERVICE.RESTORE'
          )
        """,
                bankId,
                companyId
        );


        /*
         * Remove provisioning records belonging exclusively
         * to the current synthetic bank and company fixtures.
         *
         * Production creation uses the authenticated Bank Admin
         * reference as created_by, so filtering by the original
         * fixture actor would leave committed records behind.
         */
        ownerJdbc.update("""
        DELETE FROM public.company_service cs
        WHERE cs.bank_id IN (?, ?)
          AND EXISTS (
              SELECT 1
              FROM public.company c
              JOIN public.bank b
                ON b.id = c.bank_id
              WHERE c.id = cs.company_id
                AND c.bank_id = cs.bank_id
                AND c.created_by = ?
                AND b.created_by = ?
          )
        """,
                bankId,
                foreignBankId,
                ACTOR,
                ACTOR
        );

        ownerJdbc.update("""
            DELETE FROM public.service_permission
            WHERE bank_id = ?
              AND service_id = ?
            """,
                bankId,
                serviceId
        );

        ownerJdbc.update("""
            DELETE FROM public.company_address
            WHERE company_id IN (
                SELECT id
                FROM public.company
                WHERE id IN (?, ?)
                  AND created_by = ?
                  AND bank_id IN (?, ?)
            )
            """,
                companyId,
                foreignCompanyId,
                ACTOR,
                bankId,
                foreignBankId
        );

        ownerJdbc.update("""
            DELETE FROM public.company
            WHERE id IN (?, ?)
              AND bank_id IN (?, ?)
              AND created_by = ?
            """,
                companyId,
                foreignCompanyId,
                bankId,
                foreignBankId,
                ACTOR
        );

        ownerJdbc.update("""
            DELETE FROM public.bank_service
            WHERE id = ?
              AND bank_id = ?
              AND created_by = ?
            """,
                serviceId,
                bankId,
                ACTOR
        );

        ownerJdbc.update("""
            DELETE FROM public.bank_admin
            WHERE id = ?
              AND bank_id = ?
              AND subject_ref = ?
            """,
                provisioningAdminId,
                bankId,
                provisioningAdminSubject
        );
    }

    private void insertBank(UUID id) {

        String bankCode = "P6CS_"
                + id.toString()
                .replace("-", "")
                .substring(0, 15)
                .toUpperCase(java.util.Locale.ROOT);

        ownerJdbc.update("""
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
                VALUES (?, ?, ?, ?, ?, ?, ?, 1)
                """,
                id,
                bankCode,
                "P6 Company Service Test Bank",
                "support@example.test",
                ACTOR,
                Timestamp.from(CREATED),
                Timestamp.from(CREATED)
        );
    }

    private void insertCompany(
            UUID id,
            UUID ownerBankId
    ) {

        /*
         * Create a synthetic pending company using
         * the restricted runtime database role.
         */
        runtimeJdbc.update("""
                INSERT INTO public.company (
                    id,
                    bank_id,
                    customer_ref,
                    legal_name,
                    entity_type,
                    contact_name,
                    contact_email,
                    representative_ref,
                    relationship_status,
                    digital_status,
                    created_by,
                    created_at,
                    updated_at,
                    version,
                    epoch
                )
                VALUES (
                    ?, ?, ?, ?,
                    'LLC',
                    ?, ?, ?,
                    'APPROVED',
                    'PENDING',
                    ?, ?, ?, 1, 1
                )
                """,
                id,
                ownerBankId,
                "P6CS-CUSTOMER-" + id,
                "P6 Test Company LLC",
                "Test Representative",
                "representative@example.test",
                "P6CS-REP-" + id,
                ACTOR,
                Timestamp.from(CREATED),
                Timestamp.from(CREATED)
        );

        /*
         * Keep the synthetic company consistent
         * with the required BUSINESS address relationship.
         */
        runtimeJdbc.update("""
                INSERT INTO public.company_address (
                    id,
                    company_id,
                    kind,
                    street_1,
                    city,
                    state_code,
                    postal_code,
                    country_code,
                    created_at,
                    updated_at,
                    version
                )
                VALUES (
                    ?, ?, 'BUSINESS',
                    '100 Test Street',
                    'New York',
                    'NY',
                    '10001',
                    'US',
                    ?, ?, 1
                )
                """,
                UUID.randomUUID(),
                id,
                Timestamp.from(CREATED),
                Timestamp.from(CREATED)
        );
    }

    private void insertService(
            UUID id,
            UUID ownerBankId,
            String serviceCode
    ) {

        runtimeJdbc.update("""
                INSERT INTO public.bank_service (
                    id,
                    bank_id,
                    service_code,
                    display_name,
                    scope,
                    status,
                    created_by,
                    created_at,
                    updated_at,
                    version,
                    epoch
                )
                VALUES (
                    ?, ?, ?, ?,
                    'ACCOUNT',
                    'ACTIVE',
                    ?, ?, ?, 1, 1
                )
                """,
                id,
                ownerBankId,
                serviceCode,
                "P6 Test " + serviceCode,
                ACTOR,
                Timestamp.from(CREATED),
                Timestamp.from(CREATED)
        );
    }

    /**
     * Every child fixture and mutation belongs to
     * a rollback-only transaction.
     *
     * Even failed constraint tests must leave
     * no committed child records behind.
     */
    private void inRollbackTransaction(Runnable work) {

        TransactionTemplate transaction =
                new TransactionTemplate(transactionManager);

        transaction.executeWithoutResult(status -> {

            try {

                insertCompany(companyId, bankId);

                insertCompany(otherCompanyId, bankId);

                insertCompany(
                        foreignCompanyId,
                        foreignBankId
                );

                insertService(
                        serviceId,
                        bankId,
                        "STATEMENTS"
                );

                insertService(
                        otherServiceId,
                        bankId,
                        "BALANCE"
                );

                insertService(
                        foreignServiceId,
                        foreignBankId,
                        "STATEMENTS"
                );

                work.run();

            } finally {

                status.setRollbackOnly();
            }
        });
    }

    private CompanyService createProvisioning(
            UUID ownerBankId,
            UUID targetCompanyId,
            UUID targetServiceId
    ) {

        return CompanyService.create(
                UUID.randomUUID(),
                ownerBankId,
                targetCompanyId,
                targetServiceId,
                ACTOR,
                REASON,
                CREATED
        );
    }

    private CompanyService persistProvisioning() {

        return repository.saveAndFlush(
                createProvisioning(
                        bankId,
                        companyId,
                        serviceId
                )
        );
    }

    private CompanyService reload(UUID id) {

        entityManager.clear();

        return repository
                .findByIdAndBankIdAndCompanyId(
                        id,
                        bankId,
                        companyId
                )
                .orElseThrow();
    }

    /**
     * Confirm the actual PostgreSQL constraint
     * rather than accepting any persistence failure.
     */
    private void assertConstraint(
            Throwable failure,
            String expectedSqlState,
            String expectedConstraint
    ) {

        Throwable current = failure;

        while (current != null) {

            if (current instanceof SQLException sqlException
                    && expectedSqlState.equals(
                    sqlException.getSQLState()
            )) {

                assertTrue(
                        sqlException.getMessage()
                                .contains(expectedConstraint),
                        "Unexpected database constraint"
                );

                return;
            }

            current = current.getCause();
        }

        fail(
                "Expected PostgreSQL SQLState: "
                        + expectedSqlState,
                failure
        );
    }

    // ==================================================
    // Persistence tests
    // ==================================================

    /**
     * Test 1: Real PostgreSQL persistence must retain
     * all provisioning identities and initial generations.
     */
    @Test
    void shouldPersistEnabledCompanyService() {

        inRollbackTransaction(() -> {

            CompanyService saved =
                    persistProvisioning();

            CompanyService loaded =
                    reload(saved.getId());

            assertEquals(saved.getId(), loaded.getId());
            assertEquals(bankId, loaded.getBankId());
            assertEquals(companyId, loaded.getCompanyId());
            assertEquals(serviceId, loaded.getServiceId());

            assertEquals(
                    CompanyServiceStatus.ENABLED,
                    loaded.getStatus()
            );

            assertEquals(1L, loaded.getVersion());
            assertEquals(1L, loaded.getEpoch());

            assertEquals(ACTOR, loaded.getCreatedBy());
            assertEquals(REASON, loaded.getReason());
            assertEquals(CREATED, loaded.getCreatedAt());
            assertEquals(CREATED, loaded.getUpdatedAt());
        });
    }

    /**
     * Test 2: The provisioning ID alone is not enough
     * to retrieve a record belonging to another tenant.
     */
    @Test
    void shouldRestrictLookupToOwningBankAndCompany() {

        inRollbackTransaction(() -> {

            UUID id = persistProvisioning().getId();

            entityManager.clear();

            assertTrue(
                    repository.findByIdAndBankIdAndCompanyId(
                            id,
                            bankId,
                            companyId
                    ).isPresent()
            );

            assertTrue(
                    repository.findByIdAndBankIdAndCompanyId(
                            id,
                            bankId,
                            otherCompanyId
                    ).isEmpty()
            );

            assertTrue(
                    repository.findByIdAndBankIdAndCompanyId(
                            id,
                            foreignBankId,
                            foreignCompanyId
                    ).isEmpty()
            );
        });
    }

    /**
     * Test 3: Duplicate detection must resolve the
     * exact company/service association.
     */
    @Test
    void shouldFindOnlyExactCompanyServicePair() {

        inRollbackTransaction(() -> {

            UUID id = persistProvisioning().getId();

            entityManager.clear();

            var result =
                    repository
                            .findByBankIdAndCompanyIdAndServiceId(
                                    bankId,
                                    companyId,
                                    serviceId
                            );

            assertEquals(id, result.orElseThrow().getId());

            assertTrue(
                    repository
                            .findByBankIdAndCompanyIdAndServiceId(
                                    bankId,
                                    otherCompanyId,
                                    serviceId
                            ).isEmpty()
            );

            assertTrue(
                    repository
                            .findByBankIdAndCompanyIdAndServiceId(
                                    bankId,
                                    companyId,
                                    otherServiceId
                            ).isEmpty()
            );
        });
    }

    /**
     * Test 4: Apply company and lifecycle filters
     * before returning a bounded result.
     */
    @Test
    void shouldListOnlyRequestedCompanyAndStatus() {

        inRollbackTransaction(() -> {

            CompanyService enabled =
                    persistProvisioning();

            CompanyService suspended =
                    repository.saveAndFlush(
                            createProvisioning(
                                    bankId,
                                    companyId,
                                    otherServiceId
                            )
                    );

            suspended.suspend(
                    "Approved test suspension",
                    CHANGED
            );

            repository.saveAndFlush(suspended);

            // Same service, different company.
            repository.saveAndFlush(
                    createProvisioning(
                            bankId,
                            otherCompanyId,
                            serviceId
                    )
            );

            // Same service code, different bank.
            repository.saveAndFlush(
                    createProvisioning(
                            foreignBankId,
                            foreignCompanyId,
                            foreignServiceId
                    )
            );

            entityManager.clear();

            var records =
                    repository
                            .findAllByBankIdAndCompanyIdOrderByIdAsc(
                                    bankId,
                                    companyId,
                                    PageRequest.of(0, 10)
                            );

            assertEquals(2, records.size());

            assertTrue(
                    records.stream().allMatch(
                            record -> companyId.equals(
                                    record.getCompanyId()
                            )
                    )
            );

            var firstPage =
                    repository
                            .findAllByBankIdAndCompanyIdOrderByIdAsc(
                                    bankId,
                                    companyId,
                                    PageRequest.of(0, 1)
                            );

            assertEquals(1, firstPage.size());

            var enabledRecords =
                    repository
                            .findAllByBankIdAndCompanyIdAndStatusOrderByIdAsc(
                                    bankId,
                                    companyId,
                                    CompanyServiceStatus.ENABLED,
                                    PageRequest.of(0, 10)
                            );

            assertEquals(
                    List.of(enabled.getId()),
                    enabledRecords.stream()
                            .map(CompanyService::getId)
                            .toList()
            );

            var suspendedRecords =
                    repository
                            .findAllByBankIdAndCompanyIdAndStatusOrderByIdAsc(
                                    bankId,
                                    companyId,
                                    CompanyServiceStatus.SUSPENDED,
                                    PageRequest.of(0, 10)
                            );

            assertEquals(
                    List.of(suspended.getId()),
                    suspendedRecords.stream()
                            .map(CompanyService::getId)
                            .toList()
            );
        });
    }

    /**
     * Test 5: Row locks must respect the complete
     * bank and company ownership boundary.
     */
    @Test
    void shouldLockOnlyOwningCompanyService() {

        inRollbackTransaction(() -> {

            UUID id = persistProvisioning().getId();

            entityManager.clear();

            assertTrue(
                    repository.lockByIdAndBankIdAndCompanyId(
                            id,
                            bankId,
                            companyId
                    ).isPresent()
            );

            assertTrue(
                    repository.lockByIdAndBankIdAndCompanyId(
                            id,
                            bankId,
                            otherCompanyId
                    ).isEmpty()
            );

            assertTrue(
                    repository.lockByIdAndBankIdAndCompanyId(
                            id,
                            foreignBankId,
                            foreignCompanyId
                    ).isEmpty()
            );
        });
    }

    /**
     * Test 6: Prevent acquiring a short-lived row
     * lock outside an application transaction.
     */
    @Test
    void shouldRejectLockWithoutTransaction() {

        assertThrows(
                IllegalTransactionStateException.class,
                () -> repository
                        .lockByIdAndBankIdAndCompanyId(
                                UUID.randomUUID(),
                                bankId,
                                companyId
                        )
        );
    }

    /**
     * Test 7: Verify Hibernate version increments
     * and business review generations across the
     * complete persisted service lifecycle.
     */
    @Test
    void shouldPersistSuspensionAndRestorationGenerations() {

        inRollbackTransaction(() -> {

            UUID id = persistProvisioning().getId();

            CompanyService enabled = reload(id);

            assertEquals(1L, enabled.getVersion());
            assertEquals(1L, enabled.getEpoch());

            assertTrue(
                    enabled.suspend(
                            "Approved service suspension",
                            CHANGED
                    )
            );

            repository.saveAndFlush(enabled);

            CompanyService suspended = reload(id);

            assertEquals(
                    CompanyServiceStatus.SUSPENDED,
                    suspended.getStatus()
            );

            assertEquals(2L, suspended.getVersion());
            assertEquals(2L, suspended.getEpoch());
            assertEquals(CHANGED, suspended.getUpdatedAt());

            assertTrue(
                    suspended.restore(
                            "Approved service restoration",
                            RESTORED
                    )
            );

            repository.saveAndFlush(suspended);

            CompanyService restored = reload(id);

            assertEquals(
                    CompanyServiceStatus.ENABLED,
                    restored.getStatus()
            );

            assertEquals(3L, restored.getVersion());

            // Restoration must preserve the review epoch.
            assertEquals(2L, restored.getEpoch());

            assertEquals(RESTORED, restored.getUpdatedAt());

            /*
             * A repeated enable request must not
             * advance the optimistic version or epoch.
             */
            assertFalse(
                    restored.restore(
                            "Repeated service restoration",
                            RESTORED.plusSeconds(60)
                    )
            );

            repository.saveAndFlush(restored);

            CompanyService unchanged = reload(id);

            assertEquals(3L, unchanged.getVersion());
            assertEquals(2L, unchanged.getEpoch());
            assertEquals(RESTORED, unchanged.getUpdatedAt());

            assertEquals(
                    "Approved service restoration",
                    unchanged.getReason()
            );
        });
    }

    /**
     * Test 8: PostgreSQL must reject duplicate
     * company/service associations.
     */
    @Test
    void shouldRejectDuplicateCompanyServicePair() {

        inRollbackTransaction(() -> {

            persistProvisioning();

            var failure = assertThrows(
                    DataIntegrityViolationException.class,
                    () -> repository.saveAndFlush(
                            createProvisioning(
                                    bankId,
                                    companyId,
                                    serviceId
                            )
                    )
            );

            assertConstraint(
                    failure,
                    "23505",
                    "uq_company_service_pair"
            );
        });
    }

    /**
     * Test 9: A bank must not provision a service
     * for a company owned by a different bank.
     */
    @Test
    void shouldRejectForeignBankCompany() {

        inRollbackTransaction(() -> {

            var failure = assertThrows(
                    DataIntegrityViolationException.class,
                    () -> repository.saveAndFlush(
                            createProvisioning(
                                    bankId,
                                    foreignCompanyId,
                                    serviceId
                            )
                    )
            );

            assertConstraint(
                    failure,
                    "23503",
                    "fk_company_service_company"
            );
        });
    }

    /**
     * Test 10: A company cannot reference a service
     * definition owned by another bank.
     */
    @Test
    void shouldRejectForeignBankService() {

        inRollbackTransaction(() -> {

            var failure = assertThrows(
                    DataIntegrityViolationException.class,
                    () -> repository.saveAndFlush(
                            createProvisioning(
                                    bankId,
                                    companyId,
                                    foreignServiceId
                            )
                    )
            );

            assertConstraint(
                    failure,
                    "23503",
                    "fk_company_service_service"
            );
        });
    }

    /**
     * Test 11: The ordinary application database
     * role must not have destructive table privileges.
     */
    @Test
    void shouldRestrictRuntimeDatabasePrivileges() {

        verifyDatabase(runtimeJdbc, "banking_app");

        for (String permission :
                List.of("SELECT", "INSERT", "UPDATE")) {

            assertEquals(
                    Boolean.TRUE,
                    hasPrivilege(permission)
            );
        }

        for (String permission :
                List.of("DELETE", "TRUNCATE")) {

            assertEquals(
                    Boolean.FALSE,
                    hasPrivilege(permission)
            );
        }
    }

    private Boolean hasPrivilege(String privilege) {

        return runtimeJdbc.queryForObject("""
                SELECT has_table_privilege(
                    current_user,
                    'public.company_service',
                    ?
                )
                """,
                Boolean.class,
                privilege
        );
    }
    /**
     * The provisioning guard must not create its own
     * short-lived transaction.
     *
     * Parent locks must belong to the transaction
     * performing the actual business mutation.
     */
    @Test
    void shouldRejectProvisioningGuardWithoutTransaction() {

        BankActor actor = new BankActor(
                bankId,
                UUID.randomUUID()
        );

        assertThrows(
                IllegalTransactionStateException.class,
                () -> provisioningGuard.requireNewProvisioning(
                        actor,
                        companyId,
                        serviceId
                )
        );
    }
    /**
     * Cross-module parent locking must participate
     * in the caller's existing transaction.
     */
    @Test
    void shouldRejectCompanyFacadeWithoutTransaction() {

        assertThrows(
                IllegalTransactionStateException.class,
                () -> companyFacade.lockCompany(
                        bankId,
                        companyId
                )
        );
    }
    /**
     * FR-036:
     * The facade must not lock a foreign-bank company
     * through the caller's authorized bank scope.
     */
    @Test
    void shouldRestrictCompanyFacadeToAuthorizedBank() {

        inRollbackTransaction(() -> {

            var snapshot = companyFacade
                    .lockCompany(bankId, companyId)
                    .orElseThrow();

            assertEquals(companyId, snapshot.id());

            assertEquals(bankId, snapshot.bankId());

            assertEquals(
                    "PENDING",
                    snapshot.digitalStatus()
            );

            assertTrue(
                    companyFacade.lockCompany(
                            bankId,
                            foreignCompanyId
                    ).isEmpty()
            );

            assertTrue(
                    companyFacade.lockCompany(
                            foreignBankId,
                            companyId
                    ).isEmpty()
            );

            assertTrue(
                    companyFacade.lockCompany(
                            bankId,
                            UUID.randomUUID()
                    ).isEmpty()
            );
        });
    }
    /**
     * Verify the complete guard against actual
     * PostgreSQL records and fixed permission mappings.
     *
     * A successful guard must not create provisioning
     * by itself.
     */
    @Test
    void shouldValidateRealProvisioningPrerequisites() {

        BankActor actor =
                prepareCommittedProvisioningFixtures();

        withProvisioningAuthentication(() -> {

            newReadCommittedTransaction()
                    .executeWithoutResult(status -> {

                        var service =
                                provisioningGuard
                                        .requireNewProvisioning(
                                                actor,
                                                companyId,
                                                serviceId
                                        );

                        assertEquals(
                                serviceId,
                                service.getId()
                        );

                        assertEquals(
                                bankId,
                                service.getBankId()
                        );

                        assertEquals(
                                BankServiceStatus.ACTIVE,
                                service.getStatus()
                        );

                        assertEquals(
                                0,
                                countProvisioningPair()
                        );
                    });
        });

        assertEquals(0, countProvisioningPair());
    }
    /**
     * Previously resolved BankActor information must
     * not authorize writes after local authority has
     * been disabled.
     */
    @Test
    void shouldRejectDisabledProvisioningAdministrator() {

        BankActor actor =
                prepareCommittedProvisioningFixtures();

        newReadCommittedTransaction()
                .executeWithoutResult(status -> {

                    int updated = runtimeJdbc.update("""
                        UPDATE public.bank_admin
                        SET status = 'DISABLED',
                            updated_at = ?,
                            version = version + 1
                        WHERE id = ?
                          AND bank_id = ?
                        """,
                            Timestamp.from(CHANGED),
                            provisioningAdminId,
                            bankId
                    );

                    assertEquals(1, updated);
                });

        withProvisioningAuthentication(() -> {

            assertThrowsExactly(
                    UnauthorizedBankAdminException.class,
                    () -> newReadCommittedTransaction()
                            .executeWithoutResult(status -> {

                                provisioningGuard
                                        .requireNewProvisioning(
                                                actor,
                                                companyId,
                                                serviceId
                                        );
                            })
            );
        });

        assertEquals(0, countProvisioningPair());
    }
    /**
     * Proves that a competing provisioning transaction
     * cannot bypass the first transaction's parent locks.
     *
     * A short PostgreSQL lock timeout prevents the test
     * from hanging while the outer transaction holds
     * the required locks.
     *
     * After the first transaction commits, a retry must
     * detect the existing association.
     */
    @Test
    void shouldSerializeCompetingCompanyProvisioning() {

        BankActor actor =
                prepareCommittedProvisioningFixtures();

        withProvisioningAuthentication(() -> {

            /*
             * Transaction A acquires the company and
             * bank-service parent locks.
             */
            newReadCommittedTransaction()
                    .executeWithoutResult(firstTransaction -> {

                        provisioningGuard.requireNewProvisioning(
                                actor,
                                companyId,
                                serviceId
                        );

                        assertEquals(
                                0,
                                countProvisioningPair()
                        );

                        Integer firstBackendPid =
                                runtimeJdbc.queryForObject(
                                        "SELECT pg_backend_pid()",
                                        Integer.class
                                );

                        /*
                         * Transaction B uses a separate
                         * PostgreSQL connection.
                         */
                        RuntimeException failure = assertThrows(
                                RuntimeException.class,
                                () -> newReadCommittedTransaction()
                                        .executeWithoutResult(
                                                secondTransaction -> {

                                                    Integer secondBackendPid =
                                                            runtimeJdbc
                                                                    .queryForObject(
                                                                            """
                                                                            SELECT pg_backend_pid()
                                                                            """,
                                                                            Integer.class
                                                                    );

                                                    assertNotEquals(
                                                            firstBackendPid,
                                                            secondBackendPid
                                                    );

                                                    runtimeJdbc.execute("""
                                                        SET LOCAL lock_timeout = '1s'
                                                        """);

                                                    /*
                                                     * Must fail waiting for
                                                     * the locked company.
                                                     */
                                                    provisioningGuard
                                                            .requireNewProvisioning(
                                                                    actor,
                                                                    companyId,
                                                                    serviceId
                                                            );
                                                }
                                        )
                        );

                        assertSqlState(failure, "55P03");

                        /*
                         * Transaction A still owns its locks.
                         * Complete the simulated provisioning
                         * insert within the same transaction.
                         */
                        repository.saveAndFlush(
                                createProvisioning(
                                        bankId,
                                        companyId,
                                        serviceId
                                )
                        );

                        assertEquals(
                                1,
                                countProvisioningPair()
                        );
                    });

            /*
             * Transaction A has committed.
             *
             * A fresh transaction must now observe the
             * persisted association and reject duplication.
             */
            var duplicate = assertThrowsExactly(
                    CompanyServicePolicyException.class,
                    () -> newReadCommittedTransaction()
                            .executeWithoutResult(status -> {

                                provisioningGuard
                                        .requireNewProvisioning(
                                                actor,
                                                companyId,
                                                serviceId
                                        );
                            })
            );

            assertEquals(
                    CompanyServicePolicyException
                            .Reason.DUPLICATE_PROVISIONING,
                    duplicate.getReason()
            );
        });

        assertEquals(1, countProvisioningPair());
    }
    /**
     * A bank service cannot be retired by another
     * transaction while provisioning holds its lock.
     *
     * This protects the ACTIVE parent-state validation
     * from becoming stale before provisioning commits.
     */
    @Test
    void shouldBlockRetirementDuringCompanyProvisioning() {

        BankActor actor =
                prepareCommittedProvisioningFixtures();

        withProvisioningAuthentication(() -> {

            newReadCommittedTransaction()
                    .executeWithoutResult(firstTransaction -> {

                        provisioningGuard.requireNewProvisioning(
                                actor,
                                companyId,
                                serviceId
                        );

                        /*
                         * Simulate another transaction
                         * attempting to retire the service.
                         *
                         * Direct SQL is deliberately used here
                         * only to verify database row locking.
                         */
                        RuntimeException failure = assertThrows(
                                RuntimeException.class,
                                () -> newReadCommittedTransaction()
                                        .executeWithoutResult(
                                                secondTransaction -> {

                                                    runtimeJdbc.execute("""
                                                        SET LOCAL lock_timeout = '1s'
                                                        """);

                                                    runtimeJdbc.update("""
                                                        UPDATE public.bank_service
                                                        SET status = 'RETIRED',
                                                            epoch = epoch + 1,
                                                            version = version + 1,
                                                            updated_at = ?
                                                        WHERE id = ?
                                                          AND bank_id = ?
                                                        """,
                                                            Timestamp.from(CHANGED),
                                                            serviceId,
                                                            bankId
                                                    );
                                                }
                                        )
                        );

                        assertSqlState(failure, "55P03");

                        String currentStatus =
                                runtimeJdbc.queryForObject("""
                                    SELECT status
                                    FROM public.bank_service
                                    WHERE id = ?
                                      AND bank_id = ?
                                    """,
                                        String.class,
                                        serviceId,
                                        bankId
                                );

                        assertEquals(
                                "ACTIVE",
                                currentStatus
                        );
                    });
        });

        assertEquals(0, countProvisioningPair());
    }
    /**
     * Parent validation, locking and provisioning insertion
     * must participate in the same transaction.
     *
     * An unsuccessful outer transaction must leave
     * no committed provisioning record.
     */
    @Test
    void shouldRollbackProvisioningAfterSuccessfulValidation() {

        BankActor actor =
                prepareCommittedProvisioningFixtures();

        withProvisioningAuthentication(() -> {

            newReadCommittedTransaction()
                    .executeWithoutResult(status -> {

                        provisioningGuard.requireNewProvisioning(
                                actor,
                                companyId,
                                serviceId
                        );

                        repository.saveAndFlush(
                                createProvisioning(
                                        bankId,
                                        companyId,
                                        serviceId
                                )
                        );

                        assertEquals(
                                1,
                                countProvisioningPair()
                        );

                        /*
                         * Simulate failure of a later
                         * business operation.
                         *
                         * Actual audit failure rollback will
                         * be tested in P6.7.5.
                         */
                        status.setRollbackOnly();
                    });
        });

        assertEquals(0, countProvisioningPair());

        /*
         * A fresh transaction can provision again,
         * proving that rollback did not leave an
         * association or permanent lock behind.
         */
        withProvisioningAuthentication(() -> {

            newReadCommittedTransaction()
                    .executeWithoutResult(status -> {

                        assertNotNull(
                                provisioningGuard
                                        .requireNewProvisioning(
                                                actor,
                                                companyId,
                                                serviceId
                                        )
                        );
                    });
        });
    }
    /**
     * Verify that status and tenant filters are applied
     * before the continuation position and page limit.
     */
    @Test
    void shouldApplyStatusFilterDuringContinuation() {

        inRollbackTransaction(() -> {

            UUID enabledId = UUID.fromString(
                    "10000000-0000-0000-0000-000000000001"
            );

            UUID suspendedId = UUID.fromString(
                    "20000000-0000-0000-0000-000000000001"
            );

            persistListingFixture(
                    enabledId,
                    bankId,
                    companyId,
                    serviceId,
                    false
            );

            persistListingFixture(
                    suspendedId,
                    bankId,
                    companyId,
                    otherServiceId,
                    true
            );

            // Same service, different company.
            persistListingFixture(
                    UUID.randomUUID(),
                    bankId,
                    otherCompanyId,
                    otherServiceId,
                    true
            );

            entityManager.clear();

            var suspendedRecords = repository
                    .findAllByBankIdAndCompanyIdAndStatusAndIdGreaterThanOrderByIdAsc(
                            bankId,
                            companyId,
                            CompanyServiceStatus.SUSPENDED,
                            enabledId,
                            PageRequest.of(0, 10)
                    );

            assertEquals(
                    List.of(suspendedId),
                    suspendedRecords.stream()
                            .map(CompanyService::getId)
                            .toList()
            );

            var enabledRecords = repository
                    .findAllByBankIdAndCompanyIdAndStatusAndIdGreaterThanOrderByIdAsc(
                            bankId,
                            companyId,
                            CompanyServiceStatus.ENABLED,
                            enabledId,
                            PageRequest.of(0, 10)
                    );

            assertTrue(enabledRecords.isEmpty());

            var finalSuspendedPage = repository
                    .findAllByBankIdAndCompanyIdAndStatusAndIdGreaterThanOrderByIdAsc(
                            bankId,
                            companyId,
                            CompanyServiceStatus.SUSPENDED,
                            suspendedId,
                            PageRequest.of(0, 10)
                    );

            assertTrue(finalSuspendedPage.isEmpty());
        });
    }
    /**
     * Verify the actual listing service against committed
     * PostgreSQL records and a locally bound administrator.
     *
     * The listing service opens its own read-only transaction.
     */
    @Test
    void shouldListCommittedCompanyProvisioning() {

        prepareCommittedProvisioningFixtures();

        UUID provisioningId = UUID.randomUUID();

        newReadCommittedTransaction()
                .executeWithoutResult(status -> {

                    persistListingFixture(
                            provisioningId,
                            bankId,
                            companyId,
                            serviceId,
                            false
                    );
                });

        withProvisioningAuthentication(() -> {

            var page = listingService.listServices(
                    companyId,
                    null,
                    null,
                    null
            );

            assertEquals(25, page.pageSize());
            assertEquals(1, page.data().size());
            assertNull(page.nextCursor());

            var response = page.data().getFirst();

            assertEquals(provisioningId, response.id());
            assertEquals(companyId, response.companyId());
            assertEquals(serviceId, response.serviceId());

            assertEquals(
                    CompanyServiceStatus.ENABLED,
                    response.status()
            );

            assertEquals(
                    BankServiceStatus.ACTIVE,
                    response.bankServiceStatus()
            );

            assertEquals(1L, response.version());
            assertEquals(1L, response.epoch());

            // Filtering must exclude nonmatching records.
            var suspendedPage = listingService.listServices(
                    companyId,
                    CompanyServiceStatus.SUSPENDED,
                    10,
                    null
            );

            assertTrue(suspendedPage.data().isEmpty());
        });

        assertEquals(1, countProvisioningPair());
    }
    /**
     * Verify that administrative history remains visible
     * after a bank service has been retired.
     *
     * Listing must not confuse stored provisioning status
     * with effective access authorization.
     */
    @Test
    void shouldListProvisioningForRetiredBankService() {

        prepareCommittedProvisioningFixtures();

        newReadCommittedTransaction()
                .executeWithoutResult(status -> {

                    repository.saveAndFlush(
                            createProvisioning(
                                    bankId,
                                    companyId,
                                    serviceId
                            )
                    );

                    /*
                     * Direct SQL creates the required persisted
                     * lifecycle state for this isolated read test.
                     *
                     * Retirement business logic is tested separately.
                     */
                    int updated = runtimeJdbc.update("""
                        UPDATE public.bank_service
                        SET status = 'RETIRED',
                            version = version + 1,
                            epoch = epoch + 1,
                            updated_at = ?
                        WHERE id = ?
                          AND bank_id = ?
                        """,
                            Timestamp.from(CHANGED),
                            serviceId,
                            bankId
                    );

                    assertEquals(1, updated);
                });

        withProvisioningAuthentication(() -> {

            var page = listingService.listServices(
                    companyId,
                    CompanyServiceStatus.ENABLED,
                    10,
                    null
            );

            assertEquals(1, page.data().size());

            var response = page.data().getFirst();

            assertEquals(
                    CompanyServiceStatus.ENABLED,
                    response.status()
            );

            assertEquals(
                    BankServiceStatus.RETIRED,
                    response.bankServiceStatus()
            );

            assertEquals(1L, response.version());
            assertEquals(1L, response.epoch());
        });
    }
    /**
     * FR-036:
     * A Bank Admin must not retrieve another bank's company
     * or reuse a cursor outside its authorized scope.
     */
    @Test
    void shouldEnforceListingTenantAndCursorIsolation() {

        prepareCommittedProvisioningFixtures();

        withProvisioningAuthentication(() -> {

            var foreignFailure = assertThrowsExactly(
                    CompanyServicePolicyException.class,
                    () -> listingService.listServices(
                            foreignCompanyId,
                            null,
                            10,
                            null
                    )
            );

            assertEquals(
                    CompanyServicePolicyException
                            .Reason.RESOURCE_NOT_FOUND,
                    foreignFailure.getReason()
            );

            var missingFailure = assertThrowsExactly(
                    CompanyServicePolicyException.class,
                    () -> listingService.listServices(
                            UUID.randomUUID(),
                            null,
                            10,
                            null
                    )
            );

            assertEquals(
                    CompanyServicePolicyException
                            .Reason.RESOURCE_NOT_FOUND,
                    missingFailure.getReason()
            );

            String foreignCursor = CompanyServiceCursor.encode(
                    foreignBankId,
                    foreignCompanyId,
                    null,
                    UUID.randomUUID()
            );

            assertThrowsExactly(
                    CompanyServiceQueryException.class,
                    () -> listingService.listServices(
                            companyId,
                            null,
                            10,
                            foreignCursor
                    )
            );

            String wrongStatusCursor =
                    CompanyServiceCursor.encode(
                            bankId,
                            companyId,
                            CompanyServiceStatus.ENABLED,
                            UUID.randomUUID()
                    );

            assertThrowsExactly(
                    CompanyServiceQueryException.class,
                    () -> listingService.listServices(
                            companyId,
                            CompanyServiceStatus.SUSPENDED,
                            10,
                            wrongStatusCursor
                    )
            );

            // The authorized empty company remains accessible.
            var emptyPage = listingService.listServices(
                    companyId,
                    null,
                    10,
                    null
            );

            assertTrue(emptyPage.data().isEmpty());
            assertNull(emptyPage.nextCursor());
        });
    }
    /**
     * Verify real PostgreSQL UUID ordering and continuation.
     *
     * Tenant filtering must occur before the page limit.
     */
    @Test
    void shouldPaginateCompanyServicesUsingPostgresUuidOrder() {

        inRollbackTransaction(() -> {

            UUID firstId = UUID.fromString(
                    "7fffffff-ffff-ffff-ffff-ffffffffffff"
            );

            UUID secondId = UUID.fromString(
                    "80000000-0000-0000-0000-000000000001"
            );

            // Insert in reverse order to prove database ordering.
            persistListingFixture(
                    secondId,
                    bankId,
                    companyId,
                    otherServiceId,
                    false
            );

            persistListingFixture(
                    firstId,
                    bankId,
                    companyId,
                    serviceId,
                    false
            );

            // Other tenants must not consume the page limit.
            persistListingFixture(
                    UUID.randomUUID(),
                    bankId,
                    otherCompanyId,
                    serviceId,
                    false
            );

            persistListingFixture(
                    UUID.randomUUID(),
                    foreignBankId,
                    foreignCompanyId,
                    foreignServiceId,
                    false
            );

            entityManager.clear();

            var firstPage = repository
                    .findAllByBankIdAndCompanyIdOrderByIdAsc(
                            bankId,
                            companyId,
                            PageRequest.of(0, 1)
                    );

            assertEquals(
                    List.of(firstId),
                    firstPage.stream()
                            .map(CompanyService::getId)
                            .toList()
            );

            var secondPage = repository
                    .findAllByBankIdAndCompanyIdAndIdGreaterThanOrderByIdAsc(
                            bankId,
                            companyId,
                            firstId,
                            PageRequest.of(0, 1)
                    );

            assertEquals(
                    List.of(secondId),
                    secondPage.stream()
                            .map(CompanyService::getId)
                            .toList()
            );

            var finalPage = repository
                    .findAllByBankIdAndCompanyIdAndIdGreaterThanOrderByIdAsc(
                            bankId,
                            companyId,
                            secondId,
                            PageRequest.of(0, 1)
                    );

            assertTrue(finalPage.isEmpty());
        });
    }
    private static final String CREATION_IT_ROUTE =
            "POST /api/v1/bank/companies/{companyId}/services";

    private static final String CREATION_IT_REASON =
            "Approved company service provisioning";

    /**
     * Invokes the real application service with the
     * existing locally bound Bank Admin authentication.
     */
    private CompanyServiceCreationResult invokeProvisioningCreation(
            String key,
            String reason
    ) {

        AtomicReference<CompanyServiceCreationResult> result =
                new AtomicReference<>();

        withProvisioningAuthentication(() -> {

            result.set(
                    creationService.create(
                            companyId,
                            new CompanyServiceProvisioningCommand(
                                    serviceId,
                                    reason
                            ),
                            key,
                            UUID.randomUUID()
                    )
            );
        });

        return result.get();
    }

    /**
     * Counts successful creation audits belonging only
     * to the current integration fixture.
     */
    private int countCreationSuccessAudits() {

        return runtimeJdbc.queryForObject("""
            SELECT COUNT(*)
            FROM public.audit_log
            WHERE bank_id = ?
              AND company_id = ?
              AND action = 'COMPANY_SERVICE.CREATE'
              AND target_type = 'COMPANY_SERVICE'
              AND outcome = 'SUCCESS'
            """,
                Integer.class,
                bankId,
                companyId
        );
    }

    /**
     * Counts persisted production command receipts.
     *
     * No mocked receipt repository is used for normal
     * creation or replay scenarios.
     */
    private int countCreationCommandReceipts() {

        return runtimeJdbc.queryForObject("""
            SELECT COUNT(*)
            FROM public.command_receipt
            WHERE bank_id = ?
              AND company_id = ?
              AND route = ?
            """,
                Integer.class,
                bankId,
                companyId,
                CREATION_IT_ROUTE
        );
    }

    /**
     * Verify the atomic committed state across all
     * three participating persistence boundaries.
     */
    private void assertCreationRecordCounts(int expected) {

        assertEquals(expected, countProvisioningPair());

        assertEquals(expected, countCreationSuccessAudits());

        assertEquals(expected, countCreationCommandReceipts());
    }
    /**
     * FR-008, FR-038 and FR-041:
     *
     * The real provisioning association, success audit
     * and command receipt must commit exactly once.
     */
    @Test
    void shouldCommitAndReplayCompanyServiceCreation() {

        prepareCommittedProvisioningFixtures();

        String key = UUID.randomUUID().toString();

        assertCreationRecordCounts(0);

        var first = invokeProvisioningCreation(
                key,
                CREATION_IT_REASON
        );

        assertNotNull(first.id());
        assertEquals(companyId, first.companyId());
        assertEquals(serviceId, first.serviceId());

        assertEquals(
                CompanyServiceStatus.ENABLED,
                first.status()
        );

        assertEquals(1L, first.version());
        assertEquals(1L, first.epoch());

        assertCreationRecordCounts(1);

        // Verify actual persisted provisioning state.
        var persisted = repository
                .findByIdAndBankIdAndCompanyId(
                        first.id(),
                        bankId,
                        companyId
                )
                .orElseThrow();

        assertEquals(
                CompanyServiceStatus.ENABLED,
                persisted.getStatus()
        );

        assertEquals(1L, persisted.getVersion());
        assertEquals(1L, persisted.getEpoch());

        // Verify mandatory audit evidence.
        var audit = runtimeJdbc.queryForMap("""
            SELECT target_ref,
                   reason,
                   before_state IS NULL AS initial_state_absent,
                   after_state ->> 'serviceId' AS service_id,
                   after_state ->> 'status' AS status,
                   after_state ->> 'version' AS version,
                   after_state ->> 'epoch' AS epoch
            FROM public.audit_log
            WHERE bank_id = ?
              AND company_id = ?
              AND action = 'COMPANY_SERVICE.CREATE'
              AND outcome = 'SUCCESS'
            """,
                bankId,
                companyId
        );

        assertEquals(first.id().toString(), audit.get("target_ref"));
        assertEquals(CREATION_IT_REASON, audit.get("reason"));
        assertEquals(true, audit.get("initial_state_absent"));
        assertEquals(serviceId.toString(), audit.get("service_id"));
        assertEquals("ENABLED", audit.get("status"));
        assertEquals("1", audit.get("version"));
        assertEquals("1", audit.get("epoch"));

        // Verify the production receipt references the result.
        var receipt = runtimeJdbc.queryForMap("""
            SELECT result_ref,
                   response_status,
                   octet_length(key_digest) AS key_length,
                   octet_length(body_digest) AS body_length
            FROM public.command_receipt
            WHERE bank_id = ?
              AND company_id = ?
              AND route = ?
            """,
                bankId,
                companyId,
                CREATION_IT_ROUTE
        );

        assertEquals(first.id().toString(), receipt.get("result_ref"));

        assertEquals(201,
                ((Number) receipt.get("response_status")).intValue());

        assertEquals(32,
                ((Number) receipt.get("key_length")).intValue());

        assertEquals(32,
                ((Number) receipt.get("body_length")).intValue());

        // Retry with identical key and canonical body.
        var replay = invokeProvisioningCreation(
                key,
                CREATION_IT_REASON
        );

        assertEquals(first, replay);

        // No duplicate mutation, audit or receipt.
        assertCreationRecordCounts(1);
    }
    /**
     * FR-041:
     * An idempotency key cannot be reused for a
     * different provisioning command.
     */
    @Test
    void shouldRejectChangedCompanyServiceCreationBody() {

        prepareCommittedProvisioningFixtures();

        String key = UUID.randomUUID().toString();

        invokeProvisioningCreation(
                key,
                CREATION_IT_REASON
        );

        assertThrows(
                IdempotencyConflictException.class,
                () -> invokeProvisioningCreation(
                        key,
                        "Different provisioning justification"
                )
        );

        // The original successful command remains unchanged.
        assertCreationRecordCounts(1);
    }
    /**
     * A different command key does not allow another
     * association for the same company/service pair.
     */
    @Test
    void shouldRejectDuplicateCompanyServiceCreation() {

        prepareCommittedProvisioningFixtures();

        invokeProvisioningCreation(
                UUID.randomUUID().toString(),
                CREATION_IT_REASON
        );

        var failure = assertThrows(
                CompanyServicePolicyException.class,
                () -> invokeProvisioningCreation(
                        UUID.randomUUID().toString(),
                        CREATION_IT_REASON
                )
        );

        assertEquals(
                CompanyServicePolicyException.Reason.DUPLICATE_PROVISIONING,
                failure.getReason()
        );

        assertCreationRecordCounts(1);
    }
    /**
     * FR-036:
     * An authenticated Bank Admin cannot provision
     * services for another bank's company.
     */
    @Test
    void shouldRejectForeignCompanyServiceCreation() {

        prepareCommittedProvisioningFixtures();

        withProvisioningAuthentication(() -> {

            var failure = assertThrows(
                    CompanyServicePolicyException.class,
                    () -> creationService.create(
                            foreignCompanyId,
                            new CompanyServiceProvisioningCommand(
                                    serviceId,
                                    CREATION_IT_REASON
                            ),
                            UUID.randomUUID().toString(),
                            UUID.randomUUID()
                    )
            );

            assertEquals(
                    CompanyServicePolicyException.Reason.RESOURCE_NOT_FOUND,
                    failure.getReason()
            );
        });

        assertCreationRecordCounts(0);

        // Independently verify that no foreign provisioning was inserted.
        assertTrue(
                repository.findByBankIdAndCompanyIdAndServiceId(
                        foreignBankId,
                        foreignCompanyId,
                        serviceId
                ).isEmpty()
        );

        assertEquals(0, runtimeJdbc.queryForObject("""
            SELECT COUNT(*)
            FROM public.command_receipt
            WHERE bank_id = ?
              AND route = ?
            """,
                Integer.class,
                bankId,
                CREATION_IT_ROUTE
        ));
    }
    /**
     * Historical command replay must never restore
     * a service that was subsequently suspended.
     */
    @Test
    void shouldReplayCreationWithoutRestoringSuspension() {

        prepareCommittedProvisioningFixtures();

        String key = UUID.randomUUID().toString();

        var original = invokeProvisioningCreation(
                key,
                CREATION_IT_REASON
        );

        newReadCommittedTransaction()
                .executeWithoutResult(tx -> {

                    var record = repository
                            .lockByIdAndBankIdAndCompanyId(
                                    original.id(),
                                    bankId,
                                    companyId
                            )
                            .orElseThrow();

                    /*
                     * Establish the suspended test state.
                     * Full suspension auditing will be tested
                     * separately during P6.7.6.
                     */
                    record.suspend(
                            "Approved test suspension",
                            Instant.now()
                    );

                    repository.saveAndFlush(record);
                });

        var replay = invokeProvisioningCreation(
                key,
                CREATION_IT_REASON
        );

        // Original creation response is replayed.
        assertEquals(original, replay);

        // Current database state must remain suspended.
        var current = repository
                .findByIdAndBankIdAndCompanyId(
                        original.id(),
                        bankId,
                        companyId
                )
                .orElseThrow();

        assertEquals(
                CompanyServiceStatus.SUSPENDED,
                current.getStatus()
        );

        assertEquals(2L, current.getVersion());
        assertEquals(2L, current.getEpoch());

        assertCreationRecordCounts(1);
    }
    /**
     * FR-038:
     *
     * A successful provisioning association cannot
     * commit if mandatory success auditing fails.
     */
    @Test
    void shouldRollbackCreationWhenCompanyServiceAuditFails() {

        prepareCommittedProvisioningFixtures();

        AuditLogRepository target =
                AopTestUtils.getUltimateTargetObject(
                        creationAuditRepository
                );

        /*
         * Stub the underlying Mockito spy rather than
         * invoking a transactional Spring proxy outside
         * its required transaction.
         */
        doThrow(
                new DataAccessResourceFailureException(
                        "Simulated company service audit failure"
                )
        ).when(target)
                .insertCompanyServiceCreated(
                        any(),
                        any()
                );

        assertThrows(
                DataAccessResourceFailureException.class,
                () -> invokeProvisioningCreation(
                        UUID.randomUUID().toString(),
                        CREATION_IT_REASON
                )
        );

        // The previously flushed association must disappear.
        assertCreationRecordCounts(0);
    }
    /**
     * FR-038 and FR-041:
     *
     * If receipt insertion fails after provisioning and
     * success auditing, both earlier writes must roll back.
     */
    @Test
    void shouldRollbackCreationWhenCompanyServiceReceiptFails() {

        prepareCommittedProvisioningFixtures();

        CommandReceiptRepository target =
                AopTestUtils.getUltimateTargetObject(
                        creationReceiptRepository
                );

        doThrow(
                new DataAccessResourceFailureException(
                        "Simulated command receipt insertion failure"
                )
        ).when(target).insert(any());

        assertThrows(
                DataAccessResourceFailureException.class,
                () -> invokeProvisioningCreation(
                        UUID.randomUUID().toString(),
                        CREATION_IT_REASON
                )
        );

        // Verify that neither the provisioning nor its
        // previously inserted audit record committed.
        assertCreationRecordCounts(0);
    }
    /**
     * Two concurrent requests carrying the same key
     * and canonical body must receive the same result.
     *
     * Each worker establishes its own authenticated
     * security context and application transaction.
     */
    @Test
    void shouldSerializeConcurrentCompanyServiceCreation()
            throws Exception {

        prepareCommittedProvisioningFixtures();

        String key = UUID.randomUUID().toString();

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);

        ExecutorService executor =
                Executors.newFixedThreadPool(2);

        try {

            var first = executor.submit(() -> {

                ready.countDown();

                if (!start.await(10, TimeUnit.SECONDS)) {
                    throw new IllegalStateException(
                            "Concurrent test start timed out"
                    );
                }

                return invokeProvisioningCreation(
                        key,
                        CREATION_IT_REASON
                );
            });

            var second = executor.submit(() -> {

                ready.countDown();

                if (!start.await(10, TimeUnit.SECONDS)) {
                    throw new IllegalStateException(
                            "Concurrent test start timed out"
                    );
                }

                return invokeProvisioningCreation(
                        key,
                        CREATION_IT_REASON
                );
            });

            assertTrue(
                    ready.await(10, TimeUnit.SECONDS)
            );

            // Release both competing commands.
            start.countDown();

            var firstResult =
                    first.get(30, TimeUnit.SECONDS);

            var secondResult =
                    second.get(30, TimeUnit.SECONDS);

            assertEquals(firstResult, secondResult);

            assertNotNull(firstResult.id());

            assertCreationRecordCounts(1);

        } finally {

            start.countDown();

            executor.shutdownNow();

            assertTrue(
                    executor.awaitTermination(
                            30,
                            TimeUnit.SECONDS
                    ),
                    "Concurrent creation workers did not terminate"
            );
        }
    }
    private static final String MAINTENANCE_IT_REASON =
            "Approved company service lifecycle maintenance";

    /**
     * Creates a committed provisioning association using
     * the real application service and production receipts.
     */
    private CompanyServiceCreationResult createMaintenanceFixture() {

        prepareCommittedProvisioningFixtures();

        return invokeProvisioningCreation(
                UUID.randomUUID().toString(),
                CREATION_IT_REASON
        );
    }

    /**
     * Executes maintenance using a real locally bound
     * Bank Admin authentication and application transaction.
     */
    private CompanyServiceMaintenanceResult invokeMaintenance(
            UUID provisioningId,
            CompanyServiceStatus status,
            long expectedVersion
    ) {

        AtomicReference<CompanyServiceMaintenanceResult> result =
                new AtomicReference<>();

        withProvisioningAuthentication(() -> {

            result.set(
                    maintenanceService.maintain(
                            companyId,
                            provisioningId,
                            new CompanyServiceMaintenanceCommand(
                                    status,
                                    MAINTENANCE_IT_REASON
                            ),
                            expectedVersion,
                            UUID.randomUUID()
                    )
            );
        });

        return result.get();
    }

    /**
     * Reload committed state independently of the
     * maintenance transaction.
     */
    private void assertPersistedMaintenanceState(
            UUID provisioningId,
            CompanyServiceStatus expectedStatus,
            long expectedVersion,
            long expectedEpoch
    ) {

        var current = repository
                .findByIdAndBankIdAndCompanyId(
                        provisioningId,
                        bankId,
                        companyId
                )
                .orElseThrow();

        assertEquals(expectedStatus, current.getStatus());

        assertEquals(expectedVersion, current.getVersion());

        assertEquals(expectedEpoch, current.getEpoch());

        assertEquals(companyId, current.getCompanyId());

        assertEquals(serviceId, current.getServiceId());
    }

    /**
     * Count only committed lifecycle success audits
     * for the exact provisioning association.
     */
    private int countMaintenanceAudits(UUID provisioningId) {

        return runtimeJdbc.queryForObject("""
            SELECT COUNT(*)
            FROM public.audit_log
            WHERE bank_id = ?
              AND company_id = ?
              AND target_type = 'COMPANY_SERVICE'
              AND target_ref = ?
              AND outcome = 'SUCCESS'
              AND action IN (
                  'COMPANY_SERVICE.SUSPEND',
                  'COMPANY_SERVICE.RESTORE'
              )
            """,
                Integer.class,
                bankId,
                companyId,
                provisioningId.toString()
        );
    }

    /**
     * Establish a retired parent service in a committed
     * transaction for isolated maintenance testing.
     *
     * Actual catalog retirement is tested separately.
     */
    private void retireMaintenanceParentService() {

        newReadCommittedTransaction()
                .executeWithoutResult(tx -> {

                    int updated = runtimeJdbc.update("""
                        UPDATE public.bank_service
                        SET status = 'RETIRED',
                            version = version + 1,
                            epoch = epoch + 1,
                            updated_at = ?
                        WHERE id = ?
                          AND bank_id = ?
                          AND status = 'ACTIVE'
                        """,
                            java.sql.Timestamp.from(Instant.now()),
                            serviceId,
                            bankId
                    );

                    assertEquals(1, updated);
                });
    }
    /**
     * FR-027, FR-028 and FR-038:
     *
     * Suspension advances the epoch.
     * Restoration preserves the advanced epoch.
     * Both transitions require committed audit evidence.
     */
    @Test
    void shouldCommitCompanyServiceSuspensionAndRestoration() {

        var created = createMaintenanceFixture();

        UUID id = created.id();

        var suspended = invokeMaintenance(
                id,
                CompanyServiceStatus.SUSPENDED,
                1L
        );

        assertEquals(
                CompanyServiceStatus.SUSPENDED,
                suspended.status()
        );

        assertEquals(2L, suspended.version());
        assertEquals(2L, suspended.epoch());

        assertPersistedMaintenanceState(
                id,
                CompanyServiceStatus.SUSPENDED,
                2L,
                2L
        );

        assertEquals(1, countMaintenanceAudits(id));

        var restored = invokeMaintenance(
                id,
                CompanyServiceStatus.ENABLED,
                2L
        );

        assertEquals(
                CompanyServiceStatus.ENABLED,
                restored.status()
        );

        assertEquals(3L, restored.version());
        assertEquals(2L, restored.epoch());

        assertPersistedMaintenanceState(
                id,
                CompanyServiceStatus.ENABLED,
                3L,
                2L
        );

        assertEquals(2, countMaintenanceAudits(id));

        /*
         * Verify actual persisted suspension audit evidence.
         */
        var suspensionAudit = runtimeJdbc.queryForMap("""
            SELECT
                before_state ->> 'status' AS old_status,
                after_state ->> 'status' AS new_status,
                before_state ->> 'version' AS old_version,
                after_state ->> 'version' AS new_version,
                before_state ->> 'epoch' AS old_epoch,
                after_state ->> 'epoch' AS new_epoch,
                after_state ->> 'serviceId' AS service_id,
                reason
            FROM public.audit_log
            WHERE bank_id = ?
              AND company_id = ?
              AND target_type = 'COMPANY_SERVICE'
              AND target_ref = ?
              AND action = 'COMPANY_SERVICE.SUSPEND'
              AND outcome = 'SUCCESS'
            """,
                bankId,
                companyId,
                id.toString()
        );

        assertEquals("ENABLED", suspensionAudit.get("old_status"));
        assertEquals("SUSPENDED", suspensionAudit.get("new_status"));

        assertEquals("1", suspensionAudit.get("old_version"));
        assertEquals("2", suspensionAudit.get("new_version"));

        assertEquals("1", suspensionAudit.get("old_epoch"));
        assertEquals("2", suspensionAudit.get("new_epoch"));

        assertEquals(
                serviceId.toString(),
                suspensionAudit.get("service_id")
        );

        assertEquals(
                MAINTENANCE_IT_REASON,
                suspensionAudit.get("reason")
        );

        /*
         * Restoration must not reset the withdrawal epoch.
         */
        var restorationAudit = runtimeJdbc.queryForMap("""
            SELECT
                before_state ->> 'status' AS old_status,
                after_state ->> 'status' AS new_status,
                before_state ->> 'version' AS old_version,
                after_state ->> 'version' AS new_version,
                before_state ->> 'epoch' AS old_epoch,
                after_state ->> 'epoch' AS new_epoch
            FROM public.audit_log
            WHERE bank_id = ?
              AND company_id = ?
              AND target_type = 'COMPANY_SERVICE'
              AND target_ref = ?
              AND action = 'COMPANY_SERVICE.RESTORE'
              AND outcome = 'SUCCESS'
            """,
                bankId,
                companyId,
                id.toString()
        );

        assertEquals("SUSPENDED", restorationAudit.get("old_status"));
        assertEquals("ENABLED", restorationAudit.get("new_status"));

        assertEquals("2", restorationAudit.get("old_version"));
        assertEquals("3", restorationAudit.get("new_version"));

        assertEquals("2", restorationAudit.get("old_epoch"));
        assertEquals("2", restorationAudit.get("new_epoch"));

        /*
         * PATCH-style maintenance does not generate
         * additional POST creation receipts.
         */
        assertCreationRecordCounts(1);
    }
    /**
     * Every new withdrawal must invalidate the previous
     * review generation without resetting historical epochs.
     */
    @Test
    void shouldAdvanceEpochAcrossRepeatedCompanyServiceSuspensions() {

        var created = createMaintenanceFixture();

        UUID id = created.id();

        invokeMaintenance(
                id,
                CompanyServiceStatus.SUSPENDED,
                1L
        );

        invokeMaintenance(
                id,
                CompanyServiceStatus.ENABLED,
                2L
        );

        var suspendedAgain = invokeMaintenance(
                id,
                CompanyServiceStatus.SUSPENDED,
                3L
        );

        assertEquals(4L, suspendedAgain.version());
        assertEquals(3L, suspendedAgain.epoch());

        assertPersistedMaintenanceState(
                id,
                CompanyServiceStatus.SUSPENDED,
                4L,
                3L
        );

        assertEquals(3, countMaintenanceAudits(id));

        assertCreationRecordCounts(1);
    }
    /**
     * FR-037:
     * A stale request must not overwrite another
     * administrator's committed lifecycle change.
     */
    @Test
    void shouldRejectStaleCompanyServiceMaintenanceVersion() {

        var created = createMaintenanceFixture();

        UUID id = created.id();

        invokeMaintenance(
                id,
                CompanyServiceStatus.SUSPENDED,
                1L
        );

        /*
         * Current version is now 2, but the next
         * administrator submits the old version 1.
         */
        assertThrows(
                OptimisticLockException.class,
                () -> invokeMaintenance(
                        id,
                        CompanyServiceStatus.ENABLED,
                        1L
                )
        );

        assertPersistedMaintenanceState(
                id,
                CompanyServiceStatus.SUSPENDED,
                2L,
                2L
        );

        // No success audit for the rejected stale command.
        assertEquals(1, countMaintenanceAudits(id));
    }
    /**
     * An unchanged lifecycle request must not advance
     * the version or epoch or create a success audit.
     */
    @Test
    void shouldRejectUnchangedCompanyServiceMaintenance() {

        var created = createMaintenanceFixture();

        UUID id = created.id();

        assertThrows(
                CompanyServiceNoChangeException.class,
                () -> invokeMaintenance(
                        id,
                        CompanyServiceStatus.ENABLED,
                        1L
                )
        );

        assertPersistedMaintenanceState(
                id,
                CompanyServiceStatus.ENABLED,
                1L,
                1L
        );

        assertEquals(0, countMaintenanceAudits(id));

        invokeMaintenance(
                id,
                CompanyServiceStatus.SUSPENDED,
                1L
        );

        assertThrows(
                CompanyServiceNoChangeException.class,
                () -> invokeMaintenance(
                        id,
                        CompanyServiceStatus.SUSPENDED,
                        2L
                )
        );

        assertPersistedMaintenanceState(
                id,
                CompanyServiceStatus.SUSPENDED,
                2L,
                2L
        );

        assertEquals(1, countMaintenanceAudits(id));
    }
    /**
     * FR-036:
     * A provisioning UUID does not authorize access.
     *
     * Missing and foreign-bank resources must produce
     * the same concealed resource-not-found result.
     */
    @Test
    void shouldRejectForeignAndMissingCompanyServiceMaintenance() {

        var created = createMaintenanceFixture();

        UUID id = created.id();

        withProvisioningAuthentication(() -> {

            var foreignFailure = assertThrows(
                    CompanyServicePolicyException.class,
                    () -> maintenanceService.maintain(
                            foreignCompanyId,
                            id,
                            new CompanyServiceMaintenanceCommand(
                                    CompanyServiceStatus.SUSPENDED,
                                    MAINTENANCE_IT_REASON
                            ),
                            1L,
                            UUID.randomUUID()
                    )
            );

            assertEquals(
                    CompanyServicePolicyException
                            .Reason.RESOURCE_NOT_FOUND,
                    foreignFailure.getReason()
            );

            var missingFailure = assertThrows(
                    CompanyServicePolicyException.class,
                    () -> maintenanceService.maintain(
                            companyId,
                            UUID.randomUUID(),
                            new CompanyServiceMaintenanceCommand(
                                    CompanyServiceStatus.SUSPENDED,
                                    MAINTENANCE_IT_REASON
                            ),
                            1L,
                            UUID.randomUUID()
                    )
            );

            assertEquals(
                    CompanyServicePolicyException
                            .Reason.RESOURCE_NOT_FOUND,
                    missingFailure.getReason()
            );
        });

        assertPersistedMaintenanceState(
                id,
                CompanyServiceStatus.ENABLED,
                1L,
                1L
        );

        assertEquals(0, countMaintenanceAudits(id));
    }
    /**
     * FR-008 and FR-028:
     *
     * Restoration must validate current positive
     * provisioning prerequisites.
     *
     * A retired bank service cannot be restored
     * at the company provisioning level.
     */
    @Test
    void shouldRejectCompanyServiceRestorationForRetiredParent() {

        var created = createMaintenanceFixture();

        UUID id = created.id();

        // Suspend the existing company service.
        invokeMaintenance(
                id,
                CompanyServiceStatus.SUSPENDED,
                1L
        );

        // Retire the parent bank service.
        retireMaintenanceParentService();

        /*
         * Restoration must fail specifically because
         * the parent bank service is inactive.
         *
         * Duplicate provisioning is not a valid
         * rejection reason for restoration.
         */
        var failure = assertThrowsExactly(
                CompanyServicePolicyException.class,
                () -> invokeMaintenance(
                        id,
                        CompanyServiceStatus.ENABLED,
                        2L
                )
        );

        assertEquals(
                CompanyServicePolicyException
                        .Reason.INACTIVE_BANK_SERVICE,
                failure.getReason()
        );

        /*
         * Rejected restoration must not modify
         * the persisted status, version or epoch.
         */
        assertPersistedMaintenanceState(
                id,
                CompanyServiceStatus.SUSPENDED,
                2L,
                2L
        );

        // Only the successful suspension audit must exist.
        assertEquals(1, countMaintenanceAudits(id));

        // Original creation records must remain unchanged.
        assertCreationRecordCounts(1);
    }
    /**
     * Restrictive maintenance must not require
     * the retired bank service to become active again.
     *
     * Suspension can still withdraw the stored
     * company provisioning association.
     */
    @Test
    void shouldAllowCompanyServiceSuspensionForRetiredParent() {

        var created = createMaintenanceFixture();

        UUID id = created.id();

        retireMaintenanceParentService();

        var result = invokeMaintenance(
                id,
                CompanyServiceStatus.SUSPENDED,
                1L
        );

        assertEquals(
                CompanyServiceStatus.SUSPENDED,
                result.status()
        );

        assertEquals(2L, result.version());
        assertEquals(2L, result.epoch());

        assertPersistedMaintenanceState(
                id,
                CompanyServiceStatus.SUSPENDED,
                2L,
                2L
        );

        assertEquals(1, countMaintenanceAudits(id));
    }
    /**
     * FR-038 and AT-038:
     *
     * If mandatory success auditing fails after
     * the entity has been flushed, the entire
     * lifecycle mutation must roll back.
     */
    @Test
    void shouldRollbackCompanyServiceMaintenanceWhenAuditFails() {

        var created = createMaintenanceFixture();

        UUID id = created.id();

        AuditLogRepository target =
                AopTestUtils.getUltimateTargetObject(
                        creationAuditRepository
                );

        doThrow(
                new DataAccessResourceFailureException(
                        "Simulated lifecycle audit insertion failure"
                )
        ).when(target)
                .insertCompanyServiceMaintained(
                        any(),
                        any()
                );

        assertThrows(
                DataAccessResourceFailureException.class,
                () -> invokeMaintenance(
                        id,
                        CompanyServiceStatus.SUSPENDED,
                        1L
                )
        );

        /*
         * Reload committed database state.
         *
         * Status, version and epoch must all retain
         * their original values.
         */
        assertPersistedMaintenanceState(
                id,
                CompanyServiceStatus.ENABLED,
                1L,
                1L
        );

        assertEquals(0, countMaintenanceAudits(id));

        // Existing creation evidence remains unaffected.
        assertCreationRecordCounts(1);
    }
    /**
     * FR-037:
     *
     * Two administrators submitting the same expected
     * resource version must not both commit.
     *
     * Each worker uses its own security context and
     * application transaction.
     */
    @Test
    void shouldSerializeConcurrentCompanyServiceMaintenance()
            throws Exception {

        var created = createMaintenanceFixture();

        UUID id = created.id();

        CountDownLatch ready = new CountDownLatch(2);

        CountDownLatch start = new CountDownLatch(1);

        ExecutorService executor =
                Executors.newFixedThreadPool(2);

        try {

            java.util.concurrent.Callable<Boolean> operation = () -> {

                ready.countDown();

                if (!start.await(10, TimeUnit.SECONDS)) {

                    throw new IllegalStateException(
                            "Concurrent maintenance start timed out"
                    );
                }

                try {

                    invokeMaintenance(
                            id,
                            CompanyServiceStatus.SUSPENDED,
                            1L
                    );

                    return true;

                } catch (OptimisticLockException stale) {

                    // Expected outcome for the losing transaction.
                    return false;
                }
            };

            var first = executor.submit(operation);

            var second = executor.submit(operation);

            assertTrue(
                    ready.await(10, TimeUnit.SECONDS)
            );

            start.countDown();

            boolean firstSucceeded =
                    first.get(30, TimeUnit.SECONDS);

            boolean secondSucceeded =
                    second.get(30, TimeUnit.SECONDS);

            /*
             * Exactly one transaction must succeed.
             *
             * Unexpected worker exceptions propagate
             * through Future.get and fail the test.
             */
            assertNotEquals(
                    firstSucceeded,
                    secondSucceeded
            );

            assertPersistedMaintenanceState(
                    id,
                    CompanyServiceStatus.SUSPENDED,
                    2L,
                    2L
            );

            assertEquals(1, countMaintenanceAudits(id));

            assertCreationRecordCounts(1);

        } finally {

            start.countDown();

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
}