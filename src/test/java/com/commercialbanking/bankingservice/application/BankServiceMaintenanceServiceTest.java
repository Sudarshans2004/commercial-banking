package com.commercialbanking.bankingservice.application;

import com.commercialbanking.audit.api.AuditPort;
import com.commercialbanking.audit.api.BankServiceMaintainedAudit;

import com.commercialbanking.bank.application.BankActor;
import com.commercialbanking.bank.application.BankActorWriteAuthority;
import com.commercialbanking.bank.application.BankScopePolicy;
import com.commercialbanking.bank.application.UnauthorizedBankAdminException;

import com.commercialbanking.bankingservice.domain.BankService;
import com.commercialbanking.bankingservice.domain.BankServiceCode;
import com.commercialbanking.bankingservice.domain.BankServiceScope;
import com.commercialbanking.bankingservice.domain.BankServiceStatus;

import com.commercialbanking.bankingservice.domain.policy.BankServiceMaintenancePolicy;
import com.commercialbanking.bankingservice.domain.policy.BankServiceTransitionException;

import com.commercialbanking.bankingservice.infrastructure.persistence.BankServiceRepository;
import com.commercialbanking.bankingservice.infrastructure.persistence.ServicePermissionRepository;

import jakarta.persistence.OptimisticLockException;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.mockito.ArgumentCaptor;

import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * Verifies the bank service maintenance use case
 * using real domain entities and lifecycle policies.
 *
 * Repository, administrator authority and audit
 * dependencies are mocked for isolated testing.
 *
 * Actual database locking, optimistic versioning
 * and rollback will be tested separately.
 */
class BankServiceMaintenanceServiceTest {

    private static final UUID BANK_ID =
            UUID.randomUUID();

    private static final UUID ADMIN_ID =
            UUID.randomUUID();

    private static final UUID SERVICE_ID =
            UUID.randomUUID();

    private static final UUID CORRELATION_ID =
            UUID.randomUUID();

    private static final BankActor ACTOR =
            new BankActor(BANK_ID, ADMIN_ID);

    private static final String REASON =
            "Approved bank service maintenance";

    private final BankServiceRepository services =
            mock(BankServiceRepository.class);

    private final ServicePermissionRepository permissions =
            mock(ServicePermissionRepository.class);

    private final BankScopePolicy bankScopePolicy =
            mock(BankScopePolicy.class);

    private final BankActorWriteAuthority writeAuthority =
            mock(BankActorWriteAuthority.class);

    private final AuditPort auditPort =
            mock(AuditPort.class);

    // Use the actual lifecycle validation implementation.
    private final BankServiceMaintenancePolicy policy =
            new BankServiceMaintenancePolicy();

    private final BankServiceMaintenanceService maintenanceService =
            new BankServiceMaintenanceService(
                    services,
                    permissions,
                    bankScopePolicy,
                    writeAuthority,
                    policy,
                    auditPort
            );

    private BankService service;

    @BeforeEach
    void setUp() {

        when(bankScopePolicy.resolveActor())
                .thenReturn(ACTOR);

        // Use the actual domain factory so tests exercise
        // real rename and retirement behavior.
        service = BankService.create(
                SERVICE_ID,
                BANK_ID,
                BankServiceCode.STATEMENTS,
                "Account Statements",
                BankServiceScope.ACCOUNT,
                ACTOR.actorRef(),
                Instant.now().minusSeconds(60)
        );

        // Simulate an already persisted JPA entity.
        ReflectionTestUtils.setField(
                service,
                "version",
                1L
        );
    }

    /**
     * Configure retrieval of an existing same-bank service.
     */
    private void configureExistingService() {

        when(services.lockByIdAndBankId(
                SERVICE_ID,
                BANK_ID
        )).thenReturn(Optional.of(service));
    }

    /**
     * Use concrete projections rather than nested Mockito
     * stubbing, avoiding UnfinishedStubbingException.
     */
    private ServicePermissionRepository.PermissionView
    permission(String code, String scope) {

        return new ServicePermissionRepository.PermissionView() {

            @Override
            public String getPermissionCode() {

                return code;
            }

            @Override
            public String getPermissionScope() {

                return scope;
            }
        };
    }

    /**
     * Configure successful catalog resolution and simulate
     * Hibernate's version advancement at flush time.
     *
     * Real version behavior is verified against PostgreSQL
     * in the subsequent integration testing step.
     */
    private void configureSuccessfulPersistence() {

        var views = List.of(
                permission("STATEMENTS.VIEW", "ACCOUNT"),
                permission("STATEMENTS.DOWNLOAD", "ACCOUNT")
        );

        when(permissions.findPermissionViews(
                SERVICE_ID,
                BANK_ID
        )).thenReturn(views);

        when(services.saveAndFlush(
                any(BankService.class)
        )).thenAnswer(invocation -> {

            BankService saved =
                    invocation.getArgument(0);

            ReflectionTestUtils.setField(
                    saved,
                    "version",
                    saved.getVersion() + 1L
            );

            return saved;
        });
    }

    private BankServiceMaintenanceCommand renameCommand() {

        return new BankServiceMaintenanceCommand(
                "Monthly Statements",
                null,
                REASON
        );
    }

    private BankServiceMaintenanceCommand retireCommand() {

        return new BankServiceMaintenanceCommand(
                null,
                BankServiceStatus.RETIRED,
                REASON
        );
    }

    /**
     * Captures the success audit submitted by the
     * maintenance application service.
     */
    private BankServiceMaintainedAudit capturedAudit() {

        var captor = ArgumentCaptor.forClass(
                BankServiceMaintainedAudit.class
        );

        verify(auditPort)
                .appendBankServiceMaintenanceSuccess(
                        captor.capture()
                );

        return captor.getValue();
    }

    /**
     * A metadata change advances the version
     * without changing the authorization epoch.
     */
    @Test
    void shouldRenameActiveService() {

        configureExistingService();
        configureSuccessfulPersistence();

        var response = maintenanceService.maintain(
                SERVICE_ID,
                renameCommand(),
                1L,
                CORRELATION_ID
        );

        assertEquals(SERVICE_ID, response.id());

        assertEquals(
                "Monthly Statements",
                response.displayName()
        );

        assertEquals(
                BankServiceStatus.ACTIVE,
                response.status()
        );

        assertEquals(2L, response.version());

        assertEquals(1L, service.getEpoch());

        assertEquals(
                List.of(
                        "STATEMENTS.DOWNLOAD",
                        "STATEMENTS.VIEW"
                ),
                response.permissions()
        );

        var audit = capturedAudit();

        assertEquals(
                "BANK_SERVICE.UPDATE",
                audit.action()
        );

        assertEquals(BANK_ID, audit.bankId());

        assertEquals(ACTOR.actorRef(), audit.actorRef());

        assertEquals(CORRELATION_ID, audit.correlationId());

        assertEquals(REASON, audit.reason());

        assertEquals(
                "Account Statements",
                audit.before().displayName()
        );

        assertEquals(
                "Monthly Statements",
                audit.after().displayName()
        );

        assertEquals(1L, audit.before().version());

        assertEquals(2L, audit.after().version());

        assertEquals(
                audit.before().epoch(),
                audit.after().epoch()
        );
    }

    /**
     * Retirement advances the version and epoch,
     * preserving the existing service identity.
     */
    @Test
    void shouldRetireActiveService() {

        configureExistingService();
        configureSuccessfulPersistence();

        var response = maintenanceService.maintain(
                SERVICE_ID,
                retireCommand(),
                1L,
                CORRELATION_ID
        );

        assertEquals(SERVICE_ID, response.id());

        assertEquals(
                BankServiceStatus.RETIRED,
                response.status()
        );

        assertEquals(2L, response.version());

        assertEquals(2L, service.getEpoch());

        var audit = capturedAudit();

        assertEquals(
                "BANK_SERVICE.RETIRE",
                audit.action()
        );

        assertEquals("ACTIVE", audit.before().status());

        assertEquals("RETIRED", audit.after().status());

        assertEquals(1L, audit.before().epoch());

        assertEquals(2L, audit.after().epoch());

        // Existing permission mappings remain historical.
        // Retirement must not delete them.
        verify(permissions).findPermissionViews(
                SERVICE_ID,
                BANK_ID
        );

        verifyNoMoreInteractions(permissions);
    }

    /**
     * Combined rename and retirement must produce
     * one database flush and one success audit.
     */
    @Test
    void shouldRenameAndRetireInOneOperation() {

        configureExistingService();
        configureSuccessfulPersistence();

        var command = new BankServiceMaintenanceCommand(
                "Legacy Statements",
                BankServiceStatus.RETIRED,
                REASON
        );

        var response = maintenanceService.maintain(
                SERVICE_ID,
                command,
                1L,
                CORRELATION_ID
        );

        assertEquals(
                "Legacy Statements",
                response.displayName()
        );

        assertEquals(
                BankServiceStatus.RETIRED,
                response.status()
        );

        assertEquals(2L, response.version());

        assertEquals(2L, service.getEpoch());

        verify(services, times(1))
                .saveAndFlush(service);

        var audit = capturedAudit();

        assertEquals(
                "BANK_SERVICE.RETIRE",
                audit.action()
        );

        assertEquals(
                "Account Statements",
                audit.before().displayName()
        );

        assertEquals(
                "Legacy Statements",
                audit.after().displayName()
        );
    }

    /**
     * Unauthenticated or unauthorized local identity
     * must not access service repositories.
     */
    @Test
    void shouldRejectUnauthorizedAdministrator() {

        when(bankScopePolicy.resolveActor())
                .thenThrow(
                        new UnauthorizedBankAdminException(
                                "Bank Admin access required"
                        )
                );

        assertThrows(
                UnauthorizedBankAdminException.class,
                () -> maintenanceService.maintain(
                        SERVICE_ID,
                        renameCommand(),
                        1L,
                        CORRELATION_ID
                )
        );

        verifyNoInteractions(
                writeAuthority,
                services,
                permissions,
                auditPort
        );
    }

    /**
     * Previously resolved authority must not permit
     * a write after current authority is withdrawn.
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
                () -> maintenanceService.maintain(
                        SERVICE_ID,
                        renameCommand(),
                        1L,
                        CORRELATION_ID
                )
        );

        verifyNoInteractions(
                services,
                permissions,
                auditPort
        );
    }

    /**
     * A missing or foreign-bank service must produce
     * the same resource-not-found behavior.
     */
    @Test
    void shouldRejectMissingOrForeignService() {

        when(services.lockByIdAndBankId(
                SERVICE_ID,
                BANK_ID
        )).thenReturn(Optional.empty());

        assertThrows(
                BankServiceNotFoundException.class,
                () -> maintenanceService.maintain(
                        SERVICE_ID,
                        renameCommand(),
                        1L,
                        CORRELATION_ID
                )
        );

        verify(services, never())
                .saveAndFlush(any(BankService.class));

        verifyNoInteractions(
                permissions,
                auditPort
        );
    }

    /**
     * Stale requests must fail before entity mutation
     * or success audit creation.
     */
    @Test
    void shouldRejectStaleVersion() {

        ReflectionTestUtils.setField(
                service,
                "version",
                2L
        );

        configureExistingService();

        assertThrows(
                OptimisticLockException.class,
                () -> maintenanceService.maintain(
                        SERVICE_ID,
                        renameCommand(),
                        1L,
                        CORRELATION_ID
                )
        );

        assertEquals(
                "Account Statements",
                service.getDisplayName()
        );

        verify(services, never())
                .saveAndFlush(any(BankService.class));

        verifyNoInteractions(
                permissions,
                auditPort
        );
    }

    /**
     * Retirement is terminal under the current
     * service lifecycle implementation.
     */
    @Test
    void shouldRejectRetiredServiceReactivation() {

        service.retire(Instant.now().minusSeconds(30));

        ReflectionTestUtils.setField(
                service,
                "version",
                2L
        );

        configureExistingService();

        var command = new BankServiceMaintenanceCommand(
                null,
                BankServiceStatus.ACTIVE,
                REASON
        );

        assertThrows(
                BankServiceTransitionException.class,
                () -> maintenanceService.maintain(
                        SERVICE_ID,
                        command,
                        2L,
                        CORRELATION_ID
                )
        );

        assertEquals(
                BankServiceStatus.RETIRED,
                service.getStatus()
        );

        verify(services, never())
                .saveAndFlush(any(BankService.class));

        verifyNoInteractions(
                permissions,
                auditPort
        );
    }

    /**
     * Invalid persisted permission data must fail
     * before the requested service mutation.
     */
    @Test
    void shouldRejectInvalidPersistedPermissions() {

        configureExistingService();

        when(permissions.findPermissionViews(
                SERVICE_ID,
                BANK_ID
        )).thenReturn(
                List.of(
                        permission("BALANCE.VIEW", "ACCOUNT")
                )
        );

        assertThrows(
                BankServiceCatalogUnavailableException.class,
                () -> maintenanceService.maintain(
                        SERVICE_ID,
                        renameCommand(),
                        1L,
                        CORRELATION_ID
                )
        );

        assertEquals(
                "Account Statements",
                service.getDisplayName()
        );

        verify(services, never())
                .saveAndFlush(any(BankService.class));

        verifyNoInteractions(auditPort);
    }

    /**
     * Mandatory audit persistence failures must
     * propagate to the enclosing transaction manager.
     */
    @Test
    void shouldPropagateMaintenanceAuditFailure() {

        configureExistingService();
        configureSuccessfulPersistence();

        var failure =
                new DataAccessResourceFailureException(
                        "Simulated maintenance audit failure"
                );

        doThrow(failure)
                .when(auditPort)
                .appendBankServiceMaintenanceSuccess(
                        any(BankServiceMaintainedAudit.class)
                );

        var thrown = assertThrows(
                DataAccessResourceFailureException.class,
                () -> maintenanceService.maintain(
                        SERVICE_ID,
                        retireCommand(),
                        1L,
                        CORRELATION_ID
                )
        );

        assertSame(failure, thrown);

        // Verify the business mutation reached persistence
        // before the mandatory audit operation failed.
        var order = inOrder(services, auditPort);

        order.verify(services)
                .saveAndFlush(service);

        order.verify(auditPort)
                .appendBankServiceMaintenanceSuccess(
                        any(BankServiceMaintainedAudit.class)
                );

        // Actual database rollback is tested separately.
        // Mockito cannot reproduce PostgreSQL transactions.
    }
}