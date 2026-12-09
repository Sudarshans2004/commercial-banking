package com.commercialbanking.user;

import com.commercialbanking.CommercialBankingApplication;

import com.commercialbanking.audit.api.AuditPort;
import com.commercialbanking.audit.api.CompanyUserCreatedAudit;

import com.commercialbanking.user.application.CreateCompanyUser;
import com.commercialbanking.user.application.port.CompanyUserCreationAudit;
import com.commercialbanking.user.application.port.CompanyUserCreationAuthority.CreationScope;
import com.commercialbanking.user.persistence.CompanyUserCreator;

import org.junit.jupiter.api.*;

import org.springframework.boot.SpringApplication;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;

import java.sql.SQLException;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Locale;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Verifies the actual production company user audit
 * infrastructure against PostgreSQL.
 *
 * No mocked audit adapter, audit writer or audit
 * repository is registered in this test.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class CompanyUserAuditPostgresIT {

    private ConfigurableApplicationContext context;

    // Privileged connection exclusively for synthetic
    // fixture initialization and cleanup.
    private JdbcTemplate owner;

    // Restricted banking_app connection used to
    // verify actual business persistence.
    private JdbcTemplate runtime;

    private TransactionTemplate transaction;

    private CompanyUserCreator creator;

    private CompanyUserCreationAudit audit;

    private AuditPort auditPort;

    // Unique fixture identifiers prevent interference
    // with other integration test suites.
    private final UUID bankId = UUID.randomUUID();

    private final UUID otherBankId = UUID.randomUUID();

    private final UUID companyId = UUID.randomUUID();

    private final String actorRef =
            UUID.randomUUID().toString();

    private CreationScope scope;

    /**
     * Starts the actual Spring application with
     * the isolated PostgreSQL integration database.
     */
    @BeforeAll
    void start() {

        // Missing integration configuration must fail the test suite.
        String url = System.getenv("D22_TEST_DB_URL");

        assertNotNull(
                url,
                "D22_TEST_DB_URL must be configured"
        );

        assertFalse(
                url.isBlank(),
                "D22_TEST_DB_URL must not be blank"
        );

        // Protect development and production databases.
        assertTrue(
                url.matches(
                        "jdbc:postgresql://127\\.0\\.0\\.1:5434/"
                                + "d22_[a-z0-9_]+_test"
                ),
                "Dedicated D2.2 integration database required"
        );

        String ownerUser =
                System.getenv("D22_TEST_DB_OWNER");

        // Owner credentials are used for fixture administration
        // and Flyway schema migrations.
        String ownerPassword =
                System.getenv("TEST_DB_OWNER_PASSWORD");


        // Runtime credentials are used by the application
        // through the restricted banking_app database role.
        String runtimePassword =
                System.getenv("TEST_DB_PASSWORD");
        assertEquals("banking_owner", ownerUser);

        // Validate both credentials before creating database connections.
        assertNotNull(ownerPassword, "TEST_DB_OWNER_PASSWORD is required");
        assertFalse(ownerPassword.isBlank());

        assertNotNull(runtimePassword, "TEST_DB_PASSWORD is required");
        assertFalse(runtimePassword.isBlank());

        owner = new JdbcTemplate(
                new DriverManagerDataSource(
                        url,
                        ownerUser,
                        ownerPassword
                )
        );

        var app = new SpringApplication(
                CommercialBankingApplication.class
        );

        // Explicit PostgreSQL settings override the
        // connection settings in the shared test profile.
        context = app.run(
                "--server.port=0",
                "--spring.profiles.active=test",

                "--spring.datasource.url=" + url,

                "--spring.datasource.username=banking_app",

                "--spring.datasource.password="
                        + runtimePassword,

                "--spring.datasource.driver-class-name="
                        + "org.postgresql.Driver",

                "--spring.jpa.database-platform="
                        + "org.hibernate.dialect.PostgreSQLDialect",

                "--spring.jpa.hibernate.ddl-auto=validate",

                "--spring.flyway.enabled=true",

                "--spring.flyway.url=" + url,

                "--spring.flyway.user=" + ownerUser,

                "--spring.flyway.password="
                        + ownerPassword,

                "--spring.flyway.clean-disabled=true",

                "--spring.data.redis.database=1",

                // Identity event processing is outside
                // the scope of these audit tests.
                "--app.identity.events.enabled=false"
        );

        runtime = new JdbcTemplate(
                context.getBean(DataSource.class)
        );

        // Ensure business operations are executed
        // using the restricted application role.
        assertEquals(
                "banking_app",
                runtime.queryForObject(
                        "SELECT current_user",
                        String.class
                )
        );

        assertEquals(
                "banking_owner",
                owner.queryForObject(
                        "SELECT current_user",
                        String.class
                )
        );

        assertEquals(
                url.substring(url.lastIndexOf('/') + 1),
                runtime.queryForObject(
                        "SELECT current_database()",
                        String.class
                )
        );

        // Obtain the real Spring-managed components.
        // Transaction annotations must be exercised
        // through Spring proxies, not manual instances.
        creator = context.getBean(
                CompanyUserCreator.class
        );

        audit = context.getBean(
                CompanyUserCreationAudit.class
        );

        auditPort = context.getBean(
                AuditPort.class
        );

        transaction = new TransactionTemplate(
                context.getBean(
                        PlatformTransactionManager.class
                )
        );

        // Confirm there is only one production
        // implementation of the member audit port.
        assertEquals(
                1,
                context.getBeansOfType(
                        CompanyUserCreationAudit.class
                ).size()
        );

        seedFixtures();

        scope = new CreationScope(
                bankId,
                companyId,
                actorRef
        );
    }

    /**
     * Creates isolated synthetic bank and company fixtures.
     *
     * The second bank is needed to test the composite
     * bank-company foreign key on audit_log.
     */
    private void seedFixtures() {

        insertBank(bankId);
        insertBank(otherBankId);

        owner.update("""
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
                    activated_at,
                    created_by,
                    created_at,
                    updated_at
                )
                VALUES (
                    ?, ?, ?,
                    'Audit Integration Company',
                    'LLC',
                    'Integration Contact',
                    'audit@example.test',
                    'test-representative',
                    'APPROVED',
                    'ACTIVE',
                    now(),
                    'integration-test',
                    now(),
                    now()
                )
                """,
                companyId,
                bankId,
                companyId.toString()
        );
    }

    private void insertBank(UUID id) {

        owner.update("""
                INSERT INTO public.bank (
                    id,
                    bank_code,
                    legal_name,
                    support_email,
                    created_by,
                    created_at,
                    updated_at
                )
                VALUES (
                    ?, ?,
                    'Audit Integration Bank',
                    'support@example.test',
                    'integration-test',
                    now(),
                    now()
                )
                """,
                id,
                id.toString()
                        .substring(0, 16)
                        .toUpperCase(Locale.ROOT)
        );
    }

    /**
     * Verifies committed member and audit records using
     * the real production creator and audit adapter.
     */
    @Test
    void commitsMemberAndProductionAuditTogether() {

        UUID memberId = UUID.randomUUID();

        UUID correlationId = UUID.randomUUID();

        Instant eventAt = eventTime();

        transaction.executeWithoutResult(status -> {

            creator.insert(
                    memberId,
                    companyId,
                    actorRef,
                    eventAt,
                    newMember(memberId)
            );

            audit.memberCreated(
                    scope,
                    memberId,
                    eventAt,
                    correlationId
            );
        });

        // These checks execute after transaction commit.
        assertEquals(1L, memberCount(memberId));

        assertEquals(1L, auditCount(correlationId));

        // Verify every required audit attribute against
        // the actual PostgreSQL record.
        Long matchingAudit = runtime.queryForObject("""
                SELECT count(*)
                FROM public.audit_log
                WHERE bank_id = ?
                  AND company_id = ?
                  AND actor_ref = ?
                  AND target_ref = ?
                  AND correlation_id = ?
                  AND event_at = ?
                  AND action = 'MEMBER_CREATED'
                  AND target_type = 'COMPANY_USER'
                  AND outcome = 'SUCCESS'
                  AND reason = 'Member created'
                  AND hold_ref IS NULL
                  AND before_state IS NULL
                  AND after_state IS NULL
                """,
                Long.class,
                bankId,
                companyId,
                actorRef,
                memberId.toString(),
                correlationId,
                eventAt.atOffset(ZoneOffset.UTC)
        );

        assertEquals(1L, matchingAudit);
    }

    /**
     * The production adapter must never append success
     * evidence outside an existing business transaction.
     */
    @Test
    void adapterRejectsMissingTransaction() {

        UUID correlationId = UUID.randomUUID();

        assertThrows(
                IllegalTransactionStateException.class,
                () -> audit.memberCreated(
                        scope,
                        UUID.randomUUID(),
                        eventTime(),
                        correlationId
                )
        );

        assertEquals(0L, auditCount(correlationId));
    }

    /**
     * Protects the shared audit infrastructure even when
     * another module invokes AuditPort directly.
     */
    @Test
    void auditWriterRejectsMissingTransaction() {

        UUID correlationId = UUID.randomUUID();

        CompanyUserCreatedAudit event =
                new CompanyUserCreatedAudit(
                        bankId,
                        companyId,
                        actorRef,
                        UUID.randomUUID(),
                        correlationId,
                        eventTime()
                );

        assertThrows(
                IllegalTransactionStateException.class,
                () -> auditPort
                        .appendCompanyUserCreationSuccess(event)
        );

        assertEquals(0L, auditCount(correlationId));
    }

    /**
     * Forces a genuine PostgreSQL foreign key violation.
     *
     * An audit persistence failure must roll back
     * the earlier member insertion.
     */
    @Test
    void auditDatabaseFailureRollsBackMemberCreation() {

        UUID memberId = UUID.randomUUID();

        UUID correlationId = UUID.randomUUID();

        Instant eventAt = eventTime();

        // The company belongs to bankId, not otherBankId.
        CreationScope invalidScope = new CreationScope(
                otherBankId,
                companyId,
                actorRef
        );

        DataIntegrityViolationException failure =
                assertThrows(
                        DataIntegrityViolationException.class,
                        () -> transaction.executeWithoutResult(
                                status -> {

                                    creator.insert(
                                            memberId,
                                            companyId,
                                            actorRef,
                                            eventAt,
                                            newMember(memberId)
                                    );

                                    // Confirm that the member
                                    // exists before audit failure.
                                    assertEquals(
                                            1L,
                                            memberCount(memberId)
                                    );

                                    audit.memberCreated(
                                            invalidScope,
                                            memberId,
                                            eventAt,
                                            correlationId
                                    );
                                }
                        )
                );

        // PostgreSQL SQLSTATE 23503 represents
        // a foreign key constraint violation.
        assertEquals("23503", findSqlState(failure));

        // Both checks execute after rollback.
        assertEquals(0L, memberCount(memberId));

        assertEquals(0L, auditCount(correlationId));
    }

    /**
     * Verifies that successfully inserted audit evidence
     * cannot survive a later business transaction failure.
     */
    @Test
    void laterFailureRollsBackMemberAndAudit() {

        UUID memberId = UUID.randomUUID();

        UUID correlationId = UUID.randomUUID();

        Instant eventAt = eventTime();

        IllegalStateException expected =
                new IllegalStateException(
                        "Simulated later business failure"
                );

        IllegalStateException actual =
                assertThrows(
                        IllegalStateException.class,
                        () -> transaction.executeWithoutResult(
                                status -> {

                                    creator.insert(
                                            memberId,
                                            companyId,
                                            actorRef,
                                            eventAt,
                                            newMember(memberId)
                                    );

                                    audit.memberCreated(
                                            scope,
                                            memberId,
                                            eventAt,
                                            correlationId
                                    );

                                    // Both writes exist inside
                                    // the active transaction.
                                    assertEquals(
                                            1L,
                                            memberCount(memberId)
                                    );

                                    assertEquals(
                                            1L,
                                            auditCount(correlationId)
                                    );

                                    // Simulates a failure after
                                    // successful audit persistence.
                                    throw expected;
                                }
                        )
                );

        assertSame(expected, actual);

        // Neither record may survive transaction rollback.
        assertEquals(0L, memberCount(memberId));

        assertEquals(0L, auditCount(correlationId));
    }

    /**
     * Generates a unique valid creation request.
     */
    private CreateCompanyUser newMember(UUID id) {

        return new CreateCompanyUser(
                "Audit",
                "Member",
                "audit-" + id,
                "audit-" + id + "@example.test",
                null
        );
    }

    private Instant eventTime() {

        // Avoid differences caused by PostgreSQL
        // timestamp precision during equality checks.
        return Instant.now()
                .truncatedTo(ChronoUnit.SECONDS);
    }

    private long memberCount(UUID memberId) {

        return runtime.queryForObject("""
                SELECT count(*)
                FROM public.company_user
                WHERE id = ?
                  AND company_id = ?
                """,
                Long.class,
                memberId,
                companyId
        );
    }

    private long auditCount(UUID correlationId) {

        return runtime.queryForObject("""
                SELECT count(*)
                FROM public.audit_log
                WHERE correlation_id = ?
                """,
                Long.class,
                correlationId
        );
    }

    /**
     * Extracts the real SQLSTATE from the translated
     * Spring database exception.
     */
    private String findSqlState(Throwable failure) {

        Throwable current = failure;

        while (current != null) {

            if (current instanceof SQLException sql) {

                return sql.getSQLState();
            }

            current = current.getCause();
        }

        return null;
    }

    /**
     * Removes only synthetic records created by this
     * test suite using the privileged fixture connection.
     *
     * Runtime database permissions remain unchanged.
     */
    @AfterAll
    void cleanup() {

        try {

            if (owner != null && context != null) {

                owner.update("""
                        DELETE FROM public.audit_log
                        WHERE bank_id IN (?, ?)
                        """,
                        bankId,
                        otherBankId
                );

                owner.update("""
                        DELETE FROM public.company_user
                        WHERE company_id = ?
                        """,
                        companyId
                );

                owner.update("""
                        DELETE FROM public.company
                        WHERE id = ?
                        """,
                        companyId
                );

                owner.update("""
                        DELETE FROM public.bank
                        WHERE id IN (?, ?)
                        """,
                        bankId,
                        otherBankId
                );
            }

        } finally {

            if (context != null) {

                context.close();
            }
        }
    }
}