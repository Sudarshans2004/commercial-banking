package com.commercialbanking.bankingservice.application;

import com.commercialbanking.audit.api.AuditPort;
import com.commercialbanking.audit.api.CompanyServiceMaintainedAudit;

import com.commercialbanking.bank.application.BankActor;
import com.commercialbanking.bank.application.BankActorWriteAuthority;
import com.commercialbanking.bank.application.BankScopePolicy;
import com.commercialbanking.bank.application.CompanyProvisioningFacade;
import com.commercialbanking.bank.application.UnauthorizedBankAdminException;

import com.commercialbanking.bankingservice.domain.BankService;
import com.commercialbanking.bankingservice.domain.BankServiceStatus;
import com.commercialbanking.bankingservice.domain.CompanyService;
import com.commercialbanking.bankingservice.domain.CompanyServiceStatus;

import com.commercialbanking.bankingservice.domain.policy.CompanyServiceMaintenancePolicy;
import com.commercialbanking.bankingservice.domain.policy.CompanyServicePolicyException;

import com.commercialbanking.bankingservice.infrastructure.persistence.BankServiceRepository;
import com.commercialbanking.bankingservice.infrastructure.persistence.CompanyServiceRepository;

import jakarta.persistence.OptimisticLockException;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;

import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CompanyServiceMaintenanceServiceTest {

    private static final UUID BANK_ID = UUID.randomUUID();

    private static final UUID ADMIN_ID = UUID.randomUUID();

    private static final UUID COMPANY_ID = UUID.randomUUID();

    private static final UUID SERVICE_ID = UUID.randomUUID();

    private static final UUID PROVISIONING_ID = UUID.randomUUID();

    private static final UUID CORRELATION_ID = UUID.randomUUID();

    private static final BankActor ACTOR =
            new BankActor(BANK_ID, ADMIN_ID);

    private static final String REASON =
            "Approved provisioning maintenance";

    private BankScopePolicy bankScopePolicy;

    private BankActorWriteAuthority writeAuthority;

    private CompanyProvisioningFacade companyFacade;

    private BankServiceRepository bankServiceRepository;

    private CompanyServiceRepository repository;

    private CompanyServiceProvisioningGuard provisioningGuard;

    private AuditPort auditPort;

    private CompanyServiceMaintenanceService maintenanceService;

    private CompanyService provisioning;

    private BankService bankService;

    @BeforeEach
    void setUp() {

        bankScopePolicy = mock(BankScopePolicy.class);

        writeAuthority = mock(BankActorWriteAuthority.class);

        companyFacade = mock(CompanyProvisioningFacade.class);

        bankServiceRepository = mock(BankServiceRepository.class);

        repository = mock(CompanyServiceRepository.class);

        provisioningGuard =
                mock(CompanyServiceProvisioningGuard.class);

        auditPort = mock(AuditPort.class);

        maintenanceService =
                new CompanyServiceMaintenanceService(
                        bankScopePolicy,
                        writeAuthority,
                        companyFacade,
                        bankServiceRepository,
                        repository,
                        new CompanyServiceMaintenancePolicy(),
                        provisioningGuard,
                        auditPort
                );

        when(bankScopePolicy.resolveActor())
                .thenReturn(ACTOR);

        when(companyFacade.lockCompany(
                BANK_ID,
                COMPANY_ID
        )).thenReturn(Optional.of(
                new CompanyProvisioningFacade.CompanySnapshot(
                        COMPANY_ID,
                        BANK_ID,
                        "ACTIVE"
                )
        ));

        when(repository.findServiceIdByProvisioningId(
                PROVISIONING_ID,
                BANK_ID,
                COMPANY_ID
        )).thenReturn(Optional.of(SERVICE_ID));

        bankService = mock(BankService.class);

        when(bankService.getId()).thenReturn(SERVICE_ID);

        when(bankService.getBankId()).thenReturn(BANK_ID);

        when(bankService.getStatus())
                .thenReturn(BankServiceStatus.ACTIVE);

        when(bankServiceRepository.lockByIdAndBankId(
                SERVICE_ID,
                BANK_ID
        )).thenReturn(Optional.of(bankService));

        /*
         * Use a real domain entity so lifecycle
         * and epoch changes are actually exercised.
         */
        provisioning = CompanyService.create(
                PROVISIONING_ID,
                BANK_ID,
                COMPANY_ID,
                SERVICE_ID,
                ACTOR.actorRef(),
                "Approved initial provisioning",
                Instant.now().minusSeconds(120)
        );

        ReflectionTestUtils.setField(
                provisioning,
                "version",
                1L
        );

        when(repository.lockByIdAndBankIdAndCompanyId(
                PROVISIONING_ID,
                BANK_ID,
                COMPANY_ID
        )).thenReturn(Optional.of(provisioning));

        /*
         * Simulate Hibernate's version increment.
         *
         * Actual optimistic version persistence is
         * verified by the PostgreSQL integration tests.
         */
        when(repository.saveAndFlush(
                any(CompanyService.class)
        )).thenAnswer(invocation -> {

            CompanyService saved = invocation.getArgument(0);

            ReflectionTestUtils.setField(
                    saved,
                    "version",
                    saved.getVersion() + 1L
            );

            return saved;
        });
    }

    private CompanyServiceMaintenanceResult maintain(
            CompanyServiceStatus status,
            long version
    ) {

        return maintenanceService.maintain(
                COMPANY_ID,
                PROVISIONING_ID,
                new CompanyServiceMaintenanceCommand(
                        status,
                        REASON
                ),
                version,
                CORRELATION_ID
        );
    }

    private void establishSuspendedState() {

        provisioning.suspend(
                "Approved previous suspension",
                Instant.now().minusSeconds(60)
        );

        ReflectionTestUtils.setField(
                provisioning,
                "version",
                2L
        );
    }

    /**
     * Test 1:
     * Suspension advances both the version and epoch.
     */
    @Test
    void shouldSuspendCompanyService() {

        var result = maintain(
                CompanyServiceStatus.SUSPENDED,
                1L
        );

        assertEquals(PROVISIONING_ID, result.id());

        assertEquals(COMPANY_ID, result.companyId());

        assertEquals(SERVICE_ID, result.serviceId());

        assertEquals(
                CompanyServiceStatus.SUSPENDED,
                result.status()
        );

        assertEquals(2L, result.version());

        assertEquals(2L, result.epoch());

        // Suspension does not require positive provisioning checks.
        verifyNoInteractions(provisioningGuard);

        verify(auditPort)
                .appendCompanyServiceMaintenanceSuccess(
                        any(CompanyServiceMaintainedAudit.class)
                );
    }

    /**
     * Test 2:
     * Restoration must validate prerequisites and
     * retain the advanced review epoch.
     */
    @Test
    void shouldRestoreWithoutResettingEpoch() {

        establishSuspendedState();

        var result = maintain(
                CompanyServiceStatus.ENABLED,
                2L
        );

        assertEquals(
                CompanyServiceStatus.ENABLED,
                result.status()
        );

        assertEquals(3L, result.version());

        assertEquals(2L, result.epoch());

        InOrder order = inOrder(
                provisioningGuard,
                repository,
                auditPort
        );

        order.verify(provisioningGuard)
                .requireRestoration(
                        ACTOR,
                        COMPANY_ID,
                        SERVICE_ID
                );

        order.verify(repository)
                .saveAndFlush(provisioning);

        order.verify(auditPort)
                .appendCompanyServiceMaintenanceSuccess(
                        any(CompanyServiceMaintainedAudit.class)
                );
    }

    /**
     * Test 3:
     * Preserve the parent-before-child locking order.
     */
    @Test
    void shouldAcquireLocksInRequiredOrder() {

        maintain(
                CompanyServiceStatus.SUSPENDED,
                1L
        );

        InOrder order = inOrder(
                writeAuthority,
                companyFacade,
                repository,
                bankServiceRepository,
                auditPort
        );

        order.verify(writeAuthority)
                .requireCurrentAuthority(ACTOR);

        order.verify(companyFacade)
                .lockCompany(BANK_ID, COMPANY_ID);

        order.verify(repository)
                .findServiceIdByProvisioningId(
                        PROVISIONING_ID,
                        BANK_ID,
                        COMPANY_ID
                );

        order.verify(bankServiceRepository)
                .lockByIdAndBankId(
                        SERVICE_ID,
                        BANK_ID
                );

        order.verify(repository)
                .lockByIdAndBankIdAndCompanyId(
                        PROVISIONING_ID,
                        BANK_ID,
                        COMPANY_ID
                );

        order.verify(repository)
                .saveAndFlush(provisioning);

        order.verify(auditPort)
                .appendCompanyServiceMaintenanceSuccess(
                        any(CompanyServiceMaintainedAudit.class)
                );
    }

    /**
     * Test 4:
     * The success audit must capture actual before
     * and after lifecycle generations.
     */
    @Test
    void shouldCaptureCorrectSuspensionAudit() {

        maintain(
                CompanyServiceStatus.SUSPENDED,
                1L
        );

        ArgumentCaptor<CompanyServiceMaintainedAudit> captor =
                ArgumentCaptor.forClass(
                        CompanyServiceMaintainedAudit.class
                );

        verify(auditPort)
                .appendCompanyServiceMaintenanceSuccess(
                        captor.capture()
                );

        var event = captor.getValue();

        assertEquals(BANK_ID, event.bankId());

        assertEquals(COMPANY_ID, event.companyId());

        assertEquals(ACTOR.actorRef(), event.actorRef());

        assertEquals(PROVISIONING_ID, event.companyServiceId());

        assertEquals(SERVICE_ID, event.serviceId());

        assertEquals(CORRELATION_ID, event.correlationId());

        assertEquals(REASON, event.reason());

        assertEquals("COMPANY_SERVICE.SUSPEND", event.action());

        assertEquals(
                new CompanyServiceMaintainedAudit.ServiceState(
                        "ENABLED", 1L, 1L
                ),
                event.before()
        );

        assertEquals(
                new CompanyServiceMaintainedAudit.ServiceState(
                        "SUSPENDED", 2L, 2L
                ),
                event.after()
        );
    }

    /**
     * Test 5:
     * A stale client must not overwrite current state.
     */
    @Test
    void shouldRejectStaleVersion() {

        assertThrowsExactly(
                OptimisticLockException.class,
                () -> maintain(
                        CompanyServiceStatus.SUSPENDED,
                        2L
                )
        );

        assertEquals(
                CompanyServiceStatus.ENABLED,
                provisioning.getStatus()
        );

        verify(repository, never())
                .saveAndFlush(any(CompanyService.class));

        verifyNoInteractions(auditPort, provisioningGuard);
    }

    /**
     * Test 6:
     * An unchanged status must not cause an audit
     * or version increment.
     */
    @Test
    void shouldRejectUnchangedStatus() {

        assertThrowsExactly(
                CompanyServiceNoChangeException.class,
                () -> maintain(
                        CompanyServiceStatus.ENABLED,
                        1L
                )
        );

        assertEquals(1L, provisioning.getVersion());

        assertEquals(1L, provisioning.getEpoch());

        verify(repository, never())
                .saveAndFlush(any(CompanyService.class));

        verifyNoInteractions(auditPort, provisioningGuard);
    }

    /**
     * Test 7:
     * Current local administrator authority must be
     * enforced before accessing company resources.
     */
    @Test
    void shouldRejectUnauthorizedAdministrator() {

        doThrow(new UnauthorizedBankAdminException(
                "Bank Admin access required"
        )).when(writeAuthority)
                .requireCurrentAuthority(ACTOR);

        assertThrowsExactly(
                UnauthorizedBankAdminException.class,
                () -> maintain(
                        CompanyServiceStatus.SUSPENDED,
                        1L
                )
        );

        verifyNoInteractions(
                companyFacade,
                bankServiceRepository,
                repository,
                provisioningGuard,
                auditPort
        );
    }

    /**
     * Test 8:
     * Missing and foreign-bank companies must
     * fail before association lookup.
     */
    @Test
    void shouldRejectUnavailableCompany() {

        when(companyFacade.lockCompany(
                BANK_ID,
                COMPANY_ID
        )).thenReturn(Optional.empty());

        var failure = assertThrowsExactly(
                CompanyServicePolicyException.class,
                () -> maintain(
                        CompanyServiceStatus.SUSPENDED,
                        1L
                )
        );

        assertEquals(
                CompanyServicePolicyException.Reason.RESOURCE_NOT_FOUND,
                failure.getReason()
        );

        verifyNoInteractions(
                bankServiceRepository,
                repository,
                provisioningGuard,
                auditPort
        );
    }

    /**
     * Test 9:
     * A missing or foreign provisioning reference
     * must not reach the mutation operation.
     */
    @Test
    void shouldRejectUnavailableProvisioning() {

        when(repository.findServiceIdByProvisioningId(
                PROVISIONING_ID,
                BANK_ID,
                COMPANY_ID
        )).thenReturn(Optional.empty());

        var failure = assertThrowsExactly(
                CompanyServicePolicyException.class,
                () -> maintain(
                        CompanyServiceStatus.SUSPENDED,
                        1L
                )
        );

        assertEquals(
                CompanyServicePolicyException.Reason.RESOURCE_NOT_FOUND,
                failure.getReason()
        );

        verifyNoInteractions(
                bankServiceRepository,
                provisioningGuard,
                auditPort
        );

        verify(repository, never())
                .saveAndFlush(any(CompanyService.class));
    }

    /**
     * Test 10:
     * A restrictive suspension remains available
     * after the parent bank service is retired.
     */
    @Test
    void shouldAllowSuspensionOfRetiredBankService() {

        when(bankService.getStatus())
                .thenReturn(BankServiceStatus.RETIRED);

        var result = maintain(
                CompanyServiceStatus.SUSPENDED,
                1L
        );

        assertEquals(
                CompanyServiceStatus.SUSPENDED,
                result.status()
        );

        assertEquals(2L, result.epoch());

        verifyNoInteractions(provisioningGuard);
    }

    /**
     * Test 11:
     * A failed restoration prerequisite must prevent
     * any change to the suspended association.
     */
    @Test
    void shouldRejectRestorationWhenGuardFails() {

        establishSuspendedState();

        var failure = new CompanyServicePolicyException(
                CompanyServicePolicyException.Reason.RESOURCE_NOT_FOUND
        );

        doThrow(failure)
                .when(provisioningGuard)
                .requireRestoration(
                        ACTOR,
                        COMPANY_ID,
                        SERVICE_ID
                );

        assertSame(
                failure,
                assertThrowsExactly(
                        CompanyServicePolicyException.class,
                        () -> maintain(
                                CompanyServiceStatus.ENABLED,
                                2L
                        )
                )
        );

        assertEquals(
                CompanyServiceStatus.SUSPENDED,
                provisioning.getStatus()
        );

        assertEquals(2L, provisioning.getVersion());

        assertEquals(2L, provisioning.getEpoch());

        verify(repository, never())
                .saveAndFlush(any(CompanyService.class));

        verifyNoInteractions(auditPort);
    }

    /**
     * Test 12:
     * Mandatory audit failures must propagate.
     *
     * PostgreSQL integration tests will verify that
     * the enclosing transaction actually rolls back.
     */
    @Test
    void shouldPropagateMandatoryAuditFailure() {

        var failure = new IllegalStateException(
                "Simulated mandatory audit failure"
        );

        doThrow(failure)
                .when(auditPort)
                .appendCompanyServiceMaintenanceSuccess(
                        any(CompanyServiceMaintainedAudit.class)
                );

        assertSame(
                failure,
                assertThrowsExactly(
                        IllegalStateException.class,
                        () -> maintain(
                                CompanyServiceStatus.SUSPENDED,
                                1L
                        )
                )
        );
    }
}