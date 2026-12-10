
package com.commercialbanking.account.application;

import com.commercialbanking.account.domain.BankAccount;
import com.commercialbanking.account.domain.BankAccountPurpose;
import com.commercialbanking.account.domain.BankAccountStatus;

import com.commercialbanking.account.infrastructure.persistence.BankAccountRepository;

import com.commercialbanking.audit.api.AuditPort;
import com.commercialbanking.audit.api.BankAccountMaintainedAudit;
import com.commercialbanking.audit.api.BankAccountDeniedAudit.DenialReason;

import com.commercialbanking.bank.application.BankActor;
import com.commercialbanking.bank.application.BankActorWriteAuthority;
import com.commercialbanking.bank.application.BankScopePolicy;
import com.commercialbanking.bank.application.UnauthorizedBankAdminException;

import jakarta.persistence.OptimisticLockException;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;

import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Unit tests for source account maintenance.
 *
 * Tests real account domain behavior while isolating
 * database, authorization and audit dependencies.
 *
 * Verifies:
 * - Account metadata maintenance.
 * - Permitted lifecycle transitions.
 * - Resource version validation.
 * - Authorization epoch management.
 * - Bank-level tenant isolation.
 * - Mandatory success auditing.
 * - Independent denial audit delegation.
 *
 * Actual database locking, Hibernate version updates
 * and transaction independence require integration tests.
 *
 * Related requirements:
 * FR-006, FR-025, FR-028, FR-036,
 * FR-037 and FR-038.
 *
 * Architecture: A04.
 */
class BankAccountMaintenanceServiceTest {

    private static final UUID BANK_ID =
            UUID.randomUUID();

    private static final UUID ADMIN_ID =
            UUID.randomUUID();

    private static final UUID ACCOUNT_ID =
            UUID.randomUUID();

    private static final UUID ACCOUNT_TYPE_ID =
            UUID.randomUUID();

    private static final UUID CORRELATION_ID =
            UUID.randomUUID();

    private static final BankActor ACTOR =
            new BankActor(BANK_ID, ADMIN_ID);

    private static final String REASON =
            "Authorized account maintenance";

    private BankAccountRepository repository;

    private BankScopePolicy bankScopePolicy;

    private BankActorWriteAuthority writeAuthority;

    private AuditPort auditPort;

    private BankAccountDenialAudit denialAudit;

    private BankAccountMaintenanceService service;

    private BankAccount account;

    @BeforeEach
    void setUp() throws ReflectiveOperationException {

        repository =
                mock(BankAccountRepository.class);

        bankScopePolicy =
                mock(BankScopePolicy.class);

        writeAuthority =
                mock(BankActorWriteAuthority.class);

        auditPort =
                mock(AuditPort.class);

        /*
         * Independent denial auditing is mocked separately
         * from mandatory success auditing.
         *
         * This allows tests to verify that the service
         * selects the correct audit path.
         */
        denialAudit =
                mock(BankAccountDenialAudit.class);

        service = new BankAccountMaintenanceService(

                repository,

                bankScopePolicy,

                writeAuthority,

                auditPort,

                denialAudit
        );

        account = createExistingAccount();

        when(bankScopePolicy.resolveActor())
                .thenReturn(ACTOR);

        when(repository.lockByIdAndBankId(

                ACCOUNT_ID,

                BANK_ID

        )).thenReturn(Optional.of(account));

        /*
         * Unit tests do not run Hibernate.
         *
         * Simulate the version increment that occurs
         * when the managed entity is flushed.
         *
         * Production code must never manually
         * increment the @Version field.
         */
        doAnswer(invocation -> {

            ReflectionTestUtils.setField(

                    account,

                    "version",

                    account.getVersion() + 1L
            );

            return null;

        }).when(repository).flush();
    }

    /**
     * Metadata changes must preserve account lifecycle
     * and the current authorization generation.
     *
     * A successful operation must produce a success
     * audit, not an authorization denial audit.
     */
    @Test
    void shouldUpdateAccountMetadata() {

        BankAccountMaintenanceResult result =
                service.maintainMetadata(

                        metadataCommand(1L),

                        CORRELATION_ID
                );

        assertEquals(
                "Updated Payroll Account",
                result.title()
        );

        assertEquals(
                BankAccountPurpose.RESERVE,
                result.purpose()
        );

        assertEquals(
                BankAccountStatus.ACTIVE,
                result.status()
        );

        assertEquals(2L, result.version());

        assertEquals(1L, account.getEpoch());

        assertEquals(ACCOUNT_ID, result.id());

        assertEquals(ACCOUNT_TYPE_ID, result.accountTypeId());

        assertEquals("7812", result.lastFour());

        assertTrue(account.isOwnedBy("TEST-CUSTOMER"));

        ArgumentCaptor<BankAccountMaintainedAudit> captor =
                ArgumentCaptor.forClass(
                        BankAccountMaintainedAudit.class
                );

        verify(auditPort)
                .appendBankAccountMaintenanceSuccess(
                        captor.capture()
                );

        BankAccountMaintainedAudit event =
                captor.getValue();

        assertEquals(
                "BANK_ACCOUNT.UPDATE",
                event.action()
        );

        assertEquals(
                "Business Payroll",
                event.before().title()
        );

        assertEquals(
                "Updated Payroll Account",
                event.after().title()
        );

        assertEquals(1L, event.before().version());

        assertEquals(2L, event.after().version());

        assertEquals(1L, event.before().epoch());

        assertEquals(1L, event.after().epoch());

        assertEquals(BANK_ID, event.bankId());

        assertEquals(ACTOR.actorRef(), event.actorRef());

        assertEquals(CORRELATION_ID, event.correlationId());

        // A successful mutation must not create denial evidence.
        verifyNoInteractions(denialAudit);
    }

    /**
     * Verify all four permitted lifecycle transitions
     * and their associated epoch behavior.
     *
     * Suspension and closure advance the epoch.
     * Restoration preserves the previously advanced epoch.
     */
    @ParameterizedTest
    @CsvSource({

            "ACTIVE, SUSPENDED, 1, 2, BANK_ACCOUNT.SUSPEND",

            "ACTIVE, CLOSED, 1, 2, BANK_ACCOUNT.CLOSE",

            "SUSPENDED, ACTIVE, 2, 2, BANK_ACCOUNT.RESTORE",

            "SUSPENDED, CLOSED, 2, 3, BANK_ACCOUNT.CLOSE"

    })
    void shouldApplyAllowedLifecycleTransition(

            BankAccountStatus initialStatus,

            BankAccountStatus targetStatus,

            long initialEpoch,

            long expectedEpoch,

            String expectedAction

    ) {

        ReflectionTestUtils.setField(

                account,

                "status",

                initialStatus
        );

        ReflectionTestUtils.setField(

                account,

                "epoch",

                initialEpoch
        );

        BankAccountMaintenanceResult result =
                service.maintainLifecycle(

                        lifecycleCommand(
                                targetStatus,
                                1L
                        ),

                        CORRELATION_ID
                );

        assertEquals(targetStatus, result.status());

        assertEquals(2L, result.version());

        assertEquals(expectedEpoch, account.getEpoch());

        ArgumentCaptor<BankAccountMaintainedAudit> captor =
                ArgumentCaptor.forClass(
                        BankAccountMaintainedAudit.class
                );

        verify(auditPort)
                .appendBankAccountMaintenanceSuccess(
                        captor.capture()
                );

        BankAccountMaintainedAudit event =
                captor.getValue();

        assertEquals(expectedAction, event.action());

        assertEquals(
                initialStatus.name(),
                event.before().status()
        );

        assertEquals(
                targetStatus.name(),
                event.after().status()
        );

        assertEquals(
                initialEpoch,
                event.before().epoch()
        );

        assertEquals(
                expectedEpoch,
                event.after().epoch()
        );

        // Permitted lifecycle transitions are not denials.
        verifyNoInteractions(denialAudit);
    }

    /**
     * Missing and foreign-bank accounts are treated
     * identically by the scoped repository lookup.
     *
     * The denial must be recorded using the caller's
     * verified bank identity, not the requested
     * account's ownership information.
     *
     * No account mutation or success audit is permitted.
     */
    @Test
    void shouldRejectAccountOutsideAuthorizedBank() {

        when(repository.lockByIdAndBankId(

                ACCOUNT_ID,

                BANK_ID

        )).thenReturn(Optional.empty());

        assertThrows(

                BankAccountNotFoundException.class,

                () -> service.maintainMetadata(

                        metadataCommand(1L),

                        CORRELATION_ID
                )
        );

        verify(repository, never()).flush();

        verifyNoInteractions(auditPort);

        /*
         * Record sanitized denial evidence under the
         * administrator's previously verified bank scope.
         */
        verify(denialAudit).recordScopedDenial(

                ACTOR,

                CORRELATION_ID,

                DenialReason.RESOURCE_NOT_FOUND
        );

        // Exactly one denial delegation is expected.
        verifyNoMoreInteractions(denialAudit);
    }

    /**
     * A stale client version must be rejected before
     * any mutation or success audit takes place.
     *
     * Version conflicts are not authorization denials.
     */
    @Test
    void shouldRejectStaleMetadataVersion() {

        assertThrows(

                OptimisticLockException.class,

                () -> service.maintainMetadata(

                        metadataCommand(2L),

                        CORRELATION_ID
                )
        );

        assertEquals("Business Payroll", account.getTitle());

        assertEquals(1L, account.getVersion().longValue());

        assertEquals(1L, account.getEpoch());

        verify(repository, never()).flush();

        verifyNoInteractions(auditPort);

        // HTTP 412 is a version conflict, not access denial.
        verifyNoInteractions(denialAudit);
    }

    /**
     * Stale lifecycle requests must not modify the
     * current account status or produce audit evidence
     * incorrectly classified as an authorization denial.
     */
    @Test
    void shouldRejectStaleLifecycleVersion() {

        assertThrows(

                OptimisticLockException.class,

                () -> service.maintainLifecycle(

                        lifecycleCommand(

                                BankAccountStatus.SUSPENDED,

                                2L
                        ),

                        CORRELATION_ID
                )
        );

        assertEquals(

                BankAccountStatus.ACTIVE,

                account.getStatus()
        );

        verify(repository, never()).flush();

        verifyNoInteractions(auditPort);

        verifyNoInteractions(denialAudit);
    }

    /**
     * Authentication alone is insufficient.
     *
     * Failure to resolve local Bank Admin authority
     * must prevent account repository access.
     *
     * Without trusted local bank scope, only sanitized
     * unscoped security logging is permitted.
     */
    @Test
    void shouldRejectUnauthorizedBankAdministrator() {

        when(bankScopePolicy.resolveActor())
                .thenThrow(

                        new UnauthorizedBankAdminException(
                                "Bank Admin access required"
                        )
                );

        assertThrows(

                UnauthorizedBankAdminException.class,

                () -> service.maintainMetadata(

                        metadataCommand(1L),

                        CORRELATION_ID
                )
        );

        /*
         * Identity resolution failed.
         *
         * The service must not continue to write
         * authorization, account lookup or success auditing.
         */
        verifyNoInteractions(

                writeAuthority,

                repository,

                auditPort
        );

        /*
         * No verified bank identity is available.
         *
         * Do not fabricate a bank ID or derive scope
         * from the requested account.
         */
        verify(denialAudit).recordUnscopedDenial(
                CORRELATION_ID
        );

        verifyNoMoreInteractions(denialAudit);
    }

    /**
     * Revalidate local authority inside the transaction.
     *
     * An administrator whose authority has been withdrawn
     * must not be able to modify an account.
     *
     * The previously resolved actor can be used to record
     * sanitized denial evidence independently.
     */
    @Test
    void shouldRejectWithdrawnAdministratorAuthority() {

        doThrow(

                new UnauthorizedBankAdminException(
                        "Current Bank Admin authority required"
                )

        ).when(writeAuthority)
                .requireCurrentAuthority(ACTOR);

        assertThrows(

                UnauthorizedBankAdminException.class,

                () -> service.maintainLifecycle(

                        lifecycleCommand(

                                BankAccountStatus.SUSPENDED,

                                1L
                        ),

                        CORRELATION_ID
                )
        );

        // Rejected authority must prevent account access.
        verifyNoInteractions(repository, auditPort);

        /*
         * The actor was successfully resolved before
         * the transactional authority check failed.
         *
         * Record ACTION_FORBIDDEN using that trusted scope.
         */
        verify(denialAudit).recordScopedDenial(

                ACTOR,

                CORRELATION_ID,

                DenialReason.ACTION_FORBIDDEN
        );

        verifyNoMoreInteractions(denialAudit);
    }

    /**
     * A closed source account cannot be reopened.
     *
     * This is a business lifecycle conflict rather
     * than an authorization denial.
     */
    @Test
    void shouldRejectRestorationOfClosedAccount() {

        ReflectionTestUtils.setField(

                account,

                "status",

                BankAccountStatus.CLOSED
        );

        assertThrows(

                BankAccountLifecycleConflictException.class,

                () -> service.maintainLifecycle(

                        lifecycleCommand(

                                BankAccountStatus.ACTIVE,

                                1L
                        ),

                        CORRELATION_ID
                )
        );

        assertEquals(

                BankAccountStatus.CLOSED,

                account.getStatus()
        );

        verify(repository, never()).flush();

        verifyNoInteractions(auditPort);

        // Lifecycle conflict auditing is outside this substep.
        verifyNoInteractions(denialAudit);
    }

    /**
     * A same-status lifecycle request is not a mutation.
     *
     * It must not advance resource version or create
     * misleading success or authorization-denial evidence.
     */
    @Test
    void shouldRejectSameStatusTransition() {

        assertThrows(

                BankAccountLifecycleConflictException.class,

                () -> service.maintainLifecycle(

                        lifecycleCommand(

                                BankAccountStatus.ACTIVE,

                                1L
                        ),

                        CORRELATION_ID
                )
        );

        verify(repository, never()).flush();

        verifyNoInteractions(auditPort);

        verifyNoInteractions(denialAudit);
    }

    /**
     * An unchanged metadata request must not create
     * another resource version or mutation audit.
     *
     * Unchanged metadata is a validation failure,
     * not an authorization denial.
     */
    @Test
    void shouldRejectUnchangedMetadata() {

        BankAccountMaintenanceCommand.Metadata command =
                new BankAccountMaintenanceCommand.Metadata(

                        ACCOUNT_ID,

                        1L,

                        "Business Payroll",

                        BankAccountPurpose.PAYROLL,

                        REASON
                );

        assertThrows(

                InvalidBankAccountMaintenanceException.class,

                () -> service.maintainMetadata(

                        command,

                        CORRELATION_ID
                )
        );

        assertEquals(1L, account.getVersion().longValue());

        verify(repository, never()).flush();

        verifyNoInteractions(auditPort);

        verifyNoInteractions(denialAudit);
    }

    /**
     * A persistence failure must prevent success
     * audit creation.
     *
     * Database availability failures must not be
     * incorrectly classified as authorization denials.
     */
    @Test
    void shouldNotAuditWhenAccountFlushFails() {

        DataAccessResourceFailureException failure =
                new DataAccessResourceFailureException(
                        "Simulated account persistence failure"
                );

        doThrow(failure)
                .when(repository)
                .flush();

        DataAccessResourceFailureException exception =
                assertThrows(

                        DataAccessResourceFailureException.class,

                        () -> service.maintainMetadata(

                                metadataCommand(1L),

                                CORRELATION_ID
                        )
                );

        assertSame(failure, exception);

        verifyNoInteractions(auditPort);

        verifyNoInteractions(denialAudit);
    }

    /**
     * Mandatory success audit failure must propagate
     * to the transaction manager rather than being suppressed.
     *
     * Actual database rollback is verified separately.
     *
     * Failure to write a success audit must not be
     * converted into an authorization denial.
     */
    @Test
    void shouldPropagateMandatoryAuditFailure() {

        DataAccessResourceFailureException failure =
                new DataAccessResourceFailureException(
                        "Simulated audit persistence failure"
                );

        doThrow(failure)
                .when(auditPort)
                .appendBankAccountMaintenanceSuccess(
                        any(BankAccountMaintainedAudit.class)
                );

        DataAccessResourceFailureException exception =
                assertThrows(

                        DataAccessResourceFailureException.class,

                        () -> service.maintainLifecycle(

                                lifecycleCommand(

                                        BankAccountStatus.SUSPENDED,

                                        1L
                                ),

                                CORRELATION_ID
                        )
                );

        assertSame(failure, exception);

        verify(repository).flush();

        // Success audit failure is not an authorization denial.
        verifyNoInteractions(denialAudit);
    }

    /**
     * Security and persistence operations must execute
     * in the correct order.
     *
     * Resolve actor -> Revalidate authority ->
     * Lock account -> Flush mutation -> Append success audit.
     */
    @Test
    void shouldAuthorizeLockFlushAndAuditInOrder() {

        service.maintainMetadata(

                metadataCommand(1L),

                CORRELATION_ID
        );

        InOrder order = inOrder(

                bankScopePolicy,

                writeAuthority,

                repository,

                auditPort
        );

        order.verify(bankScopePolicy)
                .resolveActor();

        order.verify(writeAuthority)
                .requireCurrentAuthority(ACTOR);

        order.verify(repository)
                .lockByIdAndBankId(

                        ACCOUNT_ID,

                        BANK_ID
                );

        order.verify(repository)
                .flush();

        order.verify(auditPort)
                .appendBankAccountMaintenanceSuccess(

                        any(BankAccountMaintainedAudit.class)
                );

        // Authorized successful operation has no denial path.
        verifyNoInteractions(denialAudit);
    }

    /**
     * Reject PostgreSQL-incompatible text before
     * loading or modifying the source account.
     *
     * Invalid text is a validation failure and must
     * not be classified as an authorization denial.
     */
    @Test
    void shouldRejectInvalidPersistenceText() {

        BankAccountMaintenanceCommand.Metadata command =
                new BankAccountMaintenanceCommand.Metadata(

                        ACCOUNT_ID,

                        1L,

                        "Invalid\0Title",

                        BankAccountPurpose.PAYROLL,

                        REASON
                );

        assertThrows(

                InvalidBankAccountMaintenanceException.class,

                () -> service.maintainMetadata(

                        command,

                        CORRELATION_ID
                )
        );

        verifyNoInteractions(repository, auditPort);

        verifyNoInteractions(denialAudit);
    }

    /**
     * Constructs a valid metadata maintenance command
     * using the supplied expected resource version.
     */
    private BankAccountMaintenanceCommand.Metadata
    metadataCommand(long version) {

        return new BankAccountMaintenanceCommand.Metadata(

                ACCOUNT_ID,

                version,

                "Updated Payroll Account",

                BankAccountPurpose.RESERVE,

                REASON
        );
    }

    /**
     * Constructs a lifecycle maintenance command.
     *
     * Actual transition eligibility is determined
     * using the persisted account state.
     */
    private BankAccountMaintenanceCommand.Lifecycle
    lifecycleCommand(

            BankAccountStatus targetStatus,

            long version

    ) {

        return new BankAccountMaintenanceCommand.Lifecycle(

                ACCOUNT_ID,

                version,

                targetStatus,

                REASON
        );
    }

    /**
     * Constructs a synthetic persisted account for
     * testing without introducing a production
     * bank-account creation factory.
     *
     * Reflection is restricted to test fixture creation.
     * Production code must use normal domain behavior
     * and managed entity persistence.
     */
    private BankAccount createExistingAccount()
            throws ReflectiveOperationException {

        var constructor =
                BankAccount.class.getDeclaredConstructor();

        constructor.setAccessible(true);

        BankAccount existing =
                constructor.newInstance();

        Instant createdAt =
                Instant.parse("2026-01-01T00:00:00Z");

        ReflectionTestUtils.setField(
                existing, "id", ACCOUNT_ID
        );

        ReflectionTestUtils.setField(
                existing, "bankId", BANK_ID
        );

        ReflectionTestUtils.setField(
                existing, "accountTypeId", ACCOUNT_TYPE_ID
        );

        ReflectionTestUtils.setField(
                existing, "sourceAccountRef", "TEST-SOURCE-001"
        );

        ReflectionTestUtils.setField(
                existing, "ownerCustomerRef", "TEST-CUSTOMER"
        );

        ReflectionTestUtils.setField(
                existing, "title", "Business Payroll"
        );

        ReflectionTestUtils.setField(
                existing, "lastFour", "7812"
        );

        ReflectionTestUtils.setField(
                existing, "purpose", BankAccountPurpose.PAYROLL
        );

        ReflectionTestUtils.setField(
                existing, "currency", "USD"
        );

        ReflectionTestUtils.setField(
                existing, "status", BankAccountStatus.ACTIVE
        );

        ReflectionTestUtils.setField(
                existing, "createdAt", createdAt
        );

        ReflectionTestUtils.setField(
                existing, "updatedAt", createdAt
        );

        ReflectionTestUtils.setField(
                existing, "version", 1L
        );

        ReflectionTestUtils.setField(
                existing, "epoch", 1L
        );

        return existing;
    }
}
