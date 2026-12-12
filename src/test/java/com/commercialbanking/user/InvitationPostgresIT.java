package com.commercialbanking.user;

import com.commercialbanking.CommercialBankingApplication;

import com.commercialbanking.user.application.InvitationService;
import com.commercialbanking.user.application.MemberCommandException;
import com.commercialbanking.user.application.ProfilePatch;

import com.commercialbanking.user.application.port.CompanyUserSessionActivity;
import com.commercialbanking.user.application.port.InvitationDelivery;

import com.commercialbanking.user.domain.InvitationDeliveryOutcome;
import com.commercialbanking.user.domain.InvitationDeliveryState;
import com.commercialbanking.user.domain.InvitationStatus;

import com.commercialbanking.user.persistence.Invitation;

import org.junit.jupiter.api.*;

import org.springframework.boot.SpringApplication;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.support.GenericApplicationContext;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Timestamp;

import java.time.Duration;
import java.time.Instant;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import org.springframework.dao.DataIntegrityViolationException;

import java.sql.SQLException;
import java.security.SecureRandom;
import java.time.temporal.ChronoUnit;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.CountDownLatch;

/**
 * Real PostgreSQL integration tests for D2.4 invitation
 * issuance, replacement and post-commit delivery.
 *
 * Uses actual Flyway migrations, Hibernate, database-backed
 * authorization, audit infrastructure and command receipts.
 *
 * Only external session activity and delivery dependencies
 * are replaced with test-controlled mocks.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class InvitationPostgresIT {

    private static final String EMAIL =
            "member@example.test";

    private static final String INVITATION_ROUTE =
            "POST /api/v1/company/users/{id}/invitations";

    private ConfigurableApplicationContext context;

    // Migration owner connection is used exclusively
    // for fixture preparation, verification and cleanup.
    private JdbcTemplate owner;

    // Actual Spring-managed invitation application service.
    private InvitationService service;

    // External dependencies are controlled by the tests.
    private final InvitationDelivery provider =
            mock(InvitationDelivery.class);

    private final CompanyUserSessionActivity sessionActivity =
            mock(CompanyUserSessionActivity.class);

    // Each test receives an independent fixture hierarchy.
    private UUID bankId;

    private UUID companyId;

    private UUID foreignCompanyId;

    private UUID adminId;

    private UUID bindingId;

    private UUID memberId;

    private String issuer;

    private String subject;

    /**
     * Initializes the actual Spring application once.
     *
     * Integration configuration must be present.
     * Missing credentials must fail the test instead
     * of silently skipping execution.
     */
    @BeforeAll
    void start() {

        String url = requiredEnvironment(
                "D22_TEST_DB_URL"
        );

        String ownerUser = requiredEnvironment(
                "D22_TEST_DB_OWNER"
        );

        String ownerPassword = requiredEnvironment(
                "TEST_DB_OWNER_PASSWORD"
        );

        String runtimePassword = requiredEnvironment(
                "TEST_DB_PASSWORD"
        );

        // Prevent accidental execution against development
        // or non-disposable banking databases.
        assertTrue(
                url.matches(
                        "jdbc:postgresql://[^/]+/d22_[a-z0-9_]+_test"
                ),
                "Dedicated d22 integration database required"
        );

        assertEquals(
                "banking_owner",
                ownerUser
        );

        owner = new JdbcTemplate(
                new DriverManagerDataSource(
                        url,
                        ownerUser,
                        ownerPassword
                )
        );

        SpringApplication app = new SpringApplication(
                CommercialBankingApplication.class
        );

        app.addInitializers(applicationContext -> {

            GenericApplicationContext ctx =
                    (GenericApplicationContext)
                            applicationContext;

            // Override only session activity.
            // Database administrator authorization remains real.
            ctx.registerBean(
                    "testInvitationSessionActivity",

                    CompanyUserSessionActivity.class,

                    () -> sessionActivity,

                    definition ->
                            definition.setPrimary(true)
            );

            // Use a controlled delivery provider while
            // retaining the actual InvitationDispatcher.
            ctx.registerBean(
                    "testInvitationDelivery",

                    InvitationDelivery.class,

                    () -> provider,

                    definition ->
                            definition.setPrimary(true)
            );
        });

        context = app.run(

                "--server.port=0",

                "--spring.profiles.active=test",

                // Application operations use the restricted
                // runtime database role.
                "--spring.datasource.url=" + url,

                "--spring.datasource.username=banking_app",

                "--spring.datasource.password="
                        + runtimePassword,

                // Flyway remains responsible for the schema.
                "--spring.flyway.enabled=true",

                "--spring.flyway.url=" + url,

                "--spring.flyway.user=" + ownerUser,

                "--spring.flyway.password="
                        + ownerPassword,

                "--spring.flyway.clean-disabled=true",

                "--spring.jpa.hibernate.ddl-auto=validate",

                "--spring.jpa.open-in-view=false",

                // Never use development Redis database 0.
                "--spring.data.redis.database=1",

                // Prevent external identity event processing.
                "--app.identity.events.enabled=false",

                // Mailpit must not receive integration
                // test invitation credentials.
                "--app.company.invitation.mailpit.enabled=false"
        );

        // Retrieve the Spring-managed transactional service.
        // Never instantiate this service manually.
        service = context.getBean(
                InvitationService.class
        );

        issuer = context.getEnvironment()
                .getRequiredProperty(
                        "app.identity.company.issuer-uri"
                );
    }

    /**
     * Creates fresh fixtures and an authenticated
     * primary administrator before every test.
     */
    @BeforeEach
    void prepare() {

        reset(provider, sessionActivity);

        bankId = UUID.randomUUID();

        companyId = UUID.randomUUID();

        foreignCompanyId = UUID.randomUUID();

        adminId = UUID.randomUUID();

        bindingId = UUID.randomUUID();

        memberId = UUID.randomUUID();

        subject = UUID.randomUUID().toString();

        seedBank();

        seedCompany(companyId);

        seedCompany(foreignCompanyId);

        seedPrimaryAdministrator();

        seedInvitedMember(companyId, memberId);

        authenticateAdministrator();

        // Default delivery behavior: confirmed acceptance.
        //
        // Before reporting acceptance, verify that the
        // original issuance transaction has committed.
        when(provider.deliver(
                any(UUID.class),
                any(UUID.class),
                any(UUID.class),
                anyString(),
                anyString(),
                any(Instant.class)

        )).thenAnswer(call -> {

            UUID deliveredCompany =
                    call.getArgument(0);

            UUID deliveredMember =
                    call.getArgument(1);

            UUID deliveredInvitation =
                    call.getArgument(2);

            String recipient =
                    call.getArgument(3);

            String rawToken =
                    call.getArgument(4);

            Instant expiresAt =
                    call.getArgument(5);

            // Network delivery must not execute inside
            // an active database transaction.
            assertFalse(
                    TransactionSynchronizationManager
                            .isActualTransactionActive(),

                    "Provider must execute outside a transaction"
            );

            assertEquals(companyId, deliveredCompany);

            assertEquals(EMAIL, recipient);

            // Read through an independent database connection.
            // This proves the issue is committed and visible
            // before the external provider is invoked.
            Map<String, Object> row = invitationRow(
                    deliveredInvitation
            );

            assertEquals(
                    deliveredMember,
                    row.get("user_id")
            );

            assertEquals(
                    "ISSUED",
                    row.get("status")
            );

            assertEquals(
                    "PENDING",
                    row.get("delivery_state")
            );

            assertEquals(
                    expiresAt,

                    ((Timestamp) row.get("expires_at"))
                            .toInstant()
            );

            // Independently calculate SHA-256 from the
            // temporarily delivered credential.
            byte[] expectedDigest =
                    MessageDigest.getInstance("SHA-256")
                            .digest(
                                    rawToken.getBytes(
                                            StandardCharsets.US_ASCII
                                    )
                            );

            assertArrayEquals(
                    expectedDigest,
                    (byte[]) row.get("token_digest")
            );

            // Success audit and command receipt must
            // already be committed before delivery begins.
            assertEquals(
                    1,
                    auditCount(deliveredInvitation)
            );

            assertEquals(
                    1,
                    receiptCount(deliveredInvitation)
            );

            return InvitationDeliveryOutcome.ACCEPTED;
        });
    }

    /**
     * Creates a bank owned exclusively by this test.
     */
    private void seedBank() {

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
                    ?,
                    ?,
                    'Invitation Test Bank',
                    'support@example.test',
                    'test',
                    now(),
                    now()
                )
                """,

                bankId,

                bankId.toString()
                        .substring(0, 16)
                        .toUpperCase(Locale.ROOT)
        );
    }

    /**
     * Creates an approved and digitally active company.
     */
    private void seedCompany(UUID tenantId) {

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
                    ?,
                    ?,
                    ?,
                    'Invitation Test Company',
                    'LLC',
                    'Test',
                    'company@example.test',
                    'verified',
                    'APPROVED',
                    'ACTIVE',
                    now(),
                    'test',
                    now(),
                    now()
                )
                """,

                tenantId,
                bankId,
                tenantId.toString()
        );
    }

    /**
     * Creates a genuine database-backed administrator
     * with a protected current PRIMARY role binding.
     */
    private void seedPrimaryAdministrator() {

        owner.update("""
                INSERT INTO public.company_user (
                    id,
                    company_id,
                    first_name,
                    last_name,
                    username,
                    email,
                    identity_issuer,
                    subject_ref,
                    mfa_status,
                    status,
                    activated_at,
                    created_by,
                    created_at,
                    updated_at
                )
                VALUES (
                    ?,
                    ?,
                    'Test',
                    'Administrator',
                    ?,
                    'admin@example.test',
                    ?,
                    ?,
                    'ENROLLED',
                    'ACTIVE',
                    now(),
                    'test',
                    now(),
                    now()
                )
                """,

                adminId,
                companyId,
                "admin-" + adminId,
                issuer,
                subject
        );

        // Reuse the protected COMPANY_ADMIN role
        // installed by the existing V2 migration.
        int inserted = owner.update("""
                INSERT INTO public.user_role (
                    id,
                    company_id,
                    user_id,
                    role_id,
                    binding_kind,
                    appointment_ref,
                    status,
                    created_by,
                    created_at,
                    updated_at
                )
                SELECT
                    ?,
                    ?,
                    ?,
                    r.id,
                    'PRIMARY',
                    'test-appointment',
                    'CURRENT',
                    'test',
                    now(),
                    now()
                FROM public.role r
                WHERE r.role_code = 'COMPANY_ADMIN'
                  AND r.role_kind = 'PRIMARY'
                """,

                bindingId,
                companyId,
                adminId
        );

        assertEquals(
                1,
                inserted,
                "Protected primary role must exist"
        );
    }

    /**
     * Creates an ordinary unbound invited member.
     *
     * No identity, role or access grant is assigned.
     */
    private void seedInvitedMember(
            UUID tenantId,
            UUID targetId) {

        owner.update("""
                INSERT INTO public.company_user (
                    id,
                    company_id,
                    first_name,
                    last_name,
                    username,
                    email,
                    mfa_status,
                    status,
                    created_by,
                    created_at,
                    updated_at
                )
                VALUES (
                    ?,
                    ?,
                    'Emma',
                    'Wilson',
                    ?,
                    ?,
                    'PENDING',
                    'INVITED',
                    'test',
                    now(),
                    now()
                )
                """,

                targetId,
                tenantId,
                "member-" + targetId,
                EMAIL
        );
    }

    /**
     * Establishes a synthetic authenticated JWT identity.
     *
     * The production database authority must still resolve
     * this identity to the active protected administrator.
     *
     * This is not a real signed Keycloak access token.
     */
    private void authenticateAdministrator() {

        Jwt jwt = Jwt.withTokenValue(
                        "invitation-integration-test-token"
                )

                .header("alg", "RS256")

                .issuer(issuer)

                .subject(subject)

                .build();

        var securityContext =
                SecurityContextHolder.createEmptyContext();

        securityContext.setAuthentication(
                new JwtAuthenticationToken(
                        jwt,
                        List.of()
                )
        );

        SecurityContextHolder.setContext(
                securityContext
        );
    }

    // ==================================================
    // Integration tests
    // ==================================================

    @Test
    void issuanceCommitsDigestAuditReceiptAndDelivery() {

        UUID correlationId = UUID.randomUUID();

        Invitation.Metadata result = service.issue(
                memberId,
                null,
                UUID.randomUUID().toString(),
                currentTags(),
                correlationId
        );

        assertEquals(
                InvitationStatus.ISSUED,
                result.status()
        );

        Map<String, Object> row =
                invitationRow(result.id());

        assertEquals(
                "ISSUED",
                row.get("status")
        );

        // The synchronous post-commit delivery callback
        // should have recorded confirmed acceptance.
        assertEquals(
                "SENT",
                row.get("delivery_state")
        );

        assertEquals(
                companyId,
                row.get("company_id")
        );

        assertEquals(
                memberId,
                row.get("user_id")
        );

        assertEquals(
                adminId.toString(),
                row.get("created_by")
        );

        assertNull(row.get("used_at"));

        byte[] digest =
                (byte[]) row.get("token_digest");

        assertEquals(32, digest.length);

        Instant createdAt =
                ((Timestamp) row.get("created_at"))
                        .toInstant();

        Instant expiresAt =
                ((Timestamp) row.get("expires_at"))
                        .toInstant();

        // Exactly 24 hours from issuance, not delivery.
        assertEquals(
                Duration.ofHours(24),
                Duration.between(createdAt, expiresAt)
        );

        // Initial insertion uses version 1.
        // Confirmed delivery is a Hibernate-managed update.
        assertEquals(
                2L,
                row.get("version")
        );

        assertEquals(
                1,
                auditCount(result.id())
        );

        assertEquals(
                1,
                receiptCount(result.id())
        );

        Map<String, Object> auditRow =
                owner.queryForMap("""
                        SELECT
                            actor_ref,
                            action,
                            outcome,
                            correlation_id,
                            after_state ->> 'member' AS member,
                            after_state ->> 'delivery' AS delivery
                        FROM public.audit_log
                        WHERE bank_id = ?
                          AND company_id = ?
                          AND target_ref = ?
                          AND target_type = 'INVITATION'
                        """,

                        bankId,
                        companyId,
                        result.id().toString()
                );

        assertEquals(
                adminId.toString(),
                auditRow.get("actor_ref")
        );

        assertEquals(
                "INVITATION_ISSUED",
                auditRow.get("action")
        );

        assertEquals(
                "SUCCESS",
                auditRow.get("outcome")
        );

        assertEquals(
                correlationId,
                auditRow.get("correlation_id")
        );

        assertEquals(
                memberId.toString(),
                auditRow.get("member")
        );

        // Issuance audit records the initial delivery intent,
        // not a future external provider outcome.
        assertEquals(
                "PENDING",
                auditRow.get("delivery")
        );

        assertMemberUnchanged();

        verify(provider, times(1)).deliver(
                eq(companyId),
                eq(memberId),
                eq(result.id()),
                eq(EMAIL),
                anyString(),
                eq(expiresAt)
        );
    }

    @Test
    void sameKeyReplaysWithoutDuplicateInvitationOrDelivery() {

        String key = UUID.randomUUID().toString();

        Invitation.Metadata first = service.issue(
                memberId,
                null,
                key,
                currentTags(),
                UUID.randomUUID()
        );

        Invitation.Metadata replay = service.issue(
                memberId,
                null,
                key,

                // Replay performs no fresh mutation.
                List.of(),

                UUID.randomUUID()
        );

        assertEquals(
                first.id(),
                replay.id()
        );

        // Replay must retrieve current persisted metadata,
        // which now contains the confirmed delivery state.
        assertEquals(
                InvitationDeliveryState.SENT,
                replay.deliveryState()
        );

        assertEquals(
                first.expiresAt(),
                replay.expiresAt()
        );

        assertEquals(1, invitationCount());

        assertEquals(1, auditCount(first.id()));

        assertEquals(1, receiptCount(first.id()));

        verify(provider, times(1)).deliver(
                any(),
                any(),
                any(),
                anyString(),
                anyString(),
                any()
        );

        assertMemberUnchanged();
    }

    @Test
    void replacementRevokesPreviousIssueAndPreservesHistory() {

        Invitation.Metadata first = issue(null);

        Map<String, Object> original =
                invitationRow(first.id());

        Invitation.Metadata replacement =
                issue(first.id());

        assertNotEquals(
                first.id(),
                replacement.id()
        );

        Map<String, Object> previousRow =
                invitationRow(first.id());

        Map<String, Object> replacementRow =
                invitationRow(replacement.id());

        assertEquals(
                "REVOKED",
                previousRow.get("status")
        );

        // Historical provider outcome must be preserved.
        assertEquals(
                "SENT",
                previousRow.get("delivery_state")
        );

        assertEquals(
                original.get("expires_at"),
                previousRow.get("expires_at")
        );

        assertArrayEquals(
                (byte[]) original.get("token_digest"),
                (byte[]) previousRow.get("token_digest")
        );

        assertEquals(
                3L,
                previousRow.get("version")
        );

        assertEquals(
                "ISSUED",
                replacementRow.get("status")
        );

        assertEquals(
                "SENT",
                replacementRow.get("delivery_state")
        );

        assertFalse(
                MessageDigest.isEqual(
                        (byte[]) previousRow.get("token_digest"),
                        (byte[]) replacementRow.get("token_digest")
                )
        );

        assertEquals(2, invitationCount());

        Integer issuedCount = owner.queryForObject("""
                SELECT count(*)
                FROM public.invitation
                WHERE company_id = ?
                  AND user_id = ?
                  AND status = 'ISSUED'
                """,

                Integer.class,
                companyId,
                memberId
        );

        // Only one current ISSUED invitation may exist.
        assertEquals(1, issuedCount);

        String predecessor = owner.queryForObject("""
                SELECT before_state ->> 'previousIssue'
                FROM public.audit_log
                WHERE bank_id = ?
                  AND company_id = ?
                  AND target_ref = ?
                  AND action = 'INVITATION_REPLACED'
                """,

                String.class,
                bankId,
                companyId,
                replacement.id().toString()
        );

        assertEquals(
                first.id().toString(),
                predecessor
        );

        assertEquals(1, auditCount(first.id()));

        assertEquals(1, auditCount(replacement.id()));

        assertEquals(1, receiptCount(first.id()));

        assertEquals(1, receiptCount(replacement.id()));

        assertMemberUnchanged();

        verify(provider, times(2)).deliver(
                any(),
                any(),
                any(),
                anyString(),
                anyString(),
                any()
        );
    }

    @Test
    void uncertainProviderOutcomePreservesPendingState() {

        // Use doReturn to replace the default Mockito Answer
        // without accidentally executing that Answer.
        doReturn(
                InvitationDeliveryOutcome.UNKNOWN
        ).when(provider).deliver(
                any(),
                any(),
                any(),
                anyString(),
                anyString(),
                any()
        );

        Invitation.Metadata result = issue(null);

        Map<String, Object> row =
                invitationRow(result.id());

        assertEquals(
                "ISSUED",
                row.get("status")
        );

        assertEquals(
                "PENDING",
                row.get("delivery_state")
        );

        // Unknown delivery must not update the entity
        // or cause an unnecessary version increment.
        assertEquals(
                1L,
                row.get("version")
        );

        assertEquals(1, auditCount(result.id()));

        assertEquals(1, receiptCount(result.id()));

        verify(provider, times(1)).deliver(
                any(),
                any(),
                any(),
                anyString(),
                anyString(),
                any()
        );

        assertMemberUnchanged();
    }

    @Test
    void confirmedRejectionRecordsFailedDelivery() {

        doReturn(
                InvitationDeliveryOutcome.REJECTED
        ).when(provider).deliver(
                any(),
                any(),
                any(),
                anyString(),
                anyString(),
                any()
        );

        Invitation.Metadata result = issue(null);

        Map<String, Object> row =
                invitationRow(result.id());

        // A provider rejection is not a rollback of the
        // already committed invitation issuance.
        assertEquals(
                "ISSUED",
                row.get("status")
        );

        assertEquals(
                "FAILED",
                row.get("delivery_state")
        );

        assertEquals(
                2L,
                row.get("version")
        );

        assertEquals(1, auditCount(result.id()));

        assertEquals(1, receiptCount(result.id()));

        assertMemberUnchanged();
    }

    @Test
    void sessionRejectionRollsBackReplacementAuditAndReceipt() {

        Invitation.Metadata original = issue(null);

        Map<String, Object> originalRow =
                invitationRow(original.id());

        UUID failedCorrelation =
                UUID.randomUUID();

        // Reject session activity after the command has
        // attempted invitation, audit and receipt writes.
        doThrow(
                new AccessDeniedException(
                        "Simulated revoked session"
                )
        ).when(sessionActivity)
                .recordCreationActivity();

        assertThrows(
                AccessDeniedException.class,

                () -> service.issue(
                        memberId,
                        original.id(),
                        UUID.randomUUID().toString(),
                        currentTags(),
                        failedCorrelation
                )
        );

        Map<String, Object> afterRollback =
                invitationRow(original.id());

        // The original invitation must remain usable
        // because its replacement did not commit.
        assertEquals(
                "ISSUED",
                afterRollback.get("status")
        );

        assertEquals(
                originalRow.get("version"),
                afterRollback.get("version")
        );

        assertEquals(
                originalRow.get("expires_at"),
                afterRollback.get("expires_at")
        );

        assertEquals(1, invitationCount());

        Integer failedAuditCount =
                owner.queryForObject("""
                        SELECT count(*)
                        FROM public.audit_log
                        WHERE bank_id = ?
                          AND company_id = ?
                          AND correlation_id = ?
                        """,

                        Integer.class,
                        bankId,
                        companyId,
                        failedCorrelation
                );

        assertEquals(0, failedAuditCount);

        Integer totalReceipts =
                owner.queryForObject("""
                        SELECT count(*)
                        FROM public.command_receipt
                        WHERE bank_id = ?
                          AND company_id = ?
                          AND route = ?
                        """,

                        Integer.class,
                        bankId,
                        companyId,
                        INVITATION_ROUTE
                );

        // Only the original successful receipt survives.
        assertEquals(1, totalReceipts);

        // No delivery callback for the rolled-back issue.
        verify(provider, times(1)).deliver(
                any(),
                any(),
                any(),
                anyString(),
                anyString(),
                any()
        );

        assertMemberUnchanged();
    }

    @Test
    void foreignCompanyMemberCannotReceiveInvitation() {

        UUID foreignMember = UUID.randomUUID();

        seedInvitedMember(
                foreignCompanyId,
                foreignMember
        );

        MemberCommandException failure =
                assertThrows(
                        MemberCommandException.class,

                        () -> service.issue(
                                foreignMember,
                                null,
                                UUID.randomUUID().toString(),

                                List.of(
                                        ProfilePatch.tag(
                                                foreignMember,
                                                1L
                                        )
                                ),

                                UUID.randomUUID()
                        )
                );

        assertEquals(
                404,
                failure.getStatus()
        );

        Integer count = owner.queryForObject("""
                SELECT count(*)
                FROM public.invitation
                WHERE company_id = ?
                  AND user_id = ?
                """,

                Integer.class,
                foreignCompanyId,
                foreignMember
        );

        assertEquals(0, count);

        verifyNoInteractions(
                provider,
                sessionActivity
        );
    }
    @Test
    void auditInsertionFailureRollsBackReplacement() {

        verifyPersistenceFailureRollback(
                "audit_log"
        );
    }
    @Test
    void receiptInsertionFailureRollsBackReplacement() {

        verifyPersistenceFailureRollback(
                "command_receipt"
        );
    }
    @Test
    void expiredReceiptRejectsReuseWithoutDuplicateWrites() {

        String key = UUID.randomUUID().toString();

        Invitation.Metadata original = service.issue(
                memberId,
                null,
                key,
                currentTags(),
                UUID.randomUUID()
        );

        // Use the migration owner only to simulate an
        // expired receipt in the isolated test database.
        int updated = owner.update("""
            UPDATE public.command_receipt
            SET created_at =
                clock_timestamp() - INTERVAL '25 hours'
            WHERE bank_id = ?
              AND company_id = ?
              AND route = ?
              AND result_ref = ?
            """,
                bankId,
                companyId,
                INVITATION_ROUTE,
                original.id().toString()
        );

        assertEquals(1, updated);

        // An expired receipt must not authorize a replay
        // or allow another mutation using the same key.
        MemberCommandException failure =
                assertThrows(
                        MemberCommandException.class,

                        () -> service.issue(
                                memberId,
                                null,
                                key,
                                currentTags(),
                                UUID.randomUUID()
                        )
                );

        assertEquals(
                409,
                failure.getStatus()
        );

        assertEquals(
                "STATE_CONFLICT",
                failure.getCode()
        );

        // The expired receipt remains retained.
        assertScopeTotals(1, 1, 1);

        verify(provider, times(1)).deliver(
                any(),
                any(),
                any(),
                anyString(),
                anyString(),
                any()
        );

        assertMemberUnchanged();
    }
    @Test
    void expiredInvitationRequiresExplicitReplacement() {

        Invitation.Metadata original = issue(null);

        // Simulate an invitation issued more than
        // 24 hours ago without waiting in real time.
        //
        // Move both timestamps together to preserve
        // the existing 24-hour database constraint.
        int updated = owner.update("""
            UPDATE public.invitation
            SET created_at =
                    created_at - INTERVAL '25 hours',
                expires_at =
                    expires_at - INTERVAL '25 hours'
            WHERE company_id = ?
              AND user_id = ?
              AND id = ?
            """,
                companyId,
                memberId,
                original.id()
        );

        assertEquals(1, updated);

        Map<String, Object> expired =
                invitationRow(original.id());

        Instant expiredAt =
                ((Timestamp) expired.get("expires_at"))
                        .toInstant();

        assertTrue(
                expiredAt.isBefore(Instant.now())
        );

        // Expiration is derived from the timestamp.
        // It does not automatically change ISSUED status.
        assertEquals(
                "ISSUED",
                expired.get("status")
        );

        // A fresh key without a predecessor must not
        // silently replace the expired invitation.
        MemberCommandException conflict =
                assertThrows(
                        MemberCommandException.class,

                        () -> issue(null)
                );

        assertEquals(409, conflict.getStatus());

        assertScopeTotals(1, 1, 1);

        // Explicitly replace the expired invitation.
        Invitation.Metadata replacement =
                issue(original.id());

        assertNotEquals(
                original.id(),
                replacement.id()
        );

        Map<String, Object> historical =
                invitationRow(original.id());

        assertEquals(
                "REVOKED",
                historical.get("status")
        );

        assertEquals(
                expired.get("expires_at"),
                historical.get("expires_at")
        );

        Map<String, Object> replacementRow =
                invitationRow(replacement.id());

        assertEquals(
                "ISSUED",
                replacementRow.get("status")
        );

        assertEquals(
                "SENT",
                replacementRow.get("delivery_state")
        );

        Instant newCreatedAt =
                ((Timestamp) replacementRow.get("created_at"))
                        .toInstant();

        Instant newExpiresAt =
                ((Timestamp) replacementRow.get("expires_at"))
                        .toInstant();

        assertEquals(
                Duration.ofHours(24),
                Duration.between(
                        newCreatedAt,
                        newExpiresAt
                )
        );

        assertScopeTotals(2, 2, 2);

        verify(provider, times(2)).deliver(
                any(),
                any(),
                any(),
                anyString(),
                anyString(),
                any()
        );

        assertMemberUnchanged();
    }
    @Test
    void staleMemberVersionRejectsInvitationIssuance() {

        // Simulate a previously committed member update.
        int updated = owner.update("""
            UPDATE public.company_user
            SET version = version + 1
            WHERE company_id = ?
              AND id = ?
            """,
                companyId,
                memberId
        );

        assertEquals(1, updated);

        // The client still holds the previous version.
        List<String> staleTags = List.of(
                ProfilePatch.tag(memberId, 1L)
        );

        MemberCommandException failure =
                assertThrows(
                        MemberCommandException.class,

                        () -> service.issue(
                                memberId,
                                null,
                                UUID.randomUUID().toString(),
                                staleTags,
                                UUID.randomUUID()
                        )
                );

        assertEquals(
                412,
                failure.getStatus()
        );

        assertEquals(
                "PRECONDITION_FAILED",
                failure.getCode()
        );

        // Stale commands must not generate any
        // invitation, audit or receipt.
        assertScopeTotals(0, 0, 0);

        verifyNoInteractions(
                provider,
                sessionActivity
        );

        Long currentVersion = owner.queryForObject("""
            SELECT version
            FROM public.company_user
            WHERE company_id = ?
              AND id = ?
            """,
                Long.class,
                companyId,
                memberId
        );

        assertEquals(2L, currentVersion);
    }
    @Test
    void missingIfMatchRejectsFreshInvitationIssuance() {

        MemberCommandException failure =
                assertThrows(
                        MemberCommandException.class,

                        () -> service.issue(
                                memberId,
                                null,
                                UUID.randomUUID().toString(),

                                // No If-Match supplied.
                                List.of(),

                                UUID.randomUUID()
                        )
                );

        assertEquals(
                428,
                failure.getStatus()
        );

        assertEquals(
                "PRECONDITION_REQUIRED",
                failure.getCode()
        );

        assertScopeTotals(0, 0, 0);

        verifyNoInteractions(
                provider,
                sessionActivity
        );

        assertMemberUnchanged();
    }
    @Test
    void sameKeyCannotBeReusedForReplacement() {

        String key = UUID.randomUUID().toString();

        Invitation.Metadata original = service.issue(
                memberId,
                null,
                key,
                currentTags(),
                UUID.randomUUID()
        );

        // Attempt to use the initial issuance key for
        // an intentional replacement.
        //
        // The previous invitation reference changes
        // the canonical command fingerprint.
        MemberCommandException failure =
                assertThrows(
                        MemberCommandException.class,

                        () -> service.issue(
                                memberId,
                                original.id(),
                                key,
                                currentTags(),
                                UUID.randomUUID()
                        )
                );

        assertEquals(
                409,
                failure.getStatus()
        );

        assertEquals(
                "STATE_CONFLICT",
                failure.getCode()
        );

        Map<String, Object> originalRow =
                invitationRow(original.id());

        assertEquals(
                "ISSUED",
                originalRow.get("status")
        );

        assertEquals(
                2L,
                originalRow.get("version")
        );

        assertScopeTotals(1, 1, 1);

        verify(provider, times(1)).deliver(
                any(),
                any(),
                any(),
                anyString(),
                anyString(),
                any()
        );

        assertMemberUnchanged();
    }
    @Test
    void databaseRejectsMultipleIssuedInvitationsForMember() {

        Invitation.Metadata original = issue(null);

        // Bypass application-level invitation validation
        // to test the existing partial unique index.
        DataIntegrityViolationException failure =
                assertThrows(
                        DataIntegrityViolationException.class,

                        () -> insertTestInvitation(
                                companyId,
                                memberId,
                                randomDigest()
                        )
                );

        assertSqlConstraint(
                failure,
                "23505",
                "uq_invitation_one_issued"
        );

        assertScopeTotals(1, 1, 1);

        assertEquals(
                "ISSUED",
                invitationRow(original.id()).get("status")
        );
    }
    @Test
    void databaseRejectsCrossCompanyInvitationOwnership() {

        // memberId belongs to companyId, not foreignCompanyId.
        //
        // Although both companies exist, their ownership
        // relationship must not be interchangeable.
        DataIntegrityViolationException failure =
                assertThrows(
                        DataIntegrityViolationException.class,

                        () -> insertTestInvitation(
                                foreignCompanyId,
                                memberId,
                                randomDigest()
                        )
                );

        assertSqlConstraint(
                failure,
                "23503",
                "fk_invitation_user"
        );

        assertScopeTotals(0, 0, 0);

        Integer foreignCount = owner.queryForObject("""
            SELECT count(*)
            FROM public.invitation
            WHERE company_id = ?
              AND user_id = ?
            """,
                Integer.class,
                foreignCompanyId,
                memberId
        );

        assertEquals(0, foreignCount);

        verifyNoInteractions(provider);
    }
    @Test
    void databaseRejectsInvalidInvitationDigestLength() {

        // An invalid SHA-256 digest must be rejected
        // independently of application validation.
        byte[] invalidDigest = new byte[31];

        DataIntegrityViolationException failure =
                assertThrows(
                        DataIntegrityViolationException.class,

                        () -> insertTestInvitation(
                                companyId,
                                memberId,
                                invalidDigest
                        )
                );

        assertSqlConstraint(
                failure,
                "23514",
                "ck_invitation_digest"
        );

        assertScopeTotals(0, 0, 0);

        verifyNoInteractions(provider);

        assertMemberUnchanged();
    }
    @Test
    void concurrentIssuanceWithSameKeyCreatesOnlyOneInvitation()
            throws Exception {

        String key = UUID.randomUUID().toString();

        // Both requests represent the same logical command.
        List<ConcurrentResult> results =
                raceInvitationCommands(
                        null,
                        key,
                        key
                );

        // Both requests must succeed.
        Invitation.Metadata first =
                requireSuccess(results.get(0));

        Invitation.Metadata second =
                requireSuccess(results.get(1));

        // The second request must replay the first
        // committed command instead of generating a new issue.
        assertEquals(
                first.id(),
                second.id()
        );

        assertEquals(
                first.expiresAt(),
                second.expiresAt()
        );

        // Exactly one committed invitation, audit and receipt.
        assertScopeTotals(1, 1, 1);

        assertCurrentInvitation(first.id());

        assertEquals(
                2L,
                invitationRow(first.id()).get("version")
        );

        // Only one request may initiate external delivery.
        verify(provider, times(1)).deliver(
                any(),
                any(),
                any(),
                anyString(),
                anyString(),
                any()
        );

        assertMemberUnchanged();
    }
    @Test
    void concurrentReplacementAllowsOnlyOneSuccessor()
            throws Exception {

        // Establish an original committed invitation.
        Invitation.Metadata original = issue(null);

        Map<String, Object> originalBefore =
                invitationRow(original.id());

        String firstKey = UUID.randomUUID().toString();

        String secondKey = UUID.randomUUID().toString();

        // Both commands attempt to replace the same
        // original invitation with independent keys.
        List<ConcurrentResult> results =
                raceInvitationCommands(
                        original.id(),
                        firstKey,
                        secondKey
                );

        Invitation.Metadata winner =
                requireOneWinnerAndOneConflict(results);

        assertNotEquals(
                original.id(),
                winner.id()
        );

        Map<String, Object> originalAfter =
                invitationRow(original.id());

        // The original invitation must be revoked exactly once.
        assertEquals(
                "REVOKED",
                originalAfter.get("status")
        );

        assertEquals(
                "SENT",
                originalAfter.get("delivery_state")
        );

        assertEquals(
                3L,
                originalAfter.get("version")
        );

        // Historical validity and digest must remain unchanged.
        assertEquals(
                originalBefore.get("expires_at"),
                originalAfter.get("expires_at")
        );

        assertArrayEquals(
                (byte[]) originalBefore.get("token_digest"),
                (byte[]) originalAfter.get("token_digest")
        );

        // Original issue plus exactly one replacement.
        assertScopeTotals(2, 2, 2);

        assertCurrentInvitation(winner.id());

        assertEquals(
                2L,
                invitationRow(winner.id()).get("version")
        );

        // Verify that the replacement audit identifies
        // the actual predecessor.
        String predecessor = owner.queryForObject("""
            SELECT before_state ->> 'previousIssue'
            FROM public.audit_log
            WHERE bank_id = ?
              AND company_id = ?
              AND target_ref = ?
              AND action = 'INVITATION_REPLACED'
            """,
                String.class,
                bankId,
                companyId,
                winner.id().toString()
        );

        assertEquals(
                original.id().toString(),
                predecessor
        );

        // One original delivery and one replacement delivery.
        verify(provider, times(2)).deliver(
                any(),
                any(),
                any(),
                anyString(),
                anyString(),
                any()
        );

        assertMemberUnchanged();
    }
    @Test
    void concurrentReplacementWithSameKeyReplaysSingleSuccessor()
            throws Exception {

        Invitation.Metadata original = issue(null);

        String replacementKey =
                UUID.randomUUID().toString();

        // Both requests represent the same intentional replacement.
        List<ConcurrentResult> results =
                raceInvitationCommands(
                        original.id(),
                        replacementKey,
                        replacementKey
                );

        Invitation.Metadata first =
                requireSuccess(results.get(0));

        Invitation.Metadata second =
                requireSuccess(results.get(1));

        // Both requests must return the same replacement reference.
        assertEquals(
                first.id(),
                second.id()
        );

        assertNotEquals(
                original.id(),
                first.id()
        );

        assertEquals(
                first.expiresAt(),
                second.expiresAt()
        );

        assertEquals(
                "REVOKED",
                invitationRow(original.id()).get("status")
        );

        // Replay must not revoke the original issue again.
        assertEquals(
                3L,
                invitationRow(original.id()).get("version")
        );

        assertScopeTotals(2, 2, 2);

        assertCurrentInvitation(first.id());

        assertEquals(
                2L,
                invitationRow(first.id()).get("version")
        );

        // No duplicate replacement delivery.
        verify(provider, times(2)).deliver(
                any(),
                any(),
                any(),
                anyString(),
                anyString(),
                any()
        );

        assertMemberUnchanged();
    }
    @Test
    void concurrentIssuanceWithDifferentKeysAllowsOnlyOneWinner()
            throws Exception {

        String firstKey = UUID.randomUUID().toString();

        String secondKey = UUID.randomUUID().toString();

        // Two independent invitation issuance commands
        // targeting the same invited company member.
        List<ConcurrentResult> results =
                raceInvitationCommands(
                        null,
                        firstKey,
                        secondKey
                );

        // Exactly one command must succeed.
        // The other must receive a 409 state conflict.
        Invitation.Metadata winner =
                requireOneWinnerAndOneConflict(results);

        // The losing transaction must not create another
        // invitation, audit record or command receipt.
        assertScopeTotals(1, 1, 1);

        // Only the winning invitation must remain ISSUED.
        assertCurrentInvitation(winner.id());

        // Version 1: initial issuance.
        // Version 2: confirmed delivery outcome.
        assertEquals(
                2L,
                invitationRow(winner.id()).get("version")
        );

        // Prevent duplicate external email submissions.
        verify(provider, times(1)).deliver(
                any(),
                any(),
                any(),
                anyString(),
                anyString(),
                any()
        );

        // Invitation issuance must not modify membership
        // status, identity binding, version or epoch.
        assertMemberUnchanged();
    }

    @Test
    void replacementDuringInFlightDeliveryPreservesRevocation()
            throws Exception {

        // Communicates the original invitation ID after its
        // transaction commits and external delivery begins.
        var deliveryStarted = new CompletableFuture<UUID>();

        // Prevent the original provider call from completing
        // until the replacement transaction has finished.
        var releaseOriginalDelivery = new CountDownLatch(1);

        String originalKey = UUID.randomUUID().toString();

        String replacementKey = UUID.randomUUID().toString();

        // Replace the default provider Answer with controlled
        // behavior for this specific concurrency scenario.
        doAnswer(call -> {

            UUID deliveredCompany = call.getArgument(0);

            UUID deliveredMember = call.getArgument(1);

            UUID deliveredInvitation = call.getArgument(2);

            String recipient = call.getArgument(3);

            // External network operations must not hold an
            // active database transaction.
            assertFalse(
                    TransactionSynchronizationManager
                            .isActualTransactionActive()
            );

            assertEquals(companyId, deliveredCompany);

            assertEquals(memberId, deliveredMember);

            assertEquals(EMAIL, recipient);

            // Read using an independent database connection.
            // The invitation must already be committed.
            Map<String, Object> committed =
                    invitationRow(deliveredInvitation);

            assertEquals(
                    "ISSUED",
                    committed.get("status")
            );

            assertEquals(
                    "PENDING",
                    committed.get("delivery_state")
            );

            assertEquals(
                    1,
                    auditCount(deliveredInvitation)
            );

            assertEquals(
                    1,
                    receiptCount(deliveredInvitation)
            );

            // Only the first provider invocation is paused.
            // The replacement delivery is allowed to complete.
            if (deliveryStarted.complete(deliveredInvitation)) {

                assertTrue(
                        releaseOriginalDelivery.await(
                                60,
                                TimeUnit.SECONDS
                        ),
                        "Original delivery was not released"
                );
            }

            // Simulate confirmed provider acceptance.
            return InvitationDeliveryOutcome.ACCEPTED;

        }).when(provider).deliver(
                any(),
                any(),
                any(),
                anyString(),
                anyString(),
                any()
        );

        try (var executor = Executors.newFixedThreadPool(2)) {

            try {

                // Thread 1: execute the original issuance through
                // the actual transactional application service.
                Future<ConcurrentResult> originalRequest =
                        executor.submit(
                                () -> executeConcurrentCommand(
                                        null,
                                        originalKey,
                                        new CompletableFuture<>()
                                )
                        );

                // Wait until the original provider call begins.
                // Do not use Thread.sleep() to guess its timing.
                UUID originalId = deliveryStarted.get(
                        15,
                        TimeUnit.SECONDS
                );

                assertFalse(
                        originalRequest.isDone(),
                        "Original delivery must remain in progress"
                );

                Map<String, Object> originalBefore =
                        invitationRow(originalId);

                assertEquals(
                        "ISSUED",
                        originalBefore.get("status")
                );

                assertEquals(
                        "PENDING",
                        originalBefore.get("delivery_state")
                );

                assertEquals(
                        1L,
                        originalBefore.get("version")
                );

                assertScopeTotals(1, 1, 1);

                // Thread 2: intentionally replace the original
                // invitation while its provider call is blocked.
                Future<ConcurrentResult> replacementRequest =
                        executor.submit(
                                () -> executeConcurrentCommand(
                                        originalId,
                                        replacementKey,
                                        new CompletableFuture<>()
                                )
                        );

                // Replacement must complete without waiting
                // for the original external delivery.
                Invitation.Metadata replacement =
                        requireSuccess(
                                replacementRequest.get(
                                        35,
                                        TimeUnit.SECONDS
                                )
                        );

                assertNotEquals(
                        originalId,
                        replacement.id()
                );

                assertFalse(
                        originalRequest.isDone(),
                        "Original delivery must still be blocked"
                );

                Map<String, Object> revokedWhilePending =
                        invitationRow(originalId);

                // Revocation must commit even though the
                // original provider outcome remains unknown.
                assertEquals(
                        "REVOKED",
                        revokedWhilePending.get("status")
                );

                assertEquals(
                        "PENDING",
                        revokedWhilePending.get("delivery_state")
                );

                assertEquals(
                        2L,
                        revokedWhilePending.get("version")
                );

                assertEquals(
                        "SENT",
                        invitationRow(replacement.id())
                                .get("delivery_state")
                );

                assertScopeTotals(2, 2, 2);

                // Allow the original provider to return ACCEPTED.
                // Its delivery transaction now sees a revoked issue.
                releaseOriginalDelivery.countDown();

                Invitation.Metadata original =
                        requireSuccess(
                                originalRequest.get(
                                        15,
                                        TimeUnit.SECONDS
                                )
                        );

                assertEquals(
                        originalId,
                        original.id()
                );

                Map<String, Object> originalAfter =
                        invitationRow(originalId);

                // CRITICAL SECURITY ASSERTION:
                // Late delivery confirmation must never
                // restore a revoked invitation to ISSUED.
                assertEquals(
                        "REVOKED",
                        originalAfter.get("status")
                );

                // Preserve accurate historical delivery evidence.
                assertEquals(
                        "SENT",
                        originalAfter.get("delivery_state")
                );

                // Version 1: original issuance.
                // Version 2: intentional revocation.
                // Version 3: late confirmed delivery.
                assertEquals(
                        3L,
                        originalAfter.get("version")
                );

                // Late delivery must not change credential
                // validity or historical token digest.
                assertEquals(
                        originalBefore.get("expires_at"),
                        originalAfter.get("expires_at")
                );

                assertArrayEquals(
                        (byte[]) originalBefore.get("token_digest"),
                        (byte[]) originalAfter.get("token_digest")
                );

                assertNull(originalAfter.get("used_at"));

                // Only the replacement remains current.
                assertCurrentInvitation(replacement.id());

                assertEquals(
                        2L,
                        invitationRow(replacement.id())
                                .get("version")
                );

                // Exactly two committed business commands.
                assertScopeTotals(2, 2, 2);

                assertEquals(1, auditCount(originalId));

                assertEquals(1, receiptCount(originalId));

                assertEquals(1, auditCount(replacement.id()));

                assertEquals(1, receiptCount(replacement.id()));

                // Verify that each invitation was submitted
                // to the provider exactly once.
                verify(provider, times(1)).deliver(
                        eq(companyId),
                        eq(memberId),
                        eq(originalId),
                        eq(EMAIL),
                        anyString(),
                        any(Instant.class)
                );

                verify(provider, times(1)).deliver(
                        eq(companyId),
                        eq(memberId),
                        eq(replacement.id()),
                        eq(EMAIL),
                        anyString(),
                        any(Instant.class)
                );

                verifyNoMoreInteractions(provider);

                // Invitation replacement and delivery must
                // never activate or modify the member.
                assertMemberUnchanged();

            } finally {

                // Always release the blocked worker, including
                // when an assertion fails. Prevent test hangs
                // and interference with fixture cleanup.
                releaseOriginalDelivery.countDown();
            }
        }
    }

    // ==================================================
    // Shared verification helpers
    // ==================================================

    private Invitation.Metadata issue(
            UUID previousInvitationId) {

        return service.issue(
                memberId,
                previousInvitationId,
                UUID.randomUUID().toString(),
                currentTags(),
                UUID.randomUUID()
        );
    }

    private List<String> currentTags() {

        // Invitation issuance must not modify
        // the company member's resource version.
        return List.of(
                ProfilePatch.tag(memberId, 1L)
        );
    }

    private Map<String, Object> invitationRow(
            UUID invitationId) {

        return owner.queryForMap("""
                SELECT
                    id,
                    company_id,
                    user_id,
                    token_digest,
                    created_at,
                    expires_at,
                    status,
                    delivery_state,
                    used_at,
                    created_by,
                    version
                FROM public.invitation
                WHERE id = ?
                  AND company_id = ?
                """,

                invitationId,
                companyId
        );
    }

    private int invitationCount() {

        return owner.queryForObject("""
                SELECT count(*)
                FROM public.invitation
                WHERE company_id = ?
                  AND user_id = ?
                """,

                Integer.class,
                companyId,
                memberId
        );
    }

    private int auditCount(UUID invitationId) {

        return owner.queryForObject("""
                                        SELECT count(*)
                                        FROM public.audit_log
                                        WHERE bank_id = ?
                                          AND company_id = ?
                                          AND target_type = 'INVITATION'
                                          AND target_ref = ?
                                          AND outcome = 'SUCCESS'
                                        """,

                Integer.class,
                bankId,
                companyId,
                invitationId.toString()
        );
    }

    private int receiptCount(UUID invitationId) {

        return owner.queryForObject("""
                SELECT count(*)
                FROM public.command_receipt
                WHERE bank_id = ?
                  AND company_id = ?
                  AND route = ?
                  AND result_ref = ?
                  AND response_status = 201
                """,

                Integer.class,
                bankId,
                companyId,
                INVITATION_ROUTE,
                invitationId.toString()
        );
    }

    /**
     * Invitation operations must not activate the member
     * or modify membership identity and security generations.
     */
    private void assertMemberUnchanged() {

        Map<String, Object> member =
                owner.queryForMap("""
                        SELECT
                            status,
                            mfa_status,
                            identity_issuer,
                            subject_ref,
                            activated_at,
                            version,
                            epoch
                        FROM public.company_user
                        WHERE id = ?
                          AND company_id = ?
                        """,

                        memberId,
                        companyId
                );

        assertEquals(
                "INVITED",
                member.get("status")
        );

        assertEquals(
                "PENDING",
                member.get("mfa_status")
        );

        assertNull(member.get("identity_issuer"));

        assertNull(member.get("subject_ref"));

        assertNull(member.get("activated_at"));

        assertEquals(1L, member.get("version"));

        assertEquals(1L, member.get("epoch"));

        Integer roles = owner.queryForObject("""
                SELECT count(*)
                FROM public.user_role
                WHERE company_id = ?
                  AND user_id = ?
                """,

                Integer.class,
                companyId,
                memberId
        );

        assertEquals(0, roles);
    }

    private static String requiredEnvironment(
            String name) {

        String value = System.getenv(name);

        assertNotNull(
                value,
                name + " must be configured"
        );

        assertFalse(
                value.isBlank(),
                name + " must not be blank"
        );

        return value;
    }
    /**
     * Deliberately causes a real PostgreSQL insertion failure
     * in either the audit or command receipt table.
     *
     * The failed replacement must preserve the original
     * committed invitation and all its historical evidence.
     */
    private void verifyPersistenceFailureRollback(
            String table) {

        // Allow only explicitly supported test tables.
        // Never construct SQL identifiers from client input.
        assertTrue(
                List.of(
                        "audit_log",
                        "command_receipt"
                ).contains(table)
        );

        // Additional protection before executing test-only DDL.
        assertEquals(
                "jdbc:postgresql://127.0.0.1:5434/d22_users_test",
                requiredEnvironment("D22_TEST_DB_URL")
        );

        assertEquals(
                "d22_users_test",
                owner.queryForObject(
                        "SELECT current_database()",
                        String.class
                )
        );

        // Create the original successful invitation.
        Invitation.Metadata original = issue(null);

        Map<String, Object> before =
                invitationRow(original.id());

        String constraintName =
                "d24_failure_"
                        + UUID.randomUUID()
                        .toString()
                        .replace("-", "");

        try {

            // Reject new records belonging only to this
            // test's synthetic bank.
            //
            // NOT VALID preserves existing records while
            // enforcing the constraint on new inserts.
            owner.execute("""
                ALTER TABLE public.%s
                ADD CONSTRAINT %s
                CHECK (bank_id <> '%s'::uuid)
                NOT VALID
                """.formatted(
                    table,
                    constraintName,
                    bankId
            ));

            // The real application must encounter a
            // PostgreSQL constraint violation.
            DataIntegrityViolationException failure =
                    assertThrows(
                            DataIntegrityViolationException.class,

                            () -> issue(original.id())
                    );

            // Verify that our deliberate constraint caused
            // the failure, not an unrelated database problem.
            assertSqlConstraint(
                    failure,
                    "23514",
                    constraintName
            );

            Map<String, Object> after =
                    invitationRow(original.id());

            // The previous invitation revocation must
            // have been rolled back.
            assertEquals(
                    "ISSUED",
                    after.get("status")
            );

            assertEquals(
                    before.get("delivery_state"),
                    after.get("delivery_state")
            );

            assertEquals(
                    before.get("version"),
                    after.get("version")
            );

            assertEquals(
                    before.get("created_at"),
                    after.get("created_at")
            );

            assertEquals(
                    before.get("expires_at"),
                    after.get("expires_at")
            );

            assertArrayEquals(
                    (byte[]) before.get("token_digest"),
                    (byte[]) after.get("token_digest")
            );

            // No replacement invitation, additional success
            // audit or additional receipt may survive.
            assertScopeTotals(1, 1, 1);

            // Only the original successful invitation
            // should have reached the delivery provider.
            verify(provider, times(1)).deliver(
                    any(),
                    any(),
                    any(),
                    anyString(),
                    anyString(),
                    any()
            );

            assertMemberUnchanged();

        } finally {

            // Always remove the temporary test constraint,
            // including when an assertion fails.
            owner.execute("""
                ALTER TABLE public.%s
                DROP CONSTRAINT IF EXISTS %s
                """.formatted(
                    table,
                    constraintName
            ));
        }
    }
    /**
     * Verifies the exact PostgreSQL constraint violation.
     *
     * Prevents a test from passing because of an unrelated
     * connection, permission or SQL execution problem.
     */
    private void assertSqlConstraint(
            DataIntegrityViolationException failure,
            String expectedSqlState,
            String constraintName) {

        SQLException sqlFailure = assertInstanceOf(
                SQLException.class,
                failure.getMostSpecificCause()
        );

        assertEquals(
                expectedSqlState,
                sqlFailure.getSQLState()
        );

        assertTrue(
                sqlFailure.getMessage()
                        .contains(constraintName),

                "Expected PostgreSQL constraint violation"
        );
    }

    /**
     * Inserts a synthetic invitation directly using the
     * application's restricted runtime database connection.
     *
     * Used exclusively to verify database integrity constraints.
     */
    private void insertTestInvitation(
            UUID tenantId,
            UUID targetId,
            byte[] digest) {

        JdbcTemplate runtime =
                context.getBean(JdbcTemplate.class);

        // Ensure the test is not accidentally using
        // migration-owner privileges for the application insert.
        assertEquals(
                "banking_app",
                runtime.queryForObject(
                        "SELECT current_user",
                        String.class
                )
        );

        Instant now = Instant.now()
                .truncatedTo(ChronoUnit.MICROS);

        runtime.update("""
            INSERT INTO public.invitation (
                id,
                company_id,
                user_id,
                token_digest,
                expires_at,
                status,
                delivery_state,
                created_by,
                created_at
            )
            VALUES (
                ?, ?, ?, ?, ?,
                'ISSUED',
                'PENDING',
                ?, ?
            )
            """,

                UUID.randomUUID(),
                tenantId,
                targetId,
                digest,

                Timestamp.from(
                        now.plus(Duration.ofHours(24))
                ),

                adminId.toString(),

                Timestamp.from(now)
        );
    }

    /**
     * Generates an independent synthetic digest for
     * database constraint testing.
     */
    private byte[] randomDigest() {

        byte[] digest = new byte[32];

        new SecureRandom().nextBytes(digest);

        return digest;
    }

    /**
     * Verifies committed invitation, audit and receipt counts.
     *
     * All queries remain restricted to the current test's
     * synthetic tenant and operation.
     */
    private void assertScopeTotals(
            int expectedInvitations,
            int expectedAudits,
            int expectedReceipts) {

        assertEquals(
                expectedInvitations,
                invitationCount()
        );

        Integer audits = owner.queryForObject("""
            SELECT count(*)
            FROM public.audit_log
            WHERE bank_id = ?
              AND company_id = ?
              AND target_type = 'INVITATION'
              AND outcome = 'SUCCESS'
            """,
                Integer.class,
                bankId,
                companyId
        );

        assertEquals(
                expectedAudits,
                audits
        );

        Integer receipts = owner.queryForObject("""
            SELECT count(*)
            FROM public.command_receipt
            WHERE bank_id = ?
              AND company_id = ?
              AND route = ?
            """,
                Integer.class,
                bankId,
                companyId,
                INVITATION_ROUTE
        );

        assertEquals(
                expectedReceipts,
                receipts
        );
    }
    /**
     * Represents either a successful invitation command
     * or a controlled business rejection.
     *
     * Unexpected infrastructure exceptions must propagate
     * and fail the integration test.
     */
    private record ConcurrentResult(
            Invitation.Metadata metadata,
            MemberCommandException failure
    ) {
    }
    /**
     * Executes two actual invitation commands using independent
     * authenticated worker threads and PostgreSQL transactions.
     *
     * An independent owner connection temporarily locks the
     * administrator row so both workers encounter real contention.
     *
     * PostgreSQL confirms the lock waiting before the gate
     * is released.
     */
    private List<ConcurrentResult> raceInvitationCommands(
            UUID previousInvitationId,
            String firstKey,
            String secondKey)
            throws Exception {

        // Communicate the database connection identifiers
        // from the workers to the coordinating test thread.
        var firstPid = new CompletableFuture<Integer>();

        var secondPid = new CompletableFuture<Integer>();

        try (var executor = Executors.newFixedThreadPool(2)) {

            Future<ConcurrentResult> first;

            Future<ConcurrentResult> second;

            // Independent migration-owner connection used
            // only to coordinate deterministic test contention.
            try (var gate =
                         owner.getDataSource().getConnection()) {

                gate.setAutoCommit(false);

                try {

                    int gatePid;

                    try (var statement = gate.createStatement();

                         var rows = statement.executeQuery(
                                 "SELECT pg_backend_pid()"
                         )) {

                        assertTrue(rows.next());

                        gatePid = rows.getInt(1);
                    }

                    // Temporarily lock the actual administrator
                    // row used by production authorization.
                    try (var statement =
                                 gate.prepareStatement("""
                                     SELECT id
                                     FROM public.company_user
                                     WHERE company_id = ?
                                       AND id = ?
                                     FOR UPDATE
                                     """)) {

                        statement.setQueryTimeout(5);

                        statement.setObject(1, companyId);

                        statement.setObject(2, adminId);

                        try (var rows = statement.executeQuery()) {

                            assertTrue(
                                    rows.next(),
                                    "Administrator fixture must exist"
                            );
                        }
                    }

                    // Start both actual transactional commands.
                    first = executor.submit(
                            () -> executeConcurrentCommand(
                                    previousInvitationId,
                                    firstKey,
                                    firstPid
                            )
                    );

                    second = executor.submit(
                            () -> executeConcurrentCommand(
                                    previousInvitationId,
                                    secondKey,
                                    secondPid
                            )
                    );

                    // Ensure both workers started independent
                    // database transactions.
                    int firstBackend = firstPid.get(
                            10,
                            TimeUnit.SECONDS
                    );

                    int secondBackend = secondPid.get(
                            10,
                            TimeUnit.SECONDS
                    );

                    assertNotEquals(
                            firstBackend,
                            secondBackend
                    );

                    // Confirm real PostgreSQL lock contention.
                    // Neither request may complete while
                    // the administrator lock is held.
                    awaitConcurrentBlocking(
                            gatePid,
                            firstBackend,
                            secondBackend
                    );

                    assertFalse(first.isDone());

                    assertFalse(second.isDone());

                } finally {

                    // Always release the coordinating lock.
                    // This connection performs no business mutation.
                    gate.rollback();
                }
            }

            // Both production commands can now proceed.
            //
            // One transaction acquires the administrator lock
            // first. The other revalidates after that commit.
            return List.of(
                    first.get(
                            35,
                            TimeUnit.SECONDS
                    ),

                    second.get(
                            35,
                            TimeUnit.SECONDS
                    )
            );
        }
    }
    /**
     * Executes one invitation command inside a genuine
     * Spring-managed transaction on a dedicated worker thread.
     */
    private ConcurrentResult executeConcurrentCommand(
            UUID previousInvitationId,
            String key,
            CompletableFuture<Integer> backendPid) {

        // Spring Security authentication is thread-local.
        // Every worker must establish its own test identity.
        authenticateAdministrator();

        try {

            JdbcTemplate runtime =
                    context.getBean(JdbcTemplate.class);

            TransactionTemplate transaction =
                    new TransactionTemplate(
                            context.getBean(
                                    PlatformTransactionManager.class
                            )
                    );

            // Match the production InvitationService isolation policy.
            transaction.setIsolationLevel(
                    TransactionDefinition
                            .ISOLATION_READ_COMMITTED
            );

            transaction.setTimeout(30);

            try {

                Invitation.Metadata metadata =
                        transaction.execute(status -> {

                            // Bound PostgreSQL lock and statement waiting.
                            // These settings apply only to this transaction.
                            runtime.execute("""
                                SET LOCAL lock_timeout = '20s'
                                """);

                            runtime.execute("""
                                SET LOCAL statement_timeout = '25s'
                                """);

                            Integer pid = runtime.queryForObject(
                                    "SELECT pg_backend_pid()",
                                    Integer.class
                            );

                            assertNotNull(pid);

                            backendPid.complete(pid);

                            // The actual Spring-managed service joins
                            // this worker's transaction.
                            //
                            // Its normal authorization, receipt,
                            // invitation and audit logic remain unchanged.
                            return service.issue(
                                    memberId,
                                    previousInvitationId,
                                    key,
                                    currentTags(),
                                    UUID.randomUUID()
                            );
                        });

                assertNotNull(metadata);

                return new ConcurrentResult(
                        metadata,
                        null
                );

            } catch (MemberCommandException failure) {

                // Catch controlled business failures only after
                // TransactionTemplate has completed rollback.
                return new ConcurrentResult(
                        null,
                        failure
                );
            }

        } finally {

            // Never leak authentication into another worker.
            SecurityContextHolder.clearContext();
        }
    }
    /**
     * Waits until PostgreSQL confirms both workers are
     * blocked by the coordinating administrator lock.
     *
     * A worker may wait directly on the gate connection
     * or indirectly behind the other queued worker.
     */
    private void awaitConcurrentBlocking(
            int gatePid,
            int firstPid,
            int secondPid)
            throws InterruptedException {

        long deadline = System.nanoTime()
                + TimeUnit.SECONDS.toNanos(5);

        while (System.nanoTime() < deadline) {

            List<Integer> firstBlockers =
                    owner.queryForList("""
                        SELECT unnest(
                            pg_blocking_pids(CAST(? AS integer))
                        )
                        """,
                            Integer.class,
                            firstPid
                    );

            List<Integer> secondBlockers =
                    owner.queryForList("""
                        SELECT unnest(
                            pg_blocking_pids(CAST(? AS integer))
                        )
                        """,
                            Integer.class,
                            secondPid
                    );

            boolean firstWaiting =
                    firstBlockers.contains(gatePid)
                            || firstBlockers.contains(secondPid);

            boolean secondWaiting =
                    secondBlockers.contains(gatePid)
                            || secondBlockers.contains(firstPid);

            boolean gateIsBlocking =
                    firstBlockers.contains(gatePid)
                            || secondBlockers.contains(gatePid);

            if (firstWaiting
                    && secondWaiting
                    && gateIsBlocking) {

                return;
            }

            // Poll actual PostgreSQL lock state.
            // Do not assume a fixed sleep proves concurrency.
            Thread.sleep(50);
        }

        fail(
                "PostgreSQL did not confirm both concurrent "
                        + "invitation commands were blocked"
        );
    }
    /**
     * Verifies that a concurrent command completed successfully.
     */
    private Invitation.Metadata requireSuccess(
            ConcurrentResult result) {

        assertNull(
                result.failure(),
                "Expected successful invitation command"
        );

        assertNotNull(result.metadata());

        return result.metadata();
    }
    /**
     * Verifies that exactly one concurrent command succeeded
     * and the other received the expected business conflict.
     *
     * Does not assume which worker acquired the lock first.
     */
    private Invitation.Metadata requireOneWinnerAndOneConflict(
            List<ConcurrentResult> results) {

        var successes = results.stream()

                .filter(result -> result.metadata() != null)

                .toList();

        var failures = results.stream()

                .filter(result -> result.failure() != null)

                .toList();

        assertEquals(
                1,
                successes.size()
        );

        assertEquals(
                1,
                failures.size()
        );

        MemberCommandException failure =
                failures.getFirst().failure();

        assertEquals(
                409,
                failure.getStatus()
        );

        assertEquals(
                "STATE_CONFLICT",
                failure.getCode()
        );

        return requireSuccess(
                successes.getFirst()
        );
    }
    /**
     * Verifies that exactly one current invitation exists
     * for the intended member after concurrent execution.
     */
    private void assertCurrentInvitation(
            UUID expectedInvitationId) {

        List<UUID> current = owner.queryForList("""
            SELECT id
            FROM public.invitation
            WHERE company_id = ?
              AND user_id = ?
              AND status = 'ISSUED'
            """,

                UUID.class,
                companyId,
                memberId
        );

        assertEquals(
                List.of(expectedInvitationId),
                current
        );

        // Both concurrent transactions and their synchronous
        // post-commit callbacks have finished at this point.
        assertEquals(
                "SENT",
                invitationRow(expectedInvitationId)
                        .get("delivery_state")
        );
    }

    // ==================================================
    // Fixture cleanup
    // ==================================================

    @AfterEach
    void cleanupFixtures() {

        // Authentication must not leak between tests.
        SecurityContextHolder.clearContext();

        if (owner == null || bankId == null) {

            return;
        }

        // Delete only records owned by the unique
        // synthetic bank and companies created by this test.
        //
        // Never truncate shared integration tables.

        owner.update("""
                DELETE FROM public.command_receipt
                WHERE bank_id = ?
                """, bankId);

        owner.update("""
                DELETE FROM public.audit_log
                WHERE bank_id = ?
                """, bankId);

        owner.update("""
                DELETE FROM public.invitation
                WHERE company_id IN (?, ?)
                """, companyId, foreignCompanyId);

        owner.update("""
                DELETE FROM public.user_role
                WHERE company_id IN (?, ?)
                """, companyId, foreignCompanyId);

        owner.update("""
                DELETE FROM public.company_user
                WHERE company_id IN (?, ?)
                """, companyId, foreignCompanyId);

        owner.update("""
                DELETE FROM public.company
                WHERE bank_id = ?
                """, bankId);

        owner.update("""
                DELETE FROM public.bank
                WHERE id = ?
                """, bankId);
    }

    @AfterAll
    void shutdown() {

        SecurityContextHolder.clearContext();

        if (context != null) {

            context.close();
        }
    }
}