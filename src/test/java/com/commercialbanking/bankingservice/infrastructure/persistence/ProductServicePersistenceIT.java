package com.commercialbanking.bankingservice.infrastructure.persistence;

import com.commercialbanking.bankingservice.domain.ProductService;

import jakarta.persistence.EntityManager;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import com.commercialbanking.account.api.AccountProductLockFacade;
import org.springframework.dao.InvalidDataAccessApiUsageException;
import com.commercialbanking.bankingservice.application.ProductServiceParentLocker;
import com.commercialbanking.audit.api.AuditPort;
import com.commercialbanking.audit.api.ProductServiceChangedAudit;
import com.commercialbanking.audit.api.ProductServiceChangedAudit.CompatibilityState;
import com.commercialbanking.audit.api.ProductServiceChangedAudit.EligibilityChange;
import java.util.List;
import java.util.ArrayList;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import java.time.OffsetDateTime;
import com.commercialbanking.bankingservice.application.ProductServiceCompatibilityCommand;
import com.commercialbanking.bankingservice.application.ProductServiceCompatibilityResult;
import com.commercialbanking.bankingservice.application.ProductServiceCompatibilityService;

import com.commercialbanking.bankingservice.domain.policy.ProductServicePrecondition;
import com.commercialbanking.bankingservice.domain.policy.ProductServicePreconditionFailedException;
import com.commercialbanking.bankingservice.domain.policy.ProductServiceMutationPolicy.Decision;

import com.commercialbanking.bank.application.UnauthorizedBankAdminException;

import com.commercialbanking.audit.infrastructure.persistence.AuditLogRepository;

import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.AopTestUtils;
import org.springframework.dao.DataAccessResourceFailureException;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.mockito.Mockito.*;
import com.commercialbanking.audit.api.AuditPort;
import com.commercialbanking.audit.api.ProductServiceChangedAudit;
import com.commercialbanking.audit.api.ProductServiceChangedAudit.CompatibilityState;
import com.commercialbanking.audit.api.ProductServiceChangedAudit.EligibilityChange;
import java.util.ArrayList;

import com.commercialbanking.bankingservice.domain.policy.ProductServicePolicyException;

import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.dao.DataIntegrityViolationException;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import org.springframework.test.context.ActiveProfiles;

import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.SQLException;
import java.sql.Timestamp;

import java.time.Instant;

import java.util.Locale;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * PostgreSQL integration tests for product-service
 * compatibility persistence.
 *
 * Requirements:
 * FR-009 - Compatibility prerequisites.
 * FR-036 - Bank isolation.
 * FR-037 - Concurrent update protection.
 *
 * Uses the existing unified integration testing
 * infrastructure rather than creating new containers.
 *
 * Root bank fixtures are created by banking_owner.
 * Compatibility operations execute as banking_app.
 *
 * Runtime business transactions always roll back.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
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
class ProductServicePersistenceIT {

    private static final String TEST_URL =
            "jdbc:postgresql://127.0.0.1:5434/banking_test";

    private static final String ACTOR =
            "p6-product-service-it";

    private static final Instant CREATED =
            Instant.parse("2026-12-10T10:00:00Z");

    private static final Instant CHANGED =
            CREATED.plusSeconds(60);

    @Autowired
    private ProductServiceRepository repository;

    @Autowired
    private ProductServiceCompatibilityService compatibilityApplication;

    @MockitoSpyBean
    private AuditLogRepository compatibilityAuditRepository;

    @Autowired
    private AuditPort auditPort;

    @Autowired
    private ProductServiceParentLocker parentLocker;

    @Autowired
    private ProductServiceWithdrawalRepository withdrawalRepository;

    @Autowired
    private AccountProductLockFacade productFacade;

    @Autowired
    private EntityManager entityManager;

    @Autowired
    private JdbcTemplate runtime;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private Environment environment;

    private JdbcTemplate owner;

    private TransactionTemplate ownerTransaction;

    private UUID bankId;

    private UUID foreignBankId;

    private UUID productId;

    private UUID foreignProductId;

    private UUID serviceId;

    private UUID foreignServiceId;

    private boolean seeded;

    // ==================================================
    // Test fixture preparation and cleanup
    // ==================================================

    /**
     * Creates isolated root bank fixtures.
     *
     * Verify the database and runtime principal before
     * performing any fixture writes.
     */
    @BeforeEach
    void createFixtures() {

        assertEquals(
                TEST_URL,
                environment.getRequiredProperty(
                        "spring.datasource.url"
                )
        );

        verifyConnection(runtime, "banking_app");

        var ownerDataSource =
                new DriverManagerDataSource();

        ownerDataSource.setUrl(TEST_URL);

        ownerDataSource.setUsername("banking_owner");

        // Never hardcode integration database passwords.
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

        foreignBankId = UUID.randomUUID();

        productId = UUID.randomUUID();

        foreignProductId = UUID.randomUUID();

        serviceId = UUID.randomUUID();

        foreignServiceId = UUID.randomUUID();

        // Commit the root bank fixtures so that they
        // are visible to the separate runtime connection.
        ownerTransaction.executeWithoutResult(tx -> {

            insertBank(bankId);

            insertBank(foreignBankId);
        });

        seeded = true;
    }

    /**
     * Removes only the synthetic root bank fixtures
     * created by the current test execution.
     *
     * All runtime child records have already rolled back.
     */
    @AfterEach
    void removeFixtures() {

        if (!seeded) {

            return;
        }

        verifyConnection(owner, "banking_owner");

        ownerTransaction.executeWithoutResult(tx -> {

            int deleted = owner.update(
                    """
                    DELETE FROM public.bank
                    WHERE id IN (?, ?)
                      AND created_by = ?
                    """,
                    bankId,
                    foreignBankId,
                    ACTOR
            );

            assertEquals(
                    2,
                    deleted,
                    "Expected exactly two synthetic banks"
            );
        });

        seeded = false;
    }

    // ==================================================
    // Test 1 and 2: Initial compatibility persistence
    // ==================================================

    /**
     * Verifies both supported and unsupported
     * compatibility records can be persisted.
     */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldPersistCompatibility(boolean supported) {

        inRollbackTransaction(() -> {

            ProductService saved =
                    repository.saveAndFlush(
                            createCompatibility(
                                    bankId,
                                    productId,
                                    serviceId,
                                    supported
                            )
                    );

            UUID compatibilityId = saved.getId();

            assertEquals(1L, saved.getVersion());

            // Clear the persistence context so the next
            // lookup retrieves the actual database row.
            entityManager.clear();

            ProductService loaded = repository
                    .findByBankIdAndAccountTypeIdAndServiceId(
                            bankId,
                            productId,
                            serviceId
                    )
                    .orElseThrow();

            assertEquals(
                    compatibilityId,
                    loaded.getId()
            );

            assertEquals(
                    bankId,
                    loaded.getBankId()
            );

            assertEquals(
                    productId,
                    loaded.getAccountTypeId()
            );

            assertEquals(
                    serviceId,
                    loaded.getServiceId()
            );

            assertEquals(
                    supported,
                    loaded.isSupported()
            );

            assertEquals(1L, loaded.getVersion());

            assertEquals(
                    ACTOR,
                    loaded.getCreatedBy()
            );

            assertEquals(
                    supported,
                    repository
                            .existsByBankIdAndAccountTypeIdAndServiceIdAndSupportedTrue(
                                    bankId,
                                    productId,
                                    serviceId
                            )
            );
        });
    }

    // ==================================================
    // Test 3: Bank isolation
    // ==================================================

    /**
     * FR-036:
     * Another bank must not retrieve the compatibility
     * mapping through a differently scoped query.
     */
    @Test
    void shouldRestrictCompatibilityToOwningBank() {

        inRollbackTransaction(() -> {

            repository.saveAndFlush(
                    createCompatibility(
                            bankId,
                            productId,
                            serviceId,
                            true
                    )
            );

            entityManager.clear();

            assertTrue(
                    repository
                            .findByBankIdAndAccountTypeIdAndServiceId(
                                    bankId,
                                    productId,
                                    serviceId
                            )
                            .isPresent()
            );

            assertTrue(
                    repository
                            .findByBankIdAndAccountTypeIdAndServiceId(
                                    foreignBankId,
                                    productId,
                                    serviceId
                            )
                            .isEmpty()
            );

            assertFalse(
                    repository
                            .existsByBankIdAndAccountTypeIdAndServiceIdAndSupportedTrue(
                                    foreignBankId,
                                    productId,
                                    serviceId
                            )
            );
        });
    }

    // ==================================================
    // Test 4: Default-deny behavior
    // ==================================================

    /**
     * FR-009:
     * An absent compatibility mapping must not
     * be interpreted as supported.
     */
    @Test
    void shouldTreatMissingCompatibilityAsUnsupported() {

        inRollbackTransaction(() -> {

            assertTrue(
                    repository
                            .findByBankIdAndAccountTypeIdAndServiceId(
                                    bankId,
                                    productId,
                                    serviceId
                            )
                            .isEmpty()
            );

            assertFalse(
                    repository
                            .existsByBankIdAndAccountTypeIdAndServiceIdAndSupportedTrue(
                                    bankId,
                                    productId,
                                    serviceId
                            )
            );
        });
    }

    // ==================================================
    // Test 5: Bank-scoped pessimistic locking
    // ==================================================

    /**
     * Verifies the pessimistic write-lock query can
     * retrieve the correct bank-owned mapping.
     *
     * Actual competing transaction serialization
     * will be tested at the application-service level.
     */
    @Test
    void shouldAcquireBankScopedCompatibilityLock() {

        inRollbackTransaction(() -> {

            ProductService saved =
                    repository.saveAndFlush(
                            createCompatibility(
                                    bankId,
                                    productId,
                                    serviceId,
                                    true
                            )
                    );

            UUID mappingId = saved.getId();

            entityManager.clear();

            ProductService locked =
                    repository.lockByPair(
                            bankId,
                            productId,
                            serviceId
                    ).orElseThrow();

            assertEquals(
                    mappingId,
                    locked.getId()
            );

            assertEquals(
                    bankId,
                    locked.getBankId()
            );

            assertTrue(
                    repository.lockByPair(
                            foreignBankId,
                            productId,
                            serviceId
                    ).isEmpty()
            );
        });
    }

    // ==================================================
    // Test 6: Actual Hibernate version advancement
    // ==================================================

    /**
     * Verifies:
     *
     * Initial creation  -> version 1
     * Withdrawal        -> version 2
     * Restoration       -> version 3
     * Unchanged update  -> version 3
     *
     * Downstream eligibility invalidation is not part
     * of this isolated persistence test.
     */
    @Test
    void shouldAdvanceVersionOnlyForChangedCompatibility() {

        inRollbackTransaction(() -> {

            ProductService saved =
                    repository.saveAndFlush(
                            createCompatibility(
                                    bankId,
                                    productId,
                                    serviceId,
                                    true
                            )
                    );

            UUID mappingId = saved.getId();

            assertEquals(1L, saved.getVersion());

            entityManager.clear();

            ProductService compatibility =
                    repository.lockByPair(
                            bankId,
                            productId,
                            serviceId
                    ).orElseThrow();

            // Withdraw compatibility.
            assertTrue(
                    compatibility.updateSupported(
                            false,
                            CHANGED
                    )
            );

            ProductService withdrawn =
                    repository.saveAndFlush(compatibility);

            assertFalse(withdrawn.isSupported());

            assertEquals(2L, withdrawn.getVersion());

            entityManager.clear();

            assertFalse(
                    repository
                            .existsByBankIdAndAccountTypeIdAndServiceIdAndSupportedTrue(
                                    bankId,
                                    productId,
                                    serviceId
                            )
            );

            // Restore only the local compatibility flag.
            // This must not automatically restore user grants.
            ProductService current =
                    repository.lockByPair(
                            bankId,
                            productId,
                            serviceId
                    ).orElseThrow();

            assertTrue(
                    current.updateSupported(
                            true,
                            CHANGED.plusSeconds(60)
                    )
            );

            ProductService restored =
                    repository.saveAndFlush(current);

            assertTrue(restored.isSupported());

            assertEquals(3L, restored.getVersion());

            entityManager.clear();

            ProductService unchanged =
                    repository.lockByPair(
                            bankId,
                            productId,
                            serviceId
                    ).orElseThrow();

            Instant previousUpdate =
                    unchanged.getUpdatedAt();

            // Repeating the same decision must not
            // mark the entity as modified.
            assertFalse(
                    unchanged.updateSupported(
                            true,
                            CHANGED.plusSeconds(120)
                    )
            );

            repository.saveAndFlush(unchanged);

            entityManager.clear();

            ProductService reloaded = repository
                    .findByBankIdAndAccountTypeIdAndServiceId(
                            bankId,
                            productId,
                            serviceId
                    ).orElseThrow();

            assertEquals(
                    mappingId,
                    reloaded.getId()
            );

            assertEquals(3L, reloaded.getVersion());

            assertEquals(
                    previousUpdate,
                    reloaded.getUpdatedAt()
            );

            assertTrue(reloaded.isSupported());
        });
    }

    // ==================================================
    // Test 7: Duplicate mapping protection
    // ==================================================

    /**
     * Different mapping IDs must not permit duplicate
     * account product and service associations.
     */
    @Test
    void shouldRejectDuplicateProductServicePair() {

        DataIntegrityViolationException failure =
                assertThrows(
                        DataIntegrityViolationException.class,
                        () -> inRollbackTransaction(() -> {

                            repository.saveAndFlush(
                                    createCompatibility(
                                            bankId,
                                            productId,
                                            serviceId,
                                            true
                                    )
                            );

                            repository.saveAndFlush(
                                    createCompatibility(
                                            bankId,
                                            productId,
                                            serviceId,
                                            false
                                    )
                            );
                        })
                );

        assertSqlState(
                failure,
                "23505",
                "uq_product_service_pair"
        );
    }

    // ==================================================
    // Test 8: Foreign-bank product protection
    // ==================================================

    /**
     * The composite account product foreign key
     * must reject a product belonging to another bank.
     */
    @Test
    void shouldRejectForeignBankProduct() {

        DataIntegrityViolationException failure =
                assertThrows(
                        DataIntegrityViolationException.class,
                        () -> inRollbackTransaction(() -> {

                            repository.saveAndFlush(
                                    createCompatibility(
                                            bankId,
                                            foreignProductId,
                                            serviceId,
                                            true
                                    )
                            );
                        })
                );

        assertSqlState(
                failure,
                "23503",
                "fk_product_service_product"
        );
    }

    // ==================================================
    // Test 9: Foreign-bank service protection
    // ==================================================

    /**
     * The composite service foreign key must reject
     * a service belonging to another bank.
     */
    @Test
    void shouldRejectForeignBankService() {

        DataIntegrityViolationException failure =
                assertThrows(
                        DataIntegrityViolationException.class,
                        () -> inRollbackTransaction(() -> {

                            repository.saveAndFlush(
                                    createCompatibility(
                                            bankId,
                                            productId,
                                            foreignServiceId,
                                            true
                                    )
                            );
                        })
                );

        assertSqlState(
                failure,
                "23503",
                "fk_product_service_service"
        );
    }

    // ==================================================
    // Test 10: Restricted runtime privileges
    // ==================================================

    /**
     * Verify the runtime privilege boundary without
     * attempting destructive database operations.
     */
    @Test
    void shouldPreserveRestrictedRuntimePrivileges() {

        assertTrue(hasPrivilege("SELECT"));

        assertTrue(hasPrivilege("INSERT"));

        assertTrue(hasPrivilege("UPDATE"));

        assertFalse(hasPrivilege("DELETE"));

        assertFalse(hasPrivilege("TRUNCATE"));
    }

    // ==================================================
    // Fixture creation helpers
    // ==================================================

    /**
     * Creates an isolated synthetic bank.
     *
     * The uppercase code follows our existing
     * bank code database constraint.
     */
    private void insertBank(UUID id) {

        String bankCode =
                "P6PS_" + id.toString()
                        .replace("-", "")
                        .substring(0, 15)
                        .toUpperCase(Locale.ROOT);

        Timestamp timestamp =
                Timestamp.from(CREATED);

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
                    ?, ?,
                    'P6 Compatibility Integration Bank',
                    'support@example.test',
                    ?, ?, ?, 1
                )
                """,
                id,
                bankCode,
                ACTOR,
                timestamp,
                timestamp
        );
    }

    /**
     * Creates a synthetic account product through
     * the restricted runtime database connection.
     *
     * Uses the existing approved DDA product family.
     */
    private void insertProduct(
            UUID id,
            UUID owningBank
    ) {

        Timestamp timestamp =
                Timestamp.from(CREATED);

        runtime.update(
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
                    'COMM_DDA',
                    'DDA',
                    'Commercial Checking',
                    false,
                    'ACTIVE',
                    ?, ?, ?, 1
                )
                """,
                id,
                owningBank,
                ACTOR,
                timestamp,
                timestamp
        );
    }

    /**
     * Creates a minimal synthetic service definition.
     *
     * Permission mappings are not required for these
     * isolated foreign-key and persistence tests.
     */
    private void insertService(
            UUID id,
            UUID owningBank
    ) {

        Timestamp timestamp =
                Timestamp.from(CREATED);

        runtime.update(
                """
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
                    ?, ?,
                    'STATEMENTS',
                    'Account Statements',
                    'ACCOUNT',
                    'ACTIVE',
                    ?, ?, ?, 1, 1
                )
                """,
                id,
                owningBank,
                ACTOR,
                timestamp,
                timestamp
        );
    }

    /**
     * Creates a compatibility mapping using the supplied
     * parent identities and a generated mapping ID.
     */
    private ProductService createCompatibility(
            UUID owningBank,
            UUID accountType,
            UUID service,
            boolean supported
    ) {

        return ProductService.create(
                UUID.randomUUID(),
                owningBank,
                accountType,
                service,
                supported,
                ACTOR,
                CREATED
        );
    }

    // ==================================================
    // Transaction and database safety helpers
    // ==================================================

    /**
     * Executes runtime operations in one transaction.
     *
     * All child fixtures and compatibility records are
     * rolled back, including when an assertion fails.
     */
    private void inRollbackTransaction(Runnable work) {

        TransactionTemplate transaction =
                new TransactionTemplate(
                        transactionManager
                );

        transaction.executeWithoutResult(status -> {

            try {

                insertProduct(
                        productId,
                        bankId
                );

                insertProduct(
                        foreignProductId,
                        foreignBankId
                );

                insertService(
                        serviceId,
                        bankId
                );

                insertService(
                        foreignServiceId,
                        foreignBankId
                );

                work.run();

            } finally {

                status.setRollbackOnly();
            }
        });
    }

    /**
     * Prevents accidental fixture operations against
     * the development or production database.
     */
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
     * Checks the effective PostgreSQL table privileges
     * of the application runtime role.
     */
    private boolean hasPrivilege(String privilege) {

        return Boolean.TRUE.equals(
                runtime.queryForObject(
                        """
                        SELECT has_table_privilege(
                            current_user,
                            'public.product_service',
                            ?
                        )
                        """,
                        Boolean.class,
                        privilege
                )
        );
    }

    /**
     * Verifies the exact PostgreSQL SQLState and
     * constraint associated with a rejected operation.
     *
     * Do not allow an unrelated database exception
     * to satisfy a negative integration test.
     */
    private void assertSqlState(
            Throwable failure,
            String expectedState,
            String expectedConstraint
    ) {

        Throwable current = failure;

        while (current != null) {

            if (current instanceof SQLException sql
                    && expectedState.equals(
                    sql.getSQLState()
            )) {

                assertNotNull(sql.getMessage());

                assertTrue(
                        sql.getMessage()
                                .contains(expectedConstraint),
                        "Expected constraint: "
                                + expectedConstraint
                );

                return;
            }

            current = current.getCause();
        }

        fail(
                "Expected PostgreSQL SQLState "
                        + expectedState,
                failure
        );
    }
    /**
     * The cross-module facade must require an existing
     * transaction rather than creating a short-lived lock.
     */
    @Test
    void shouldRejectProductLockWithoutTransaction() {

        assertThrows(
                IllegalTransactionStateException.class,
                () -> productFacade.lockProduct(
                        bankId,
                        productId
                )
        );
    }

    /**
     * The complete parent locking coordinator must also
     * participate in an existing business transaction.
     */
    @Test
    void shouldRejectParentLockingWithoutTransaction() {

        assertThrows(
                IllegalTransactionStateException.class,
                () -> parentLocker.lockAndValidate(
                        bankId,
                        productId,
                        serviceId,
                        true
                )
        );
    }

    /**
     * Executes the actual account product and bank service
     * lock queries against PostgreSQL.
     *
     * Verifies both an absent mapping and a persisted mapping
     * through the real cross-module facade.
     */
    @Test
    void shouldLockAndValidateActualCompatibilityParents() {

        inRollbackTransaction(() -> {

            // Both parents exist, but no compatibility
            // mapping has been created yet.
            assertTrue(
                    parentLocker.lockAndValidate(
                            bankId,
                            productId,
                            serviceId,
                            true
                    ).isEmpty()
            );

            ProductService saved =
                    repository.saveAndFlush(
                            createCompatibility(
                                    bankId,
                                    productId,
                                    serviceId,
                                    true
                            )
                    );

            UUID expectedId = saved.getId();

            entityManager.clear();

            // Reacquire the existing mapping through
            // the bank-scoped locking coordinator.
            ProductService locked =
                    parentLocker.lockAndValidate(
                            bankId,
                            productId,
                            serviceId,
                            true
                    ).orElseThrow();

            assertEquals(
                    expectedId,
                    locked.getId()
            );

            assertEquals(1L, locked.getVersion());

            assertTrue(locked.isSupported());
        });
    }

    /**
     * Actual database-backed parent queries must conceal
     * foreign-bank products and services.
     */
    @Test
    void shouldRejectForeignCompatibilityParents() {

        inRollbackTransaction(() -> {

            var foreignProductFailure = assertThrowsExactly(
                    ProductServicePolicyException.class,
                    () -> parentLocker.lockAndValidate(
                            bankId,
                            foreignProductId,
                            serviceId,
                            true
                    )
            );

            assertEquals(
                    ProductServicePolicyException.Reason
                            .RESOURCE_NOT_FOUND,
                    foreignProductFailure.getReason()
            );

            var foreignServiceFailure = assertThrowsExactly(
                    ProductServicePolicyException.class,
                    () -> parentLocker.lockAndValidate(
                            bankId,
                            productId,
                            foreignServiceId,
                            true
                    )
            );

            assertEquals(
                    ProductServicePolicyException.Reason
                            .RESOURCE_NOT_FOUND,
                    foreignServiceFailure.getReason()
            );
        });
    }
    /**
     * Downstream withdrawal must never run in an
     * independent transaction.
     *
     * It must remain atomic with compatibility
     * maintenance and success auditing.
     */
    @Test
    void shouldRejectEligibilityWithdrawalWithoutTransaction() {

        assertThrows(

                IllegalTransactionStateException.class,

                () -> withdrawalRepository.withdrawEligible(

                        bankId,

                        productId,

                        serviceId,

                        "Approved compatibility withdrawal",

                        CHANGED
                )
        );
    }
    /**
     * Missing compatibility must prevent downstream
     * eligibility withdrawal.
     *
     * Spring translates the repository's IllegalStateException
     * into InvalidDataAccessApiUsageException.
     */
    @Test
    void shouldRejectWithdrawalForMissingCompatibility() {

        inRollbackTransaction(() -> {

            var failure = assertThrowsExactly(

                    InvalidDataAccessApiUsageException.class,

                    () -> withdrawalRepository.withdrawEligible(

                            bankId,

                            productId,

                            serviceId,

                            "Approved compatibility withdrawal",

                            CHANGED
                    )
            );

            // Verify the original guard failure rather than
            // accepting an unrelated persistence exception.
            Throwable cause = failure.getMostSpecificCause();

            assertEquals(
                    IllegalStateException.class,
                    cause.getClass()
            );

            assertEquals(
                    "Withdrawn compatibility is required",
                    cause.getMessage()
            );
        });
    }
    /**
     * Eligibility withdrawal must not execute while
     * product-service compatibility remains supported.
     */
    @Test
    void shouldRejectWithdrawalForSupportedCompatibility() {

        inRollbackTransaction(() -> {

            repository.saveAndFlush(

                    createCompatibility(

                            bankId,

                            productId,

                            serviceId,

                            true
                    )
            );

            var failure = assertThrowsExactly(

                    InvalidDataAccessApiUsageException.class,

                    () -> withdrawalRepository.withdrawEligible(

                            bankId,

                            productId,

                            serviceId,

                            "Approved compatibility withdrawal",

                            CHANGED
                    )
            );

            // Confirm the exception originated from the
            // intended compatibility-state validation.
            Throwable cause = failure.getMostSpecificCause();

            assertEquals(
                    IllegalStateException.class,
                    cause.getClass()
            );

            assertEquals(
                    "Withdrawn compatibility is required",
                    cause.getMessage()
            );

            // Rejection must preserve the original
            // supported compatibility decision.
            assertTrue(

                    repository
                            .existsByBankIdAndAccountTypeIdAndServiceIdAndSupportedTrue(

                                    bankId,

                                    productId,

                                    serviceId
                            )
            );
        });
    }
    /**
     * A compatibility withdrawal can be valid even
     * when no company accounts currently depend on it.
     *
     * This test executes the actual PostgreSQL
     * withdrawal statement using the runtime role.
     */
    @Test
    void shouldReturnEmptyWhenNoEligibilityIsAffected() {

        inRollbackTransaction(() -> {

            ProductService mapping =
                    repository.saveAndFlush(

                            createCompatibility(

                                    bankId,

                                    productId,

                                    serviceId,

                                    true
                            )
                    );

            // Acquire the real product, service and
            // compatibility locks before the mutation.
            ProductService locked =
                    parentLocker.lockAndValidate(

                            bankId,

                            productId,

                            serviceId,

                            false

                    ).orElseThrow();

            assertEquals(
                    mapping.getId(),
                    locked.getId()
            );

            // Persist compatibility withdrawal first.
            assertTrue(

                    locked.updateSupported(
                            false,
                            CHANGED
                    )
            );

            ProductService withdrawn =
                    repository.saveAndFlush(locked);

            assertFalse(withdrawn.isSupported());

            assertEquals(
                    2L,
                    withdrawn.getVersion()
            );

            // Execute the real downstream invalidation.
            var affected =
                    withdrawalRepository.withdrawEligible(

                            bankId,

                            productId,

                            serviceId,

                            "Approved compatibility withdrawal",

                            CHANGED
                    );

            assertTrue(affected.isEmpty());

            // The original compatibility decision
            // remains withdrawn.
            assertFalse(

                    repository
                            .existsByBankIdAndAccountTypeIdAndServiceIdAndSupportedTrue(

                                    bankId,

                                    productId,

                                    serviceId
                            )
            );
        });
    }
    /**
     * Creates trusted synthetic audit evidence for
     * compatibility persistence integration tests.
     *
     * This test helper does not replace production
     * Bank Admin authorization.
     */
    private ProductServiceChangedAudit compatibilityAudit(

            UUID compatibilityId,

            UUID correlationId,

            CompatibilityState before,

            CompatibilityState after,

            List<EligibilityChange> affected

    ) {

        return new ProductServiceChangedAudit(

                bankId,

                ACTOR,

                compatibilityId,

                productId,

                serviceId,

                correlationId,

                CHANGED,

                "Approved compatibility withdrawal",

                before,

                after,

                affected
        );
    }

    /**
     * Converts actual PostgreSQL withdrawal results
     * into immutable audit evidence.
     */
    private List<EligibilityChange> toEligibilityAuditChanges(

            List<ProductServiceWithdrawalRepository
                    .EligibilityWithdrawal> affected

    ) {

        return affected.stream()

                .map(change -> new EligibilityChange(

                        change.eligibilityId(),

                        change.companyId(),

                        change.previousVersion(),

                        change.currentVersion(),

                        change.previousEpoch(),

                        change.currentEpoch()
                ))

                .toList();
    }

    /**
     * Counts audit records for the exact synthetic
     * operation and authorized bank.
     */
    private int countCompatibilityAudits(
            UUID correlationId
    ) {

        Integer count = runtime.queryForObject(

                """
                SELECT COUNT(*)
                FROM public.audit_log
                WHERE bank_id = ?
                  AND correlation_id = ?
                  AND actor_ref = ?
                """,

                Integer.class,

                bankId,

                correlationId,

                ACTOR
        );

        assertNotNull(count);

        return count;
    }

    /**
     * Removes only audit records created by the current
     * committed integration-test operation.
     *
     * Production audit records remain append-only.
     * This cleanup is restricted to isolated test fixtures.
     */
    private void removeCompatibilityAuditFixtures(
            UUID correlationId
    ) {

        verifyConnection(owner, "banking_owner");

        ownerTransaction.executeWithoutResult(tx -> {

            owner.update(

                    """
                    DELETE FROM public.audit_log
                    WHERE bank_id = ?
                      AND correlation_id = ?
                      AND actor_ref = ?
                      AND target_type IN (
                          'PRODUCT_SERVICE',
                          'ACCOUNT_ELIGIBILITY'
                      )
                    """,

                    bankId,

                    correlationId,

                    ACTOR
            );
        });
    }
    /**
     * FR-038:
     *
     * A success audit must participate in the existing
     * business transaction.
     *
     * AuditWriter must not silently create a separate
     * transaction for successful mutation evidence.
     */
    @Test
    void shouldRejectCompatibilityAuditWithoutTransaction() {

        var event = compatibilityAudit(

                UUID.randomUUID(),

                UUID.randomUUID(),

                null,

                new CompatibilityState(true, 1L),

                List.of()
        );

        assertThrows(

                IllegalTransactionStateException.class,

                () -> auditPort
                        .appendProductServiceChangeSuccess(event)
        );

        assertEquals(

                0,

                countCompatibilityAudits(
                        event.correlationId()
                )
        );
    }
    /**
     * Verifies real PostgreSQL JSONB persistence.
     *
     * Creation must have a SQL NULL before-state.
     * Restoration must contain both persisted versions.
     *
     * All synthetic writes are rolled back by the
     * existing integration test transaction helper.
     */
    @Test
    void shouldPersistCompatibilityCreationAndRestorationAudits() {

        inRollbackTransaction(() -> {

            UUID creationCorrelation = UUID.randomUUID();

            UUID restorationCorrelation = UUID.randomUUID();

            /*
             * Create an initially unsupported compatibility.
             */
            ProductService created = repository.saveAndFlush(

                    createCompatibility(

                            bankId,

                            productId,

                            serviceId,

                            false
                    )
            );

            UUID compatibilityId = created.getId();

            auditPort.appendProductServiceChangeSuccess(

                    compatibilityAudit(

                            compatibilityId,

                            creationCorrelation,

                            null,

                            new CompatibilityState(
                                    false,
                                    created.getVersion()
                            ),

                            List.of()
                    )
            );

            /*
             * Verify the actual stored JSONB values.
             *
             * JSON equality checks the expected attributes
             * without depending on textual key ordering.
             */
            Integer creationRows = runtime.queryForObject(

                    """
                    SELECT COUNT(*)
                    FROM public.audit_log
                    WHERE bank_id = ?
                      AND company_id IS NULL
                      AND actor_ref = ?
                      AND correlation_id = ?
                      AND action = 'PRODUCT_SERVICE.CREATE'
                      AND target_type = 'PRODUCT_SERVICE'
                      AND target_ref = ?
                      AND outcome = 'SUCCESS'
                      AND before_state IS NULL
                      AND after_state = jsonb_build_object(
                          'accountTypeId', CAST(? AS text),
                          'serviceId', CAST(? AS text),
                          'supported', false,
                          'version', 1,
                          'affectedEligibilityCount', 0
                      )
                    """,

                    Integer.class,

                    bankId,

                    ACTOR,

                    creationCorrelation,

                    compatibilityId.toString(),

                    productId.toString(),

                    serviceId.toString()
            );

            assertEquals(1, creationRows);

            assertEquals(

                    1,

                    countCompatibilityAudits(
                            creationCorrelation
                    )
            );

            /*
             * Restore compatibility without restoring
             * any downstream eligibility.
             */
            ProductService locked =
                    parentLocker.lockAndValidate(

                            bankId,

                            productId,

                            serviceId,

                            true

                    ).orElseThrow();

            assertTrue(

                    locked.updateSupported(
                            true,
                            CHANGED
                    )
            );

            ProductService restored =
                    repository.saveAndFlush(locked);

            assertEquals(
                    2L,
                    restored.getVersion()
            );

            auditPort.appendProductServiceChangeSuccess(

                    compatibilityAudit(

                            compatibilityId,

                            restorationCorrelation,

                            new CompatibilityState(
                                    false,
                                    1L
                            ),

                            new CompatibilityState(
                                    true,
                                    2L
                            ),

                            List.of()
                    )
            );

            Integer restorationRows =
                    runtime.queryForObject(

                            """
                            SELECT COUNT(*)
                            FROM public.audit_log
                            WHERE bank_id = ?
                              AND company_id IS NULL
                              AND correlation_id = ?
                              AND actor_ref = ?
                              AND action = 'PRODUCT_SERVICE.RESTORE'
                              AND target_type = 'PRODUCT_SERVICE'
                              AND target_ref = ?
                              AND outcome = 'SUCCESS'
                              AND before_state = jsonb_build_object(
                                  'accountTypeId', CAST(? AS text),
                                  'serviceId', CAST(? AS text),
                                  'supported', false,
                                  'version', 1
                              )
                              AND after_state = jsonb_build_object(
                                  'accountTypeId', CAST(? AS text),
                                  'serviceId', CAST(? AS text),
                                  'supported', true,
                                  'version', 2,
                                  'affectedEligibilityCount', 0
                              )
                            """,

                            Integer.class,

                            bankId,

                            restorationCorrelation,

                            ACTOR,

                            compatibilityId.toString(),

                            productId.toString(),

                            serviceId.toString(),

                            productId.toString(),

                            serviceId.toString()
                    );

            assertEquals(1, restorationRows);

            assertEquals(

                    1,

                    countCompatibilityAudits(
                            restorationCorrelation
                    )
            );
        });
    }
    /**
     * FR-009, FR-028, FR-036 and FR-038:
     *
     * Compatibility withdrawal and all affected
     * eligibility audits must commit together.
     */
    @Test
    void shouldCommitCompatibilityAndEligibilityWithdrawalAudits() {

        withWithdrawalFixtures(fixtures -> {

            UUID correlationId = UUID.randomUUID();

            TransactionTemplate transaction =
                    new TransactionTemplate(
                            transactionManager
                    );

            var paths = fixtures.eligiblePaths();

            var beforeStates = paths.stream()
                    .map(this::readEligibility)
                    .toList();

            try {

                UUID compatibilityId = transaction.execute(tx -> {

                    ProductService current = repository

                            .findByBankIdAndAccountTypeIdAndServiceId(

                                    bankId,

                                    productId,

                                    serviceId
                            )

                            .orElseThrow();

                    UUID mappingId = current.getId();

                    // Execute the real compatibility and
                    // downstream eligibility mutations.
                    var affected = withdrawTargetCompatibility();

                    assertEquals(2, affected.size());

                    auditPort.appendProductServiceChangeSuccess(

                            compatibilityAudit(

                                    mappingId,

                                    correlationId,

                                    new CompatibilityState(
                                            true,
                                            1L
                                    ),

                                    new CompatibilityState(
                                            false,
                                            2L
                                    ),

                                    toEligibilityAuditChanges(
                                            affected
                                    )
                            )
                    );

                    return mappingId;
                });

                assertNotNull(compatibilityId);

                /*
                 * Verify committed database state.
                 *
                 * One parent audit plus two child audits.
                 */
                assertEquals(

                        3,

                        countCompatibilityAudits(
                                correlationId
                        )
                );

                Integer parentRows = runtime.queryForObject(

                        """
                        SELECT COUNT(*)
                        FROM public.audit_log
                        WHERE bank_id = ?
                          AND company_id IS NULL
                          AND actor_ref = ?
                          AND correlation_id = ?
                          AND action = 'PRODUCT_SERVICE.WITHDRAW'
                          AND target_type = 'PRODUCT_SERVICE'
                          AND target_ref = ?
                          AND outcome = 'SUCCESS'
                          AND reason = ?
                          AND before_state = jsonb_build_object(
                              'accountTypeId', CAST(? AS text),
                              'serviceId', CAST(? AS text),
                              'supported', true,
                              'version', 1
                          )
                          AND after_state = jsonb_build_object(
                              'accountTypeId', CAST(? AS text),
                              'serviceId', CAST(? AS text),
                              'supported', false,
                              'version', 2,
                              'affectedEligibilityCount', 2
                          )
                        """,

                        Integer.class,

                        bankId,

                        ACTOR,

                        correlationId,

                        compatibilityId.toString(),

                        "Approved compatibility withdrawal",

                        productId.toString(),

                        serviceId.toString(),

                        productId.toString(),

                        serviceId.toString()
                );

                assertEquals(1, parentRows);

                /*
                 * Verify the exact two affected company
                 * scopes and their resulting generations.
                 */
                for (int index = 0; index < 2; index++) {

                    EligibilityFixture path =
                            paths.get(index);

                    Integer childRows =
                            runtime.queryForObject(

                                    """
                                    SELECT COUNT(*)
                                    FROM public.audit_log
                                    WHERE bank_id = ?
                                      AND company_id = ?
                                      AND actor_ref = ?
                                      AND correlation_id = ?
                                      AND action =
                                          'ACCOUNT_ELIGIBILITY.WITHDRAW'
                                      AND target_type =
                                          'ACCOUNT_ELIGIBILITY'
                                      AND target_ref = ?
                                      AND outcome = 'SUCCESS'
                                      AND reason = ?
                                      AND before_state = jsonb_build_object(
                                          'status', 'ELIGIBLE',
                                          'version', 1,
                                          'epoch', 1
                                      )
                                      AND after_state = jsonb_build_object(
                                          'status', 'INELIGIBLE',
                                          'version', 2,
                                          'epoch', 2,
                                          'compatibilityId',
                                          CAST(? AS text)
                                      )
                                    """,

                                    Integer.class,

                                    bankId,

                                    path.companyId(),

                                    ACTOR,

                                    correlationId,

                                    path.eligibilityId()
                                            .toString(),

                                    "Approved compatibility withdrawal",

                                    compatibilityId.toString()
                            );

                    assertEquals(1, childRows);

                    assertEquals(

                            new EligibilityState(

                                    "INELIGIBLE",

                                    2L,

                                    2L,

                                    "Approved compatibility withdrawal",

                                    CHANGED
                            ),

                            readEligibility(path)
                    );
                }

                /*
                 * The other four eligibility paths must
                 * retain their complete original state.
                 */
                for (int index = 2;
                     index < paths.size();
                     index++) {

                    assertEquals(

                            beforeStates.get(index),

                            readEligibility(
                                    paths.get(index)
                            )
                    );
                }

                // Verify the originating compatibility
                // withdrawal was also committed.
                assertFalse(

                        repository
                                .existsByBankIdAndAccountTypeIdAndServiceIdAndSupportedTrue(

                                        bankId,

                                        productId,

                                        serviceId
                                )
                );

            } finally {

                // Remove audit fixtures before deleting
                // their referenced synthetic companies.
                removeCompatibilityAuditFixtures(
                        correlationId
                );
            }
        });
    }
    /**
     * AT-038:
     *
     * A real PostgreSQL failure during a child audit
     * insertion must roll back compatibility withdrawal,
     * all eligibility changes and earlier audit inserts.
     *
     * Invalid foreign-bank audit metadata is deliberately
     * constructed only for this negative integration test.
     */
    @Test
    void shouldRollbackCompatibilityWhenChildAuditInsertionFails() {

        withWithdrawalFixtures(fixtures -> {

            UUID correlationId = UUID.randomUUID();

            var paths = fixtures.eligiblePaths();

            List<EligibilityState> beforeStates =
                    paths.stream()
                            .map(this::readEligibility)
                            .toList();

            TransactionTemplate transaction =
                    new TransactionTemplate(
                            transactionManager
                    );

            try {

                var failure = assertThrows(

                        DataIntegrityViolationException.class,

                        () -> transaction.executeWithoutResult(tx -> {

                            ProductService current =
                                    repository

                                            .findByBankIdAndAccountTypeIdAndServiceId(

                                                    bankId,

                                                    productId,

                                                    serviceId
                                            )

                                            .orElseThrow();

                            UUID compatibilityId =
                                    current.getId();

                            /*
                             * Perform the real business
                             * mutations before auditing.
                             */
                            var affected =
                                    withdrawTargetCompatibility();

                            assertEquals(2, affected.size());

                            List<EligibilityChange> changes =
                                    new ArrayList<>(

                                            toEligibilityAuditChanges(
                                                    affected
                                            )
                                    );

                            EligibilityChange second =
                                    changes.get(1);

                            /*
                             * Deliberately replace the company
                             * identity of the second child.
                             *
                             * Path 5 belongs to foreignBankId.
                             * PostgreSQL must reject that company
                             * under bankId's audit scope.
                             */
                            changes.set(

                                    1,

                                    new EligibilityChange(

                                            second.eligibilityId(),

                                            paths.get(5)
                                                    .companyId(),

                                            second.previousVersion(),

                                            second.currentVersion(),

                                            second.previousEpoch(),

                                            second.currentEpoch()
                                    )
                            );

                            /*
                             * The writer inserts:
                             *
                             * 1. Valid parent audit.
                             * 2. Valid first child audit.
                             * 3. Invalid foreign-bank child.
                             *
                             * The third insert must fail.
                             */
                            auditPort
                                    .appendProductServiceChangeSuccess(

                                            compatibilityAudit(

                                                    compatibilityId,

                                                    correlationId,

                                                    new CompatibilityState(
                                                            true,
                                                            1L
                                                    ),

                                                    new CompatibilityState(
                                                            false,
                                                            2L
                                                    ),

                                                    changes
                                            )
                                    );
                        })
                );

                /*
                 * Verify the exact PostgreSQL constraint.
                 *
                 * An unrelated exception must not satisfy
                 * the expected audit failure test.
                 */
                assertSqlState(

                        failure,

                        "23503",

                        "fk_audit_company"
                );

                /*
                 * The parent compatibility mutation
                 * must have been rolled back.
                 */
                ProductService persisted =
                        repository

                                .findByBankIdAndAccountTypeIdAndServiceId(

                                        bankId,

                                        productId,

                                        serviceId
                                )

                                .orElseThrow();

                assertTrue(
                        persisted.isSupported()
                );

                assertEquals(

                        1L,

                        persisted.getVersion()
                );

                /*
                 * All six eligibility records must
                 * retain their original committed state.
                 */
                assertEquals(

                        beforeStates,

                        paths.stream()
                                .map(this::readEligibility)
                                .toList()
                );

                /*
                 * Even the previously successful parent
                 * and first child audit inserts must vanish.
                 */
                assertEquals(

                        0,

                        countCompatibilityAudits(
                                correlationId
                        )
                );

            } finally {

                removeCompatibilityAuditFixtures(
                        correlationId
                );
            }
        });
    }
// P6.6.4C.2: paste these members INSIDE ProductServicePersistenceIT.
    // Do not paste a second copy of any existing method or record.

    private record EligibilityFixture(UUID bankId, UUID productId, UUID serviceId,
                                      UUID companyId, UUID accountId, UUID linkId, UUID companyServiceId,
                                      UUID eligibilityId, boolean initiallyEligible) {}

    private record WithdrawalFixtures(UUID savingsProductId, UUID balanceServiceId,
                                      List<EligibilityFixture> eligiblePaths) {}

    private record EligibilityState(String status, long version, long epoch,
                                    String reason, Instant updatedAt) {}

    private EligibilityFixture newEligibilityFixture(UUID bank, UUID product,
                                                     UUID service, boolean eligible) {
        return new EligibilityFixture(bank, product, service, UUID.randomUUID(),
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), eligible);
    }

    // The owner connection is used only for isolated committed fixture setup.
    private void seedWithdrawalProduct(UUID id, UUID bank, String code,
                                       String family, String name, boolean interestBearing) {
        Timestamp time = Timestamp.from(CREATED);
        assertEquals(1, owner.update("""
                INSERT INTO public.account_type (id, bank_id, product_code, family,
                    display_name, interest_bearing, status, created_by, created_at,
                    updated_at, version)
                VALUES (?, ?, ?, ?, ?, ?, 'ACTIVE', ?, ?, ?, 1)
                """, id, bank, code, family, name, interestBearing, ACTOR, time, time));
    }

    private void seedWithdrawalService(UUID id, UUID bank, String code, String name) {
        Timestamp time = Timestamp.from(CREATED);
        assertEquals(1, owner.update("""
                INSERT INTO public.bank_service (id, bank_id, service_code, display_name,
                    scope, status, created_by, created_at, updated_at, version, epoch)
                VALUES (?, ?, ?, ?, 'ACCOUNT', 'ACTIVE', ?, ?, ?, 1, 1)
                """, id, bank, code, name, ACTOR, time, time));
    }

    private void seedWithdrawalCompatibility(UUID bank, UUID product, UUID service) {
        Timestamp time = Timestamp.from(CREATED);
        assertEquals(1, owner.update("""
                INSERT INTO public.product_service (id, bank_id, account_type_id,
                    service_id, supported, created_by, created_at, updated_at, version)
                VALUES (?, ?, ?, ?, true, ?, ?, ?, 1)
                """, UUID.randomUUID(), bank, product, service, ACTOR, time, time));
    }

    private void seedEligibilityPath(EligibilityFixture p) {
        Timestamp time = Timestamp.from(CREATED);
        String customer = "P6-CUSTOMER-" + p.companyId();
        assertEquals(1, owner.update("""
                INSERT INTO public.company (id, bank_id, customer_ref, legal_name,
                    entity_type, contact_name, contact_email, representative_ref,
                    relationship_status, digital_status, activated_at, created_by,
                    created_at, updated_at, version, epoch)
                VALUES (?, ?, ?, ?, 'LLC', 'Integration Contact', 'eligibility@example.test',
                    'verified-representative', 'APPROVED', 'ACTIVE', ?, ?, ?, ?, 1, 1)
                """, p.companyId(), p.bankId(), customer, "P6 Company " + p.companyId(),
                time, ACTOR, time, time));

        // Source inventory INSERT is intentionally not available to banking_app.
        assertEquals(1, owner.update("""
                INSERT INTO public.bank_account (id, bank_id, source_account_ref,
                    owner_customer_ref, account_type_id, title, last_four, purpose,
                    currency, status, created_at, updated_at, version, epoch)
                VALUES (?, ?, ?, ?, ?, 'Integration Account', '4521', 'OPERATING',
                    'USD', 'ACTIVE', ?, ?, 1, 1)
                """, p.accountId(), p.bankId(), "P6-ACCOUNT-" + p.accountId(), customer,
                p.productId(), time, time));
        assertEquals(1, owner.update("""
                INSERT INTO public.company_account_link (id, bank_id, company_id,
                    account_id, status, ended_at, created_by, created_at, updated_at, version)
                VALUES (?, ?, ?, ?, 'LINKED', NULL, ?, ?, ?, 1)
                """, p.linkId(), p.bankId(), p.companyId(), p.accountId(), ACTOR, time, time));
        assertEquals(1, owner.update("""
                INSERT INTO public.company_service (id, bank_id, company_id, service_id,
                    status, created_by, created_at, updated_at, version, epoch, reason)
                VALUES (?, ?, ?, ?, 'ENABLED', ?, ?, ?, 1, 1, 'Approved company provisioning')
                """, p.companyServiceId(), p.bankId(), p.companyId(), p.serviceId(),
                ACTOR, time, time));
        boolean eligible = p.initiallyEligible();
        assertEquals(1, owner.update("""
                INSERT INTO public.account_eligibility (id, company_id, link_id,
                    company_service_id, status, created_by, created_at, updated_at,
                    version, epoch, reason)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, p.eligibilityId(), p.companyId(), p.linkId(), p.companyServiceId(),
                eligible ? "ELIGIBLE" : "INELIGIBLE", ACTOR, time, time,
                eligible ? 1L : 3L, eligible ? 1L : 2L,
                eligible ? "Initial eligibility approval" : "Previously withdrawn eligibility"));
    }

    private WithdrawalFixtures seedWithdrawalFixtures() {
        verifyConnection(owner, "banking_owner");
        UUID savings = UUID.randomUUID();
        UUID balance = UUID.randomUUID();
        List<EligibilityFixture> paths = List.of(
                newEligibilityFixture(bankId, productId, serviceId, true),
                newEligibilityFixture(bankId, productId, serviceId, true),
                newEligibilityFixture(bankId, savings, serviceId, true),
                newEligibilityFixture(bankId, productId, balance, true),
                newEligibilityFixture(bankId, productId, serviceId, false),
                newEligibilityFixture(foreignBankId, foreignProductId, foreignServiceId, true));
        // The existing @BeforeEach has committed only the two root banks.
        // Commit these children atomically so runtime transactions can see them.
        ownerTransaction.executeWithoutResult(tx -> {
            seedWithdrawalProduct(productId, bankId, "COMM_DDA", "DDA", "Commercial Checking", false);
            seedWithdrawalProduct(savings, bankId, "COMM_SAVINGS", "SAVINGS", "Commercial Savings", true);
            seedWithdrawalProduct(foreignProductId, foreignBankId, "COMM_DDA", "DDA", "Foreign Checking", false);
            seedWithdrawalService(serviceId, bankId, "STATEMENTS", "Account Statements");
            seedWithdrawalService(balance, bankId, "BALANCE", "Account Balance");
            seedWithdrawalService(foreignServiceId, foreignBankId, "STATEMENTS", "Account Statements");
            seedWithdrawalCompatibility(bankId, productId, serviceId);
            seedWithdrawalCompatibility(bankId, savings, serviceId);
            seedWithdrawalCompatibility(bankId, productId, balance);
            seedWithdrawalCompatibility(foreignBankId, foreignProductId, foreignServiceId);
            paths.forEach(this::seedEligibilityPath);
        });
        return new WithdrawalFixtures(savings, balance, paths);
    }

    // Cleanup only the exact synthetic rows; never truncate or delete other data.
    // Audit tests must remove their own committed audit rows before calling this.
    private void removeWithdrawalFixtures(WithdrawalFixtures fixtures) {
        verifyConnection(owner, "banking_owner");
        ownerTransaction.executeWithoutResult(tx -> {
            for (EligibilityFixture p : fixtures.eligiblePaths()) {
                assertEquals(1, owner.update("""
                        DELETE FROM public.account_eligibility
                        WHERE id = ? AND company_id = ? AND created_by = ?
                        """, p.eligibilityId(), p.companyId(), ACTOR));
                assertEquals(1, owner.update("""
                        DELETE FROM public.company_account_link
                        WHERE id = ? AND bank_id = ? AND company_id = ? AND created_by = ?
                        """, p.linkId(), p.bankId(), p.companyId(), ACTOR));
                assertEquals(1, owner.update("""
                        DELETE FROM public.company_service
                        WHERE id = ? AND bank_id = ? AND company_id = ? AND created_by = ?
                        """, p.companyServiceId(), p.bankId(), p.companyId(), ACTOR));
                assertEquals(1, owner.update("""
                        DELETE FROM public.bank_account
                        WHERE id = ? AND bank_id = ? AND source_account_ref = ?
                        """, p.accountId(), p.bankId(), "P6-ACCOUNT-" + p.accountId()));
                assertEquals(1, owner.update("""
                        DELETE FROM public.company
                        WHERE id = ? AND bank_id = ? AND created_by = ?
                        """, p.companyId(), p.bankId(), ACTOR));
            }
            deleteWithdrawalCompatibility(bankId, productId, serviceId);
            deleteWithdrawalCompatibility(bankId, fixtures.savingsProductId(), serviceId);
            deleteWithdrawalCompatibility(bankId, productId, fixtures.balanceServiceId());
            deleteWithdrawalCompatibility(foreignBankId, foreignProductId, foreignServiceId);
            deleteWithdrawalService(serviceId, bankId);
            deleteWithdrawalService(fixtures.balanceServiceId(), bankId);
            deleteWithdrawalService(foreignServiceId, foreignBankId);
            deleteWithdrawalProduct(productId, bankId);
            deleteWithdrawalProduct(fixtures.savingsProductId(), bankId);
            deleteWithdrawalProduct(foreignProductId, foreignBankId);
        });
    }

    private void deleteWithdrawalCompatibility(UUID bank, UUID product, UUID service) {
        assertEquals(1, owner.update("""
                DELETE FROM public.product_service
                WHERE bank_id = ? AND account_type_id = ? AND service_id = ? AND created_by = ?
                """, bank, product, service, ACTOR));
    }

    private void deleteWithdrawalService(UUID id, UUID bank) {
        assertEquals(1, owner.update("""
                DELETE FROM public.bank_service WHERE id = ? AND bank_id = ? AND created_by = ?
                """, id, bank, ACTOR));
    }

    private void deleteWithdrawalProduct(UUID id, UUID bank) {
        assertEquals(1, owner.update("""
                DELETE FROM public.account_type WHERE id = ? AND bank_id = ? AND created_by = ?
                """, id, bank, ACTOR));
    }

    private void withWithdrawalFixtures(Consumer<WithdrawalFixtures> work) {
        WithdrawalFixtures fixtures = seedWithdrawalFixtures();
        try {
            verifyConnection(runtime, "banking_app");
            work.accept(fixtures);
        } finally {
            removeWithdrawalFixtures(fixtures);
        }
    }

    private EligibilityState readEligibility(EligibilityFixture p) {
        return runtime.queryForObject("""
                SELECT status, version, epoch, reason, updated_at
                FROM public.account_eligibility WHERE id = ? AND company_id = ?
                """, (rs, rowNum) -> new EligibilityState(rs.getString("status"),
                        rs.getLong("version"), rs.getLong("epoch"), rs.getString("reason"),
                        rs.getObject("updated_at", OffsetDateTime.class).toInstant()),
                p.eligibilityId(), p.companyId());
    }

    private void assertCompanyServiceAndLinkPreserved(EligibilityFixture p) {
        assertEquals(1, runtime.queryForObject("""
                SELECT COUNT(*) FROM public.company_service
                WHERE id = ? AND company_id = ? AND bank_id = ?
                  AND status = 'ENABLED' AND version = 1 AND epoch = 1
                """, Integer.class, p.companyServiceId(), p.companyId(), p.bankId()));
        assertEquals(1, runtime.queryForObject("""
                SELECT COUNT(*) FROM public.company_account_link
                WHERE id = ? AND company_id = ? AND bank_id = ?
                  AND status = 'LINKED' AND version = 1 AND ended_at IS NULL
                """, Integer.class, p.linkId(), p.companyId(), p.bankId()));
    }

    // Runtime mutation must use the same transaction and lock sequence as production.
    private List<ProductServiceWithdrawalRepository.EligibilityWithdrawal> withdrawTargetCompatibility() {
        ProductService mapping = parentLocker.lockAndValidate(bankId, productId, serviceId, false)
                .orElseThrow();
        assertTrue(mapping.isSupported());
        assertTrue(mapping.updateSupported(false, CHANGED));
        ProductService saved = repository.saveAndFlush(mapping);
        assertFalse(saved.isSupported());
        assertEquals(2L, saved.getVersion());
        return withdrawalRepository.withdrawEligible(bankId, productId, serviceId,
                "Approved compatibility withdrawal", CHANGED);
    }

    // P6.6.4C.2 regression: two matching rows, four unchanged paths.
    @Test
    void shouldWithdrawOnlyMatchingEligibilityAcrossCompanies() {
        withWithdrawalFixtures(fixtures -> {
            var paths = fixtures.eligiblePaths();
            var before = paths.stream().map(this::readEligibility).toList();
            var tx = new TransactionTemplate(transactionManager);
            var affected = tx.execute(status -> withdrawTargetCompatibility());
            assertNotNull(affected);
            assertEquals(2, affected.size());
            assertEquals(Set.of(paths.get(0).eligibilityId(), paths.get(1).eligibilityId()),
                    affected.stream().map(ProductServiceWithdrawalRepository.EligibilityWithdrawal::eligibilityId)
                            .collect(Collectors.toSet()));
            for (var result : affected) {
                var expected = paths.stream().filter(p -> p.eligibilityId().equals(result.eligibilityId()))
                        .findFirst().orElseThrow();
                assertEquals(expected.companyId(), result.companyId());
                assertEquals(1L, result.previousVersion());
                assertEquals(2L, result.currentVersion());
                assertEquals(1L, result.previousEpoch());
                assertEquals(2L, result.currentEpoch());
                assertEquals("Initial eligibility approval", result.previousReason());
                assertEquals("Approved compatibility withdrawal", result.currentReason());
            }
            for (int i = 0; i < paths.size(); i++) {
                var expected = i < 2 ? new EligibilityState("INELIGIBLE", 2L, 2L,
                        "Approved compatibility withdrawal", CHANGED) : before.get(i);
                assertEquals(expected, readEligibility(paths.get(i)));
                assertCompanyServiceAndLinkPreserved(paths.get(i));
            }
            assertFalse(repository.existsByBankIdAndAccountTypeIdAndServiceIdAndSupportedTrue(
                    bankId, productId, serviceId));
        });
    }

    // A restored compatibility flag must not restore downstream eligibility.
    @Test
    void shouldPreserveWithdrawalAfterRepeatAndRestoration() {
        withWithdrawalFixtures(fixtures -> {
            var paths = fixtures.eligiblePaths();
            var tx = new TransactionTemplate(transactionManager);
            var affected = tx.execute(status -> withdrawTargetCompatibility());
            assertNotNull(affected);
            assertEquals(2, affected.size());
            var withdrawn = paths.stream().map(this::readEligibility).toList();
            tx.executeWithoutResult(status -> {
                parentLocker.lockAndValidate(bankId, productId, serviceId, false).orElseThrow();
                assertTrue(withdrawalRepository.withdrawEligible(bankId, productId, serviceId,
                        "Repeated withdrawal verification", CHANGED.plusSeconds(60)).isEmpty());
            });
            assertEquals(withdrawn, paths.stream().map(this::readEligibility).toList());
            tx.executeWithoutResult(status -> {
                var mapping = parentLocker.lockAndValidate(bankId, productId, serviceId, true).orElseThrow();
                assertFalse(mapping.isSupported());
                assertTrue(mapping.updateSupported(true, CHANGED.plusSeconds(120)));
                var saved = repository.saveAndFlush(mapping);
                assertTrue(saved.isSupported());
                assertEquals(3L, saved.getVersion());
            });
            assertTrue(repository.existsByBankIdAndAccountTypeIdAndServiceIdAndSupportedTrue(
                    bankId, productId, serviceId));
            assertEquals(withdrawn, paths.stream().map(this::readEligibility).toList());
            assertEquals("INELIGIBLE", readEligibility(paths.get(0)).status());
            assertEquals(2L, readEligibility(paths.get(0)).epoch());
        });
    }

    // Verify rollback across both JPA compatibility and JDBC eligibility writes.
    @Test
    void shouldRollbackCompatibilityAndEligibilityTogether() {
        withWithdrawalFixtures(fixtures -> {
            var paths = fixtures.eligiblePaths();
            var before = paths.stream().map(this::readEligibility).toList();
            var tx = new TransactionTemplate(transactionManager);
            var simulatedFailure = new IllegalStateException("Simulated downstream transaction failure");
            var failure = assertThrowsExactly(IllegalStateException.class,
                    () -> tx.executeWithoutResult(status -> {
                        assertEquals(2, withdrawTargetCompatibility().size());
                        assertEquals("INELIGIBLE", readEligibility(paths.get(0)).status());
                        assertEquals(2L, readEligibility(paths.get(0)).epoch());
                        throw simulatedFailure;
                    }));
            assertSame(simulatedFailure, failure);
            var persisted = repository.findByBankIdAndAccountTypeIdAndServiceId(bankId, productId, serviceId)
                    .orElseThrow();
            assertTrue(persisted.isSupported());
            assertEquals(1L, persisted.getVersion());
            assertEquals(before, paths.stream().map(this::readEligibility).toList());
            paths.forEach(this::assertCompanyServiceAndLinkPreserved);
        });
    }
    // P6.6.6B — paste INSIDE ProductServicePersistenceIT, before its final brace.
    // Requires the existing P6.6.4C.2 fixture helpers. No new production code.

    private static final String APP_REASON = "Approved compatibility decision";

    private record CompatibilityTestAdmin(UUID id, String subject) {
        String actorRef() { return "bank-admin:" + id; }
    }

    // These are real local administrator rows. Only the external JWT is synthetic.
    private void seedCompatibilityTestAdmin(CompatibilityTestAdmin admin) {
        String issuer = environment.getRequiredProperty("app.identity.bank-staff.issuer-uri");
        Timestamp now = Timestamp.from(CREATED);
        assertEquals(1, owner.update("""
                INSERT INTO public.bank_admin (id, bank_id, issuer, subject_ref,
                    display_name, status, created_at, updated_at, version)
                VALUES (?, ?, ?, ?, 'Compatibility Test Admin', 'ACTIVE', ?, ?, 1)
                """, admin.id(), bankId, issuer, admin.subject(), now, now));
    }

    private void authenticateCompatibilityAdmin(CompatibilityTestAdmin admin) {
        Instant now = Instant.now();
        Jwt jwt = Jwt.withTokenValue("synthetic-compatibility-test-token")
                .header("alg", "RS256")
                .issuer(environment.getRequiredProperty("app.identity.bank-staff.issuer-uri"))
                .subject(admin.subject()).issuedAt(now).expiresAt(now.plusSeconds(300))
                .claim("amr", List.of("pwd", "otp"))
                .claim("aud", List.of("commercial-banking-api")).build();
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(new JwtAuthenticationToken(jwt, List.of()));
        SecurityContextHolder.setContext(context);
    }

    // Existing six eligibility paths are committed first. The extra pair
    // (Savings, Balance) is deliberately absent and is used for creation tests.
    private void withCompatibilityApplicationFixtures(Consumer<CompatibilityApplicationFixtures> work) {
        withWithdrawalFixtures(fixtures -> {
            var first = new CompatibilityTestAdmin(UUID.randomUUID(), "p6-app-" + UUID.randomUUID());
            var second = new CompatibilityTestAdmin(UUID.randomUUID(), "p6-app-" + UUID.randomUUID());
            verifyConnection(owner, "banking_owner");
            ownerTransaction.executeWithoutResult(tx -> {
                seedCompatibilityTestAdmin(first);
                seedCompatibilityTestAdmin(second);
            });
            try {
                authenticateCompatibilityAdmin(first);
                work.accept(new CompatibilityApplicationFixtures(fixtures, first, second));
            } finally {
                SecurityContextHolder.clearContext();
                // Delete only rows owned by this test's generated actor identities.
                // Remove audit rows before the existing fixture cleanup deletes companies.
                verifyConnection(owner, "banking_owner");
                ownerTransaction.executeWithoutResult(tx -> {
                    owner.update("""
                            DELETE FROM public.audit_log
                            WHERE bank_id = ? AND actor_ref IN (?, ?)
                              AND target_type IN ('PRODUCT_SERVICE', 'ACCOUNT_ELIGIBILITY')
                            """, bankId, first.actorRef(), second.actorRef());
                    owner.update("""
                            DELETE FROM public.product_service
                            WHERE bank_id = ? AND account_type_id = ? AND service_id = ?
                              AND created_by IN (?, ?)
                            """, bankId, fixtures.savingsProductId(), fixtures.balanceServiceId(),
                            first.actorRef(), second.actorRef());
                    assertEquals(2, owner.update("""
                            DELETE FROM public.bank_admin
                            WHERE bank_id = ? AND id IN (?, ?)
                            """, bankId, first.id(), second.id()));
                });
            }
        });
    }

    private record CompatibilityApplicationFixtures(WithdrawalFixtures paths,
                                                    CompatibilityTestAdmin first, CompatibilityTestAdmin second) {}

    private ProductServiceCompatibilityResult changeViaApplication(UUID product, UUID service,
                                                                   boolean supported, ProductServicePrecondition condition, UUID correlation) {
        return compatibilityApplication.changeCompatibility(product, service,
                new ProductServiceCompatibilityCommand(supported, APP_REASON), condition, correlation);
    }

    private ProductService readApplicationMapping(UUID product, UUID service) {
        return repository.findByBankIdAndAccountTypeIdAndServiceId(bankId, product, service).orElseThrow();
    }

    private int applicationAuditCount(UUID correlation) {
        return runtime.queryForObject("""
                SELECT COUNT(*) FROM public.audit_log
                WHERE bank_id = ? AND correlation_id = ?
                """, Integer.class, bankId, correlation);
    }

    private int applicationAuditCount(UUID correlation, String action, String actorRef) {
        return runtime.queryForObject("""
                SELECT COUNT(*) FROM public.audit_log
                WHERE bank_id = ? AND correlation_id = ? AND action = ?
                  AND actor_ref = ? AND outcome = 'SUCCESS'
                """, Integer.class, bankId, correlation, action, actorRef);
    }

    @Test
    void shouldCreateAndPreserveUnchangedCompatibilityThroughApplication() {
        withCompatibilityApplicationFixtures(f -> {
            UUID product = f.paths().savingsProductId();
            UUID service = f.paths().balanceServiceId();
            UUID createdCorrelation = UUID.randomUUID();
            var created = changeViaApplication(product, service, true,
                    ProductServicePrecondition.forCreation(), createdCorrelation);
            assertEquals(Decision.CREATE, created.decision());
            assertEquals(1L, created.version());
            assertTrue(created.supported());
            var persisted = readApplicationMapping(product, service);
            assertEquals(created.id(), persisted.getId());
            assertEquals(f.first().actorRef(), persisted.getCreatedBy());
            assertEquals(1, applicationAuditCount(createdCorrelation));
            assertEquals(1, applicationAuditCount(createdCorrelation,
                    "PRODUCT_SERVICE.CREATE", f.first().actorRef()));

            UUID unchangedCorrelation = UUID.randomUUID();
            var unchanged = changeViaApplication(product, service, true,
                    ProductServicePrecondition.forUpdate(1L), unchangedCorrelation);
            assertEquals(Decision.UNCHANGED, unchanged.decision());
            assertEquals(created.id(), unchanged.id());
            assertEquals(1L, unchanged.version());
            assertEquals(persisted.getUpdatedAt(), readApplicationMapping(product, service).getUpdatedAt());
            assertEquals(0, applicationAuditCount(unchangedCorrelation));

            UUID duplicateCorrelation = UUID.randomUUID();
            assertThrowsExactly(ProductServicePreconditionFailedException.class,
                    () -> changeViaApplication(product, service, false,
                            ProductServicePrecondition.forCreation(), duplicateCorrelation));
            assertEquals(0, applicationAuditCount(duplicateCorrelation));
            assertTrue(readApplicationMapping(product, service).isSupported());
        });
    }

    @Test
    void shouldWithdrawAndRestoreCompatibilityThroughApplication() {
        withCompatibilityApplicationFixtures(f -> {
            var paths = f.paths().eligiblePaths();
            var before = paths.stream().map(this::readEligibility).toList();
            UUID withdrawCorrelation = UUID.randomUUID();
            var withdrawn = changeViaApplication(productId, serviceId, false,
                    ProductServicePrecondition.forUpdate(1L), withdrawCorrelation);
            assertEquals(Decision.UPDATE, withdrawn.decision());
            assertFalse(withdrawn.supported());
            assertEquals(2L, withdrawn.version());
            assertEquals(2L, readApplicationMapping(productId, serviceId).getVersion());
            assertEquals(3, applicationAuditCount(withdrawCorrelation));
            assertEquals(1, applicationAuditCount(withdrawCorrelation,
                    "PRODUCT_SERVICE.WITHDRAW", f.first().actorRef()));
            assertEquals(2, applicationAuditCount(withdrawCorrelation,
                    "ACCOUNT_ELIGIBILITY.WITHDRAW", f.first().actorRef()));
            for (int i = 0; i < paths.size(); i++) {
                var state = readEligibility(paths.get(i));
                if (i < 2) {
                    assertEquals("INELIGIBLE", state.status());
                    assertEquals(2L, state.version());
                    assertEquals(2L, state.epoch());
                    assertEquals(APP_REASON, state.reason());
                } else {
                    assertEquals(before.get(i), state);
                }
                assertCompanyServiceAndLinkPreserved(paths.get(i));
            }
            var afterWithdrawal = paths.stream().map(this::readEligibility).toList();
            UUID staleCorrelation = UUID.randomUUID();
            assertThrowsExactly(ProductServicePreconditionFailedException.class,
                    () -> changeViaApplication(productId, serviceId, false,
                            ProductServicePrecondition.forUpdate(1L), staleCorrelation));
            assertEquals(0, applicationAuditCount(staleCorrelation));

            UUID restoreCorrelation = UUID.randomUUID();
            var restored = changeViaApplication(productId, serviceId, true,
                    ProductServicePrecondition.forUpdate(2L), restoreCorrelation);
            assertTrue(restored.supported());
            assertEquals(3L, restored.version());
            assertEquals(1, applicationAuditCount(restoreCorrelation));
            assertEquals(1, applicationAuditCount(restoreCorrelation,
                    "PRODUCT_SERVICE.RESTORE", f.first().actorRef()));
            assertEquals(afterWithdrawal, paths.stream().map(this::readEligibility).toList());
        });
    }

    @Test
    void shouldRejectUnauthorizedAndForeignCompatibilityChangesThroughApplication() {
        withCompatibilityApplicationFixtures(f -> {
            UUID foreignCorrelation = UUID.randomUUID();
            var failure = assertThrowsExactly(ProductServicePolicyException.class,
                    () -> changeViaApplication(foreignProductId, foreignServiceId, false,
                            ProductServicePrecondition.forUpdate(1L), foreignCorrelation));
            assertEquals(ProductServicePolicyException.Reason.RESOURCE_NOT_FOUND, failure.getReason());
            assertEquals(0, applicationAuditCount(foreignCorrelation));

            SecurityContextHolder.clearContext();
            UUID anonymousCorrelation = UUID.randomUUID();
            assertThrows(UnauthorizedBankAdminException.class,
                    () -> changeViaApplication(productId, serviceId, false,
                            ProductServicePrecondition.forUpdate(1L), anonymousCorrelation));
            assertEquals(0, applicationAuditCount(anonymousCorrelation));

            // Revoke a local administrator while retaining the synthetic JWT identity.
            // Use the actual persisted lifecycle vocabulary (DISABLED).
            assertEquals(1, owner.update("""
                    UPDATE public.bank_admin SET status = 'DISABLED', version = version + 1,
                        updated_at = GREATEST(updated_at, CURRENT_TIMESTAMP)
                    WHERE id = ? AND bank_id = ? AND subject_ref = ?
                    """, f.first().id(), bankId, f.first().subject()));
            authenticateCompatibilityAdmin(f.first());
            UUID disabledCorrelation = UUID.randomUUID();
            assertThrows(UnauthorizedBankAdminException.class,
                    () -> changeViaApplication(productId, serviceId, false,
                            ProductServicePrecondition.forUpdate(1L), disabledCorrelation));
            assertEquals(0, applicationAuditCount(disabledCorrelation));
            assertTrue(readApplicationMapping(productId, serviceId).isSupported());
            assertEquals(1L, readApplicationMapping(productId, serviceId).getVersion());
        });
    }

    // Run two independent transactions using separate thread-local identities.
    // Bounded database timeouts and future waits prevent an indefinite test hang.
    private record CompatibilityRaceAttempt(UUID correlation, String actorRef,
                                            ProductServiceCompatibilityResult result) {}

    private CompatibilityRaceAttempt runCompatibilityAttempt(CompatibilityTestAdmin admin,
                                                             UUID product, UUID service, boolean supported, ProductServicePrecondition condition,
                                                             CountDownLatch ready, CountDownLatch start) throws InterruptedException {
        authenticateCompatibilityAdmin(admin);
        UUID correlation = UUID.randomUUID();
        try {
            ready.countDown();
            if (!start.await(10, TimeUnit.SECONDS)) throw new AssertionError("Race start timed out");
            var tx = new TransactionTemplate(transactionManager);
            tx.setIsolationLevel(org.springframework.transaction.TransactionDefinition.ISOLATION_READ_COMMITTED);
            try {
                var result = tx.execute(status -> {
                    runtime.execute("SET LOCAL lock_timeout = '10s'");
                    runtime.execute("SET LOCAL statement_timeout = '15s'");
                    return changeViaApplication(product, service, supported, condition, correlation);
                });
                return new CompatibilityRaceAttempt(correlation, admin.actorRef(), result);
            } catch (ProductServicePreconditionFailedException expected) {
                // Only the expected precondition conflict counts as the losing outcome.
                return new CompatibilityRaceAttempt(correlation, admin.actorRef(), null);
            }
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private List<CompatibilityRaceAttempt> raceCompatibility(CompatibilityApplicationFixtures f,
                                                             UUID product, UUID service, boolean supported, ProductServicePrecondition condition) {
        var executor = Executors.newFixedThreadPool(2);
        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        try {
            var first = executor.submit(() -> runCompatibilityAttempt(f.first(), product,
                    service, supported, condition, ready, start));
            var second = executor.submit(() -> runCompatibilityAttempt(f.second(), product,
                    service, supported, condition, ready, start));
            assertTrue(ready.await(10, TimeUnit.SECONDS), "Both workers must become ready");
            start.countDown();
            return List.of(first.get(30, TimeUnit.SECONDS), second.get(30, TimeUnit.SECONDS));
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            throw new AssertionError("Compatibility race interrupted", failure);
        } catch (ExecutionException | TimeoutException failure) {
            throw new AssertionError("Unexpected compatibility race failure", failure);
        } finally {
            start.countDown();
            executor.shutdownNow();
            try {
                assertTrue(executor.awaitTermination(20, TimeUnit.SECONDS), "Workers must finish before fixture cleanup");
            } catch (InterruptedException failure) {
                Thread.currentThread().interrupt();
                throw new AssertionError("Interrupted waiting for race cleanup", failure);
            }
        }
    }

    private CompatibilityRaceAttempt assertOneCompatibilityWinner(List<CompatibilityRaceAttempt> attempts,
                                                                  int expectedAuditRows, String action) {
        var winners = attempts.stream().filter(a -> a.result() != null).toList();
        assertEquals(1, winners.size());
        var winner = winners.getFirst();
        var loser = attempts.stream().filter(a -> a.result() == null).findFirst().orElseThrow();
        assertEquals(expectedAuditRows, applicationAuditCount(winner.correlation()));
        assertEquals(1, applicationAuditCount(winner.correlation(), action, winner.actorRef()));
        assertEquals(0, applicationAuditCount(loser.correlation()));
        return winner;
    }

    @Test
    void shouldAllowOnlyOneConcurrentCompatibilityCreationThroughApplication() {
        withCompatibilityApplicationFixtures(f -> {
            UUID product = f.paths().savingsProductId();
            UUID service = f.paths().balanceServiceId();
            var attempts = raceCompatibility(f, product, service, true,
                    ProductServicePrecondition.forCreation());
            var winner = assertOneCompatibilityWinner(attempts, 1, "PRODUCT_SERVICE.CREATE");
            assertEquals(Decision.CREATE, winner.result().decision());
            var persisted = readApplicationMapping(product, service);
            assertEquals(winner.result().id(), persisted.getId());
            assertEquals(1L, persisted.getVersion());
            assertTrue(persisted.isSupported());
            assertEquals(winner.actorRef(), persisted.getCreatedBy());
        });
    }

    @Test
    void shouldAllowOnlyOneConcurrentCompatibilityWithdrawalThroughApplication() {
        withCompatibilityApplicationFixtures(f -> {
            var attempts = raceCompatibility(f, productId, serviceId, false,
                    ProductServicePrecondition.forUpdate(1L));
            var winner = assertOneCompatibilityWinner(attempts, 3, "PRODUCT_SERVICE.WITHDRAW");
            assertEquals(Decision.UPDATE, winner.result().decision());
            assertEquals(2L, winner.result().version());
            assertFalse(readApplicationMapping(productId, serviceId).isSupported());
            assertEquals(2L, readApplicationMapping(productId, serviceId).getVersion());
            for (int i = 0; i < 2; i++) {
                var state = readEligibility(f.paths().eligiblePaths().get(i));
                assertEquals("INELIGIBLE", state.status());
                assertEquals(2L, state.version());
                assertEquals(2L, state.epoch());
            }
            assertEquals(2, applicationAuditCount(winner.correlation(),
                    "ACCOUNT_ELIGIBILITY.WITHDRAW", winner.actorRef()));
        });
    }

    @Test
    void shouldRollbackApplicationWithdrawalWhenSecondChildAuditFails() {
        withCompatibilityApplicationFixtures(f -> {
            var paths = f.paths().eligiblePaths();
            var before = paths.stream().map(this::readEligibility).toList();
            UUID correlation = UUID.randomUUID();
            // Stub the underlying spy, not the Spring persistence proxy.
            AuditLogRepository target = AopTestUtils.getUltimateTargetObject(compatibilityAuditRepository);
            var attemptedChildren = new AtomicInteger();
            var simulated = new DataAccessResourceFailureException("Simulated second child audit failure");
            doAnswer(invocation -> {
                if (attemptedChildren.incrementAndGet() == 2) throw simulated;
                // First child and parent are actually inserted into PostgreSQL.
                return invocation.callRealMethod();
            }).when(target).insertEligibilityWithdrawn(any(UUID.class),
                    any(ProductServiceChangedAudit.class), any(EligibilityChange.class));
            try {
                var failure = assertThrowsExactly(DataAccessResourceFailureException.class,
                        () -> changeViaApplication(productId, serviceId, false,
                                ProductServicePrecondition.forUpdate(1L), correlation));
                assertSame(simulated, failure);
                assertEquals(2, attemptedChildren.get());
            } finally {
                doCallRealMethod().when(target).insertEligibilityWithdrawn(any(UUID.class),
                        any(ProductServiceChangedAudit.class), any(EligibilityChange.class));
            }
            // Read committed state after the actual proxied application transaction failed.
            var persisted = readApplicationMapping(productId, serviceId);
            assertTrue(persisted.isSupported());
            assertEquals(1L, persisted.getVersion());
            assertEquals(before, paths.stream().map(this::readEligibility).toList());
            assertEquals(0, applicationAuditCount(correlation));

            // A failed audit must not consume the original compatibility version.
            UUID retry = UUID.randomUUID();
            var recovered = changeViaApplication(productId, serviceId, false,
                    ProductServicePrecondition.forUpdate(1L), retry);
            assertEquals(2L, recovered.version());
            assertFalse(recovered.supported());
            assertEquals(3, applicationAuditCount(retry));
        });
    }

}