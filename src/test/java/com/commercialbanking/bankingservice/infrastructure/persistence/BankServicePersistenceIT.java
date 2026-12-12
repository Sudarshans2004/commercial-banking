package com.commercialbanking.bankingservice.infrastructure.persistence;

import com.commercialbanking.bankingservice.domain.BankService;
import com.commercialbanking.bankingservice.domain.BankServiceCode;
import com.commercialbanking.bankingservice.domain.BankServiceScope;
import com.commercialbanking.bankingservice.domain.BankServiceStatus;
import com.commercialbanking.bankingservice.domain.ServicePermission;
import java.util.Locale;
import jakarta.persistence.EntityManager;
import com.commercialbanking.audit.api.BankServiceMaintainedAudit;

import com.commercialbanking.audit.api
        .BankServiceMaintainedAudit.ServiceState;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import com.commercialbanking.audit.api.AuditPort;
import com.commercialbanking.audit.api.BankServiceCreatedAudit;

import org.springframework.transaction.IllegalTransactionStateException;

import java.util.List;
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
import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Real PostgreSQL integration tests for P6 service
 * catalog persistence and bank-scoped queries.
 *
 * Uses existing Unified Integration Testing infrastructure.
 *
 * Fixture ownership and runtime persistence are deliberately
 * separated to verify the real application privileges.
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
class BankServicePersistenceIT {

    private static final String TEST_URL =
            "jdbc:postgresql://127.0.0.1:5434/banking_test";

    private static final String ACTOR =
            "p6-persistence-fixture";

    private static final Instant CREATED =
            Instant.parse("2026-12-10T05:00:00Z");

    private static final Instant UPDATED =
            CREATED.plusSeconds(60);

    @Autowired
    private BankServiceRepository services;
    @Autowired
    private AuditPort auditPort;

    @Autowired
    private ServicePermissionRepository permissions;

    @Autowired
    private JdbcTemplate runtime;

    @Autowired
    private EntityManager entityManager;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private Environment environment;

    private JdbcTemplate owner;

    private TransactionTemplate ownerTransaction;

    private UUID bankId;

    private UUID foreignBankId;

    private boolean seeded;

    /**
     * Captures the current persisted service state before
     * or after a maintenance mutation.
     */
    private ServiceState maintenanceSnapshot(
            BankService service
    ) {

        return new ServiceState(
                service.getDisplayName(),
                service.getStatus().name(),
                service.getVersion(),
                service.getEpoch()
        );
    }
    @BeforeEach
    void createFixtures() {

        // Prevent accidental execution against the
        // development database or migration-owner role.
        verifyConnection(runtime, "banking_app");

        var ownerDataSource =
                new DriverManagerDataSource();

        ownerDataSource.setUrl(TEST_URL);
        ownerDataSource.setUsername("banking_owner");

        // Use the standard UIT migration-owner credential.
        // Never embed passwords in integration tests.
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

        // Runtime banking_app cannot create bank roots.
        // Use the owner connection only for synthetic fixtures.
        ownerTransaction.executeWithoutResult(status -> {

            insertBank(bankId);

            insertBank(foreignBankId);
        });

        seeded = true;
    }

    @AfterEach
    void removeFixtures() {

        if (!seeded) {
            return;
        }

        verifyConnection(owner, "banking_owner");

        // Every runtime test transaction is rolled back.
        // Remove only the two synthetic bank roots
        // created for the current test.
        ownerTransaction.executeWithoutResult(status -> {

            owner.update(
                    """
                    DELETE FROM public.bank
                    WHERE id = ?
                      AND created_by = ?
                    """,
                    bankId,
                    ACTOR
            );

            owner.update(
                    """
                    DELETE FROM public.bank
                    WHERE id = ?
                      AND created_by = ?
                    """,
                    foreignBankId,
                    ACTOR
            );
        });

        seeded = false;
    }

    /**
     * Creates and reloads a service and both approved
     * Statements permission associations.
     *
     * Verifies Hibernate's initial version behavior.
     */
    /**
     * Creates and reloads a service and both approved
     * Statements permission associations.
     *
     * Verifies Hibernate's initial version behavior
     * and the actual PostgreSQL permission projection.
     */
    @Test
    void shouldPersistServiceAndApprovedPermissions() {

        inRollbackTransaction(() -> {

            BankService service = createService(
                    bankId,
                    BankServiceCode.STATEMENTS
            );

            UUID viewPermissionId =
                    resolvePermission("STATEMENTS.VIEW");

            UUID downloadPermissionId =
                    resolvePermission("STATEMENTS.DOWNLOAD");

            // Verify that the production repository can resolve
// authoritative permission identifiers from V2.
            var fixedView = permissions
                    .findFixedPermissionByCode("STATEMENTS.VIEW")
                    .orElseThrow();

            assertEquals(
                    viewPermissionId,
                    fixedView.getPermissionId()
            );

            assertEquals(
                    "STATEMENTS.VIEW",
                    fixedView.getPermissionCode()
            );

            assertEquals(
                    "ACCOUNT",
                    fixedView.getPermissionScope()
            );

// The second supported action must also resolve
// to its authoritative fixed catalog identifier.
            var fixedDownload = permissions
                    .findFixedPermissionByCode("STATEMENTS.DOWNLOAD")
                    .orElseThrow();

            assertEquals(
                    downloadPermissionId,
                    fixedDownload.getPermissionId()
            );

            assertEquals(
                    "STATEMENTS.DOWNLOAD",
                    fixedDownload.getPermissionCode()
            );

            assertEquals(
                    "ACCOUNT",
                    fixedDownload.getPermissionScope()
            );

// Unknown or unsupported permission codes must not
// create implicit catalog entries.
            assertTrue(
                    permissions
                            .findFixedPermissionByCode("BALANCE.DOWNLOAD")
                            .isEmpty()
            );

            ServicePermission view = createMapping(
                    service,
                    viewPermissionId,
                    "STATEMENTS.VIEW"
            );

            ServicePermission download = createMapping(
                    service,
                    downloadPermissionId,
                    "STATEMENTS.DOWNLOAD"
            );

            services.saveAndFlush(service);

            permissions.saveAndFlush(view);

            permissions.saveAndFlush(download);

            UUID serviceId = service.getId();

            // Reload actual database records rather than
            // relying on Hibernate's first-level cache.
            entityManager.clear();

            BankService persisted =
                    services.findByIdAndBankId(
                            serviceId,
                            bankId
                    ).orElseThrow();

            assertEquals(
                    BankServiceCode.STATEMENTS,
                    persisted.getServiceCode()
            );

            assertEquals(
                    BankServiceStatus.ACTIVE,
                    persisted.getStatus()
            );

            assertEquals(
                    BankServiceScope.ACCOUNT,
                    persisted.getScope()
            );

            assertEquals(1L, persisted.getVersion());

            assertEquals(1L, persisted.getEpoch());

            var mappings =
                    permissions
                            .findAllByServiceIdAndBankIdOrderByPermissionIdAsc(
                                    serviceId,
                                    bankId
                            );

            assertEquals(2, mappings.size());

            assertTrue(
                    mappings.stream().allMatch(
                            mapping ->
                                    Long.valueOf(1L)
                                            .equals(mapping.getVersion())
                    )
            );

            assertTrue(
                    permissions.existsByServiceIdAndBankIdAndPermissionId(
                            serviceId,
                            bankId,
                            viewPermissionId
                    )
            );

            // P6.4.1:
            // Verify the native projection returns actual
            // persisted permissions in deterministic order.
            var permissionViews = permissions.findPermissionViews(
                    serviceId,
                    bankId
            );

            assertEquals(
                    java.util.List.of(
                            "STATEMENTS.DOWNLOAD",
                            "STATEMENTS.VIEW"
                    ),
                    permissionViews.stream()
                            .map(ServicePermissionRepository
                                    .PermissionView::getPermissionCode)
                            .toList()
            );

            // All launch permissions must be ACCOUNT scoped.
            assertTrue(
                    permissionViews.stream()
                            .allMatch(permission ->
                                    "ACCOUNT".equals(
                                            permission.getPermissionScope()
                                    )
                            )
            );

            // The same service must not be visible through
            // another bank's authorized scope.
            assertTrue(
                    permissions.findPermissionViews(
                            serviceId,
                            foreignBankId
                    ).isEmpty()
            );
        });
    }
    /**
     * Foreign-bank resources must not be returned
     * by bank-scoped repository queries.
     */
    @Test
    void shouldRestrictServiceQueriesToAuthorizedBank() {

        inRollbackTransaction(() -> {

            BankService own = services.saveAndFlush(
                    createService(
                            bankId,
                            BankServiceCode.BALANCE
                    )
            );

            BankService foreign = services.saveAndFlush(
                    createService(
                            foreignBankId,
                            BankServiceCode.STATEMENTS
                    )
            );

            UUID permissionId =
                    resolvePermission("STATEMENTS.VIEW");

            permissions.saveAndFlush(
                    createMapping(
                            foreign,
                            permissionId,
                            "STATEMENTS.VIEW"
                    )
            );

            entityManager.clear();

            assertTrue(
                    services.findByIdAndBankId(
                            own.getId(),
                            bankId
                    ).isPresent()
            );

            assertTrue(
                    services.findByIdAndBankId(
                            foreign.getId(),
                            bankId
                    ).isEmpty()
            );

            assertTrue(
                    services.findByBankIdAndServiceCode(
                            bankId,
                            BankServiceCode.STATEMENTS
                    ).isEmpty()
            );

            assertEquals(
                    1,
                    services.findAllByBankIdOrderByServiceCodeAsc(
                            bankId
                    ).size()
            );

            assertTrue(
                    permissions
                            .findAllByServiceIdAndBankIdOrderByPermissionIdAsc(
                                    foreign.getId(),
                                    bankId
                            ).isEmpty()
            );

            assertTrue(
                    permissions
                            .findByServiceIdAndBankIdAndPermissionId(
                                    foreign.getId(),
                                    bankId,
                                    permissionId
                            ).isEmpty()
            );

            assertFalse(
                    permissions
                            .existsByServiceIdAndBankIdAndPermissionId(
                                    foreign.getId(),
                                    bankId,
                                    permissionId
                            )
            );

            // Verify that the native permission projection
            // also prevents cross-bank resource disclosure.
            assertTrue(
                    permissions.findPermissionViews(
                            foreign.getId(),
                            bankId
                    ).isEmpty()
            );

            // The owning bank can retrieve its own mapping.
            var permissionViews = permissions.findPermissionViews(
                    foreign.getId(),
                    foreignBankId
            );

            assertEquals(1, permissionViews.size());

            assertEquals(
                    "STATEMENTS.VIEW",
                    permissionViews.getFirst().getPermissionCode()
            );

            assertEquals(
                    "ACCOUNT",
                    permissionViews.getFirst().getPermissionScope()
            );
        });
    }
    /**
     * Service codes are unique per bank, not globally.
     */
    @Test
    void shouldAllowSameServiceCodeInDifferentBanks() {

        inRollbackTransaction(() -> {

            BankService first = services.saveAndFlush(
                    createService(
                            bankId,
                            BankServiceCode.BALANCE
                    )
            );

            BankService second = services.saveAndFlush(
                    createService(
                            foreignBankId,
                            BankServiceCode.BALANCE
                    )
            );

            entityManager.clear();

            assertNotEquals(
                    first.getId(),
                    second.getId()
            );

            assertTrue(
                    services.existsByBankIdAndServiceCode(
                            bankId,
                            BankServiceCode.BALANCE
                    )
            );

            assertTrue(
                    services.existsByBankIdAndServiceCode(
                            foreignBankId,
                            BankServiceCode.BALANCE
                    )
            );
        });
    }

    /**
     * The physical unique constraint is the final
     * protection against duplicate service definitions.
     */
    @Test
    void shouldRejectDuplicateServiceCodeWithinSameBank() {

        var failure = assertThrows(
                DataIntegrityViolationException.class,
                () -> inRollbackTransaction(() -> {

                    services.saveAndFlush(
                            createService(
                                    bankId,
                                    BankServiceCode.BALANCE
                            )
                    );

                    services.saveAndFlush(
                            createService(
                                    bankId,
                                    BankServiceCode.BALANCE
                            )
                    );
                })
        );

        // PostgreSQL unique violation.
        assertSqlState("23505", failure);
    }

    /**
     * One service cannot have duplicate associations
     * to the same atomic permission.
     */
    @Test
    void shouldRejectDuplicateServicePermission() {

        var failure = assertThrows(
                DataIntegrityViolationException.class,
                () -> inRollbackTransaction(() -> {

                    BankService service =
                            services.saveAndFlush(
                                    createService(
                                            bankId,
                                            BankServiceCode.BALANCE
                                    )
                            );

                    UUID permissionId =
                            resolvePermission("BALANCE.VIEW");

                    permissions.saveAndFlush(
                            createMapping(
                                    service,
                                    permissionId,
                                    "BALANCE.VIEW"
                            )
                    );

                    permissions.saveAndFlush(
                            createMapping(
                                    service,
                                    permissionId,
                                    "BALANCE.VIEW"
                            )
                    );
                })
        );

        assertSqlState("23505", failure);
    }

    /**
     * Demonstrates that PostgreSQL rejects a cross-bank
     * service association even if domain validation
     * is bypassed by a direct SQL operation.
     *
     * This is an intentional negative integration test.
     */
    @Test
    void shouldRejectCrossBankPermissionAssociation() {

        var failure = assertThrows(
                DataIntegrityViolationException.class,
                () -> inRollbackTransaction(() -> {

                    BankService foreign =
                            services.saveAndFlush(
                                    createService(
                                            foreignBankId,
                                            BankServiceCode.BALANCE
                                    )
                            );

                    UUID permissionId =
                            resolvePermission("BALANCE.VIEW");

                    runtime.update(
                            """
                            INSERT INTO public.service_permission
                            (
                                id,
                                bank_id,
                                service_id,
                                permission_id,
                                version
                            )
                            VALUES (?, ?, ?, ?, 1)
                            """,
                            UUID.randomUUID(),
                            bankId,
                            foreign.getId(),
                            permissionId
                    );
                })
        );

        // PostgreSQL foreign-key violation.
        assertSqlState("23503", failure);
    }

    /**
     * Hibernate increments the optimistic-locking version
     * on persistent updates.
     *
     * Only security-relevant withdrawal advances the epoch.
     */
    @Test
    void shouldMaintainVersionAndSecurityEpoch() {

        inRollbackTransaction(() -> {

            BankService service = services.saveAndFlush(
                    createService(
                            bankId,
                            BankServiceCode.STATEMENTS
                    )
            );

            UUID serviceId = service.getId();

            assertEquals(1L, service.getVersion());
            assertEquals(1L, service.getEpoch());

            service.updateDisplayName(
                    "Account Statements",
                    UPDATED
            );

            services.saveAndFlush(service);

            entityManager.clear();

            BankService updated =
                    services.findByIdAndBankId(
                            serviceId,
                            bankId
                    ).orElseThrow();

            assertEquals(2L, updated.getVersion());
            assertEquals(1L, updated.getEpoch());

            updated.retire(UPDATED.plusSeconds(60));

            services.saveAndFlush(updated);

            entityManager.clear();

            BankService retired =
                    services.findByIdAndBankId(
                            serviceId,
                            bankId
                    ).orElseThrow();

            assertEquals(
                    BankServiceStatus.RETIRED,
                    retired.getStatus()
            );

            assertEquals(3L, retired.getVersion());
            assertEquals(2L, retired.getEpoch());

            // Retired definitions remain available
            // as historical administrative metadata.
            assertEquals(
                    1,
                    services.findAllByBankIdOrderByServiceCodeAsc(
                            bankId
                    ).size()
            );

            // But retired definitions must not be
            // returned as active provisioning candidates.
            assertTrue(
                    services
                            .findAllByBankIdAndStatusOrderByServiceCodeAsc(
                                    bankId,
                                    BankServiceStatus.ACTIVE
                            ).isEmpty()
            );
        });
    }

    /**
     * Pessimistic row locking must remain bank-scoped
     * and execute inside an existing transaction.
     */
    @Test
    void shouldAcquireBankScopedServiceLock() {

        inRollbackTransaction(() -> {

            BankService service = services.saveAndFlush(
                    createService(
                            bankId,
                            BankServiceCode.BALANCE
                    )
            );

            entityManager.clear();

            assertTrue(
                    services.lockByIdAndBankId(
                            service.getId(),
                            foreignBankId
                    ).isEmpty()
            );

            BankService locked =
                    services.lockByIdAndBankId(
                            service.getId(),
                            bankId
                    ).orElseThrow();

            assertEquals(
                    service.getId(),
                    locked.getId()
            );
        });
    }

    /**
     * Verify effective runtime privileges rather than
     * trusting migration declarations alone.
     */
    @Test
    void shouldPreserveRestrictedRuntimePrivileges() {

        verifyConnection(runtime, "banking_app");

        assertTrue(hasPrivilege("bank_service", "SELECT"));
        assertTrue(hasPrivilege("bank_service", "INSERT"));
        assertTrue(hasPrivilege("bank_service", "UPDATE"));

        assertFalse(hasPrivilege("bank_service", "DELETE"));

        assertTrue(hasPrivilege("service_permission", "SELECT"));
        assertTrue(hasPrivilege("service_permission", "INSERT"));

        assertFalse(hasPrivilege("service_permission", "DELETE"));

        assertTrue(hasPrivilege("permission", "SELECT"));

        assertFalse(hasPrivilege("permission", "INSERT"));
        assertFalse(hasPrivilege("permission", "UPDATE"));
        assertFalse(hasPrivilege("permission", "DELETE"));
    }

    // -------------------------------------------------
    // Test fixture helpers
    // -------------------------------------------------

    private BankService createService(
            UUID owningBankId,
            BankServiceCode serviceCode
    ) {

        return BankService.create(
                UUID.randomUUID(),
                owningBankId,
                serviceCode,
                serviceCode.name(),
                BankServiceScope.ACCOUNT,
                ACTOR,
                CREATED
        );
    }
    /**
     * Creates synthetic audit evidence from persisted
     * service metadata.
     */
    private BankServiceCreatedAudit createAuditEvent(
            BankService service,
            UUID auditBankId,
            UUID correlationId
    ) {

        return new BankServiceCreatedAudit(
                auditBankId,
                ACTOR,
                service.getId(),
                correlationId,
                CREATED,
                "Approved synthetic service creation",
                service.getServiceCode().name(),
                service.getDisplayName(),
                service.getScope().name(),
                List.of("BALANCE.VIEW"),
                service.getVersion(),
                service.getEpoch()
        );
    }

    private ServicePermission createMapping(
            BankService service,
            UUID permissionId,
            String permissionCode
    ) {

        return ServicePermission.create(
                UUID.randomUUID(),
                service,
                permissionId,
                permissionCode,
                "ACCOUNT"
        );
    }

    /**
     * Resolve permission identifiers from the fixed V2
     * catalog instead of hardcoding production UUIDs.
     */
    private UUID resolvePermission(String permissionCode) {

        UUID permissionId = runtime.queryForObject(
                """
                SELECT id
                FROM public.permission
                WHERE permission_code = ?
                  AND scope = 'ACCOUNT'
                """,
                UUID.class,
                permissionCode
        );

        assertNotNull(permissionId);

        return permissionId;
    }

    /**
     * Every runtime test transaction is rolled back.
     *
     * This prevents test-created services and mappings
     * from leaking into subsequent integration tests.
     */
    private void inRollbackTransaction(Runnable action) {

        var transaction =
                new TransactionTemplate(transactionManager);

        transaction.executeWithoutResult(status -> {

            try {

                action.run();

            } finally {

                status.setRollbackOnly();
            }
        });
    }
    private void insertBank(UUID id) {

        // Generate a synthetic bank code that satisfies
        // the existing ck_bank_code constraint.
        //
        // PostgreSQL requires uppercase, nonblank bank codes.
        // Keep the value within the varchar(20) limit.
        //
        // Locale.ROOT ensures deterministic uppercase
        // conversion across developer and CI environments.
        String bankCode =
                "P6_" + id.toString()
                        .replace("-", "")
                        .substring(0, 16)
                        .toUpperCase(Locale.ROOT);

        owner.update(
                """
                INSERT INTO public.bank
                (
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
                id,
                bankCode,
                "P6 Synthetic Test Bank",
                "support@example.com",
                ACTOR
        );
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

    private boolean hasPrivilege(
            String tableName,
            String privilege
    ) {

        Boolean allowed = runtime.queryForObject(
                """
                SELECT has_table_privilege(
                    current_user,
                    ?,
                    ?
                )
                """,
                Boolean.class,
                "public." + tableName,
                privilege
        );

        return Boolean.TRUE.equals(allowed);
    }

    /**
     * Verify the actual PostgreSQL failure classification
     * rather than accepting an unrelated exception.
     */
    private static void assertSqlState(
            String expected,
            Throwable failure
    ) {

        Throwable current = failure;

        while (current != null) {

            if (current instanceof SQLException sqlException) {

                if (expected.equals(sqlException.getSQLState())) {
                    return;
                }
            }

            current = current.getCause();
        }

        fail(
                "Expected PostgreSQL SQLSTATE " + expected,
                failure
        );
    }
    /**
     * Verifies that the audit writer inserts actual
     * PostgreSQL JSONB evidence in the business transaction.
     *
     * The service, mapping and audit must all roll back
     * when the enclosing transaction is rolled back.
     */
    @Test
    void shouldPersistServiceCreationAuditInBusinessTransaction() {

        UUID correlationId = UUID.randomUUID();

        inRollbackTransaction(() -> {

            BankService service = services.saveAndFlush(
                    createService(
                            bankId,
                            BankServiceCode.BALANCE
                    )
            );

            permissions.saveAndFlush(
                    createMapping(
                            service,
                            resolvePermission("BALANCE.VIEW"),
                            "BALANCE.VIEW"
                    )
            );

            auditPort.appendBankServiceCreationSuccess(
                    createAuditEvent(
                            service,
                            bankId,
                            correlationId
                    )
            );

            Integer auditCount = runtime.queryForObject(
                    """
                    SELECT COUNT(*)
                    FROM public.audit_log
                    WHERE bank_id = ?
                      AND correlation_id = ?
                      AND action = 'BANK_SERVICE.CREATE'
                      AND target_type = 'BANK_SERVICE'
                      AND target_ref = ?
                      AND outcome = 'SUCCESS'
                      AND company_id IS NULL
                      AND before_state IS NULL
                      AND after_state ->> 'serviceCode' = 'BALANCE'
                      AND after_state ->> 'status' = 'ACTIVE'
                      AND after_state ->> 'scope' = 'ACCOUNT'
                      AND after_state ->> 'version' = '1'
                      AND after_state ->> 'epoch' = '1'
                      AND after_state -> 'permissions'
                          = jsonb_build_array('BALANCE.VIEW'::text)
                    """,
                    Integer.class,
                    bankId,
                    correlationId,
                    service.getId().toString()
            );

            assertEquals(1, auditCount);
        });

        // The enclosing transaction was rolled back.
        // The audit evidence must not have committed separately.
        Integer remainingAudits = runtime.queryForObject(
                """
                SELECT COUNT(*)
                FROM public.audit_log
                WHERE bank_id = ?
                  AND correlation_id = ?
                """,
                Integer.class,
                bankId,
                correlationId
        );

        assertEquals(0, remainingAudits);

        assertFalse(
                services.existsByBankIdAndServiceCode(
                        bankId,
                        BankServiceCode.BALANCE
                )
        );
    }
    /**
     * The audit writer must reject direct invocation
     * without an enclosing business transaction.
     */
    @Test
    void shouldRejectServiceAuditWithoutBusinessTransaction() {

        var event = new BankServiceCreatedAudit(
                bankId,
                ACTOR,
                UUID.randomUUID(),
                UUID.randomUUID(),
                CREATED,
                "Approved synthetic service creation",
                "BALANCE",
                "Balance",
                "ACCOUNT",
                List.of("BALANCE.VIEW"),
                1L,
                1L
        );

        assertThrows(
                IllegalTransactionStateException.class,
                () -> auditPort
                        .appendBankServiceCreationSuccess(event)
        );

        Integer auditCount = runtime.queryForObject(
                """
                SELECT COUNT(*)
                FROM public.audit_log
                WHERE correlation_id = ?
                """,
                Integer.class,
                event.correlationId()
        );

        assertEquals(0, auditCount);
    }
    /**
     * Forces a real PostgreSQL audit foreign-key violation.
     *
     * Verifies that a failed audit insert rolls back
     * both service creation and its permission mapping.
     *
     * No constraints or privileges are modified.
     */
    @Test
    void shouldRollbackServiceCreationWhenAuditFails() {

        UUID invalidAuditBankId = UUID.randomUUID();

        UUID correlationId = UUID.randomUUID();

        // Intentionally use a nonexistent bank in the audit event.
        // This simulates an audit persistence failure.
        var failure = assertThrows(
                DataIntegrityViolationException.class,
                () -> {

                    var transaction =
                            new TransactionTemplate(transactionManager);

                    transaction.executeWithoutResult(status -> {

                        BankService service = services.saveAndFlush(
                                createService(
                                        bankId,
                                        BankServiceCode.BALANCE
                                )
                        );

                        permissions.saveAndFlush(
                                createMapping(
                                        service,
                                        resolvePermission("BALANCE.VIEW"),
                                        "BALANCE.VIEW"
                                )
                        );

                        auditPort.appendBankServiceCreationSuccess(
                                createAuditEvent(
                                        service,
                                        invalidAuditBankId,
                                        correlationId
                                )
                        );

                        // Do not mark rollback manually.
                        // The audit exception must cause rollback.
                    });
                }
        );

        // Confirm the expected PostgreSQL foreign-key failure.
        assertSqlState("23503", failure);

        // The service must not survive the audit failure.
        assertFalse(
                services.existsByBankIdAndServiceCode(
                        bankId,
                        BankServiceCode.BALANCE
                )
        );

        Integer remainingMappings = runtime.queryForObject(
                """
                SELECT COUNT(*)
                FROM public.service_permission
                WHERE bank_id = ?
                """,
                Integer.class,
                bankId
        );

        assertEquals(0, remainingMappings);

        Integer remainingAudits = runtime.queryForObject(
                """
                SELECT COUNT(*)
                FROM public.audit_log
                WHERE correlation_id = ?
                """,
                Integer.class,
                correlationId
        );

        assertEquals(0, remainingAudits);
    }
    /**
     * Verifies actual PostgreSQL before/after JSONB
     * evidence for service maintenance.
     *
     * Both metadata-only maintenance and retirement
     * must use the existing transaction.
     */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldPersistServiceMaintenanceAudit(
            boolean retire
    ) {

        UUID correlationId = UUID.randomUUID();

        inRollbackTransaction(() -> {

            BankService service = services.saveAndFlush(
                    createService(
                            bankId,
                            BankServiceCode.BALANCE
                    )
            );

            permissions.saveAndFlush(
                    createMapping(
                            service,
                            resolvePermission("BALANCE.VIEW"),
                            "BALANCE.VIEW"
                    )
            );

            // Capture state before changing the managed entity.
            ServiceState before =
                    maintenanceSnapshot(service);

            Instant changedAt =
                    service.getUpdatedAt().plusSeconds(1);

            service.updateDisplayName(
                    "Updated Account Balance",
                    changedAt
            );

            if (retire) {

                service.retire(changedAt.plusSeconds(1));
            }

            // Flush both changes together so Hibernate
            // advances the version only once.
            BankService saved =
                    services.saveAndFlush(service);

            ServiceState after =
                    maintenanceSnapshot(saved);

            String expectedStatus = retire
                    ? "RETIRED"
                    : "ACTIVE";

            String expectedAction = retire
                    ? "BANK_SERVICE.RETIRE"
                    : "BANK_SERVICE.UPDATE";

            long expectedEpoch = retire ? 2L : 1L;

            assertEquals(1L, before.version());

            assertEquals(2L, after.version());

            assertEquals(expectedEpoch, after.epoch());

            assertEquals(expectedStatus, after.status());

            var event = new BankServiceMaintainedAudit(
                    bankId,
                    ACTOR,
                    saved.getId(),
                    correlationId,
                    Instant.now(),
                    "Approved synthetic service maintenance",
                    before,
                    after
            );

            auditPort.appendBankServiceMaintenanceSuccess(
                    event
            );

            // Query actual persisted audit evidence using
            // the runtime DataSource in the same transaction.
            Integer matchingAudits = runtime.queryForObject(
                    """
                    SELECT COUNT(*)
                    FROM public.audit_log
                    WHERE bank_id = ?
                      AND company_id IS NULL
                      AND correlation_id = ?
                      AND target_ref = ?
                      AND actor_ref = ?
                      AND action = ?
                      AND target_type = 'BANK_SERVICE'
                      AND outcome = 'SUCCESS'
                      AND reason = ?
                      AND before_state ->> 'displayName' = ?
                      AND before_state ->> 'status' = 'ACTIVE'
                      AND before_state ->> 'version' = '1'
                      AND before_state ->> 'epoch' = '1'
                      AND after_state ->> 'displayName' = ?
                      AND after_state ->> 'status' = ?
                      AND after_state ->> 'version' = '2'
                      AND after_state ->> 'epoch' = ?
                    """,
                    Integer.class,
                    bankId,
                    correlationId,
                    saved.getId().toString(),
                    ACTOR,
                    expectedAction,
                    event.reason(),
                    before.displayName(),
                    "Updated Account Balance",
                    expectedStatus,
                    Long.toString(expectedEpoch)
            );

            assertEquals(1, matchingAudits);
        });

        // The enclosing test transaction was rolled back.
        // The success audit must not have committed independently.
        Integer remainingAudits = runtime.queryForObject(
                """
                SELECT COUNT(*)
                FROM public.audit_log
                WHERE bank_id = ?
                  AND correlation_id = ?
                """,
                Integer.class,
                bankId,
                correlationId
        );

        assertEquals(0, remainingAudits);

        assertFalse(
                services.existsByBankIdAndServiceCode(
                        bankId,
                        BankServiceCode.BALANCE
                )
        );
    }
    /**
     * Successful maintenance auditing must not be
     * independently committed outside a business transaction.
     */
    @Test
    void shouldRejectMaintenanceAuditWithoutTransaction() {

        UUID correlationId = UUID.randomUUID();

        var before = new ServiceState(
                "Account Balance",
                "ACTIVE",
                1L,
                1L
        );

        var after = new ServiceState(
                "Updated Account Balance",
                "ACTIVE",
                2L,
                1L
        );

        var event = new BankServiceMaintainedAudit(
                bankId,
                ACTOR,
                UUID.randomUUID(),
                correlationId,
                Instant.now(),
                "Approved synthetic service maintenance",
                before,
                after
        );

        assertThrows(
                IllegalTransactionStateException.class,
                () -> auditPort
                        .appendBankServiceMaintenanceSuccess(event)
        );

        Integer remainingAudits = runtime.queryForObject(
                """
                SELECT COUNT(*)
                FROM public.audit_log
                WHERE bank_id = ?
                  AND correlation_id = ?
                """,
                Integer.class,
                bankId,
                correlationId
        );

        assertEquals(0, remainingAudits);
    }
}