package com.commercialbanking.bankingservice.application;

import com.commercialbanking.audit.api.AuditPort;
import com.commercialbanking.audit.api.CompanyServiceCreatedAudit;

import com.commercialbanking.bank.application.BankActor;
import com.commercialbanking.bank.application.BankActorWriteAuthority;
import com.commercialbanking.bank.application.BankScopePolicy;
import com.commercialbanking.bank.application.CompanyProvisioningFacade;
import com.commercialbanking.bank.application.UnauthorizedBankAdminException;

import com.commercialbanking.bankingservice.domain.CompanyService;
import com.commercialbanking.bankingservice.domain.CompanyServiceStatus;
import com.commercialbanking.bankingservice.domain.policy.CompanyServicePolicyException;

import com.commercialbanking.bankingservice.infrastructure.persistence.CompanyServiceRepository;

import com.commercialbanking.common.idempotency.CommandDigests;
import com.commercialbanking.common.idempotency.CommandResult;
import com.commercialbanking.common.idempotency.CommandScope;
import com.commercialbanking.common.idempotency.IdempotencyService;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CompanyServiceCreationServiceTest {

    private static final UUID BANK_ID =
            UUID.randomUUID();

    private static final UUID ADMIN_ID =
            UUID.randomUUID();

    private static final UUID COMPANY_ID =
            UUID.randomUUID();

    private static final UUID SERVICE_ID =
            UUID.randomUUID();

    private static final UUID PROVISIONING_ID =
            UUID.randomUUID();

    private static final UUID CORRELATION_ID =
            UUID.randomUUID();

    private static final String KEY =
            "company-service-test-001";

    private static final String REASON =
            "Approved statements provisioning";

    private static final BankActor ACTOR =
            new BankActor(BANK_ID, ADMIN_ID);

    private static final CompanyServiceProvisioningCommand COMMAND =
            new CompanyServiceProvisioningCommand(
                    SERVICE_ID,
                    REASON
            );

    private BankScopePolicy bankScopePolicy;

    private BankActorWriteAuthority writeAuthority;

    private CompanyProvisioningFacade companyFacade;

    private CompanyServiceProvisioningGuard provisioningGuard;

    private CompanyServiceRepository repository;

    private AuditPort auditPort;

    private IdempotencyService idempotencyService;

    private CompanyServiceCreationService creationService;

    @BeforeEach
    void setUp() {

        bankScopePolicy =
                mock(BankScopePolicy.class);

        writeAuthority =
                mock(BankActorWriteAuthority.class);

        companyFacade =
                mock(CompanyProvisioningFacade.class);

        provisioningGuard =
                mock(CompanyServiceProvisioningGuard.class);

        repository =
                mock(CompanyServiceRepository.class);

        auditPort =
                mock(AuditPort.class);

        idempotencyService =
                mock(IdempotencyService.class);

        creationService = new CompanyServiceCreationService(
                bankScopePolicy,
                writeAuthority,
                companyFacade,
                provisioningGuard,
                repository,
                auditPort,
                idempotencyService
        );

        when(bankScopePolicy.resolveActor())
                .thenReturn(ACTOR);

        when(companyFacade.existsCompany(
                BANK_ID,
                COMPANY_ID
        )).thenReturn(true);

        var companySnapshot =
                new CompanyProvisioningFacade.CompanySnapshot(
                        COMPANY_ID,
                        BANK_ID,
                        "ACTIVE"
                );

        when(companyFacade.lockCompany(
                BANK_ID,
                COMPANY_ID
        )).thenReturn(Optional.of(companySnapshot));

        stubNewCommand();
    }

    /**
     * Simulates the existing receipt service's new-command
     * callbacks without replacing production receipt logic.
     *
     * Actual command serialization, receipt persistence
     * and transactional rollback are integration-test concerns.
     */
    private void stubNewCommand() {

        when(idempotencyService.executeOnce(
                any(CommandScope.class),
                anyString(),
                any(byte[].class),
                any(),
                any(),
                any()
        )).thenAnswer(invocation -> {

            Runnable authorizeCommand =
                    invocation.getArgument(3);

            Supplier<CommandResult> executeAndAudit =
                    invocation.getArgument(5);

            authorizeCommand.run();

            // Production service reauthorizes after locking.
            authorizeCommand.run();

            return executeAndAudit.get();
        });
    }

    /**
     * Simulates an already committed receipt.
     *
     * The new-command supplier must not execute.
     */
    private void stubReplay(CommandResult result) {

        when(idempotencyService.executeOnce(
                any(CommandScope.class),
                anyString(),
                any(byte[].class),
                any(),
                any(),
                any()
        )).thenAnswer(invocation -> {

            Runnable authorizeCommand =
                    invocation.getArgument(3);

            Consumer<CommandResult> authorizeReplay =
                    invocation.getArgument(4);

            authorizeCommand.run();
            authorizeCommand.run();

            authorizeReplay.accept(result);

            return result;
        });
    }

    /**
     * Simulate Hibernate's initialization of the
     * optimistic-lock version during persistence.
     */
    private void stubSuccessfulPersistence() {

        when(repository.saveAndFlush(
                any(CompanyService.class)
        )).thenAnswer(invocation -> {

            CompanyService saved =
                    invocation.getArgument(0);

            ReflectionTestUtils.setField(
                    saved,
                    "version",
                    1L
            );

            /*
             * Make the persisted association available
             * for the final scoped result verification.
             */
            when(repository.findByIdAndBankIdAndCompanyId(
                    saved.getId(),
                    BANK_ID,
                    COMPANY_ID
            )).thenReturn(Optional.of(saved));

            return saved;
        });
    }

    private CompanyService retainedAssociation(
            UUID serviceId
    ) {

        CompanyService record = CompanyService.create(
                PROVISIONING_ID,
                BANK_ID,
                COMPANY_ID,
                serviceId,
                ACTOR.actorRef(),
                REASON,
                Instant.parse("2026-12-11T09:00:00Z")
        );

        ReflectionTestUtils.setField(
                record,
                "version",
                1L
        );

        return record;
    }

    private CompanyServiceCreationResult create() {

        return creationService.create(
                COMPANY_ID,
                COMMAND,
                KEY,
                CORRELATION_ID
        );
    }

    /**
     * Test 1:
     * Valid provisioning creates one association
     * with the correct initial status and generation.
     */
    @Test
    void shouldCreateCompanyService() {

        stubSuccessfulPersistence();

        var result = create();

        assertNotNull(result.id());

        assertEquals(COMPANY_ID, result.companyId());
        assertEquals(SERVICE_ID, result.serviceId());

        assertEquals(
                CompanyServiceStatus.ENABLED,
                result.status()
        );

        assertEquals(1L, result.version());
        assertEquals(1L, result.epoch());

        verify(provisioningGuard)
                .requireNewProvisioning(
                        ACTOR,
                        COMPANY_ID,
                        SERVICE_ID
                );

        verify(repository)
                .saveAndFlush(any(CompanyService.class));

        verify(auditPort)
                .appendCompanyServiceCreationSuccess(
                        any(CompanyServiceCreatedAudit.class)
                );
    }

    /**
     * Test 2:
     * Receipts must be scoped by trusted bank,
     * target company, actor and route.
     */
    @Test
    void shouldUseTenantScopedProductionReceipt() {

        stubSuccessfulPersistence();

        create();

        var expectedScope = new CommandScope(
                BANK_ID,
                COMPANY_ID,
                ACTOR.actorRef(),
                "POST /api/v1/bank/companies/{companyId}/services"
        );

        verify(idempotencyService).executeOnce(
                eq(expectedScope),
                eq(KEY),
                any(byte[].class),
                any(),
                any(),
                any()
        );
    }

    /**
     * Test 3:
     * Fingerprint must include the target service
     * and original audit justification.
     */
    @Test
    void shouldUseCanonicalCommandDigest() {

        stubSuccessfulPersistence();

        create();

        ArgumentCaptor<byte[]> digestCaptor =
                ArgumentCaptor.forClass(byte[].class);

        verify(idempotencyService).executeOnce(
                any(CommandScope.class),
                eq(KEY),
                digestCaptor.capture(),
                any(),
                any(),
                any()
        );

        byte[] expected = CommandDigests.bodyDigest(
                "company-service.create.v1",
                COMPANY_ID.toString(),
                SERVICE_ID.toString(),
                REASON
        );

        assertEquals(
                32,
                digestCaptor.getValue().length
        );

        assertArrayEquals(
                expected,
                digestCaptor.getValue()
        );
    }

    /**
     * Test 4:
     * Guard validation must precede insertion.
     *
     * The entity must be flushed before success auditing.
     */
    @Test
    void shouldValidatePersistAndAuditInOrder() {

        stubSuccessfulPersistence();

        create();

        InOrder order = inOrder(
                provisioningGuard,
                repository,
                auditPort
        );

        order.verify(provisioningGuard)
                .requireNewProvisioning(
                        ACTOR,
                        COMPANY_ID,
                        SERVICE_ID
                );

        order.verify(repository)
                .saveAndFlush(
                        any(CompanyService.class)
                );

        order.verify(auditPort)
                .appendCompanyServiceCreationSuccess(
                        any(CompanyServiceCreatedAudit.class)
                );
    }

    /**
     * Test 5:
     * Audit target must be the newly created association,
     * not the original bank-wide service definition.
     */
    @Test
    void shouldWriteCorrectProvisioningAudit() {

        stubSuccessfulPersistence();

        var result = create();

        ArgumentCaptor<CompanyServiceCreatedAudit> captor =
                ArgumentCaptor.forClass(
                        CompanyServiceCreatedAudit.class
                );

        verify(auditPort)
                .appendCompanyServiceCreationSuccess(
                        captor.capture()
                );

        CompanyServiceCreatedAudit audit =
                captor.getValue();

        assertEquals(BANK_ID, audit.bankId());
        assertEquals(COMPANY_ID, audit.companyId());
        assertEquals(ACTOR.actorRef(), audit.actorRef());

        assertEquals(
                result.id(),
                audit.companyServiceId()
        );

        assertEquals(SERVICE_ID, audit.serviceId());

        assertEquals(
                CORRELATION_ID,
                audit.correlationId()
        );

        assertEquals(REASON, audit.reason());
        assertEquals("ENABLED", audit.status());
        assertEquals(1L, audit.version());
        assertEquals(1L, audit.epoch());

        assertNotNull(audit.eventAt());
    }

    /**
     * Test 6:
     * Reject an unauthorized administrator before
     * company or provisioning resource access.
     */
    @Test
    void shouldRejectUnauthorizedAdministrator() {

        doThrow(
                new UnauthorizedBankAdminException(
                        "Bank Admin access required"
                )
        ).when(writeAuthority)
                .requireCurrentAuthority(ACTOR);

        assertThrowsExactly(
                UnauthorizedBankAdminException.class,
                this::create
        );

        verifyNoInteractions(
                companyFacade,
                provisioningGuard,
                repository,
                auditPort
        );
    }

    /**
     * Test 7:
     * A missing or foreign-bank company must not
     * reach the provisioning mutation.
     */
    @Test
    void shouldRejectUnavailableCompany() {

        when(companyFacade.existsCompany(
                BANK_ID,
                COMPANY_ID
        )).thenReturn(false);

        var failure = assertThrowsExactly(
                CompanyServicePolicyException.class,
                this::create
        );

        assertEquals(
                CompanyServicePolicyException
                        .Reason.RESOURCE_NOT_FOUND,
                failure.getReason()
        );

        verifyNoInteractions(
                provisioningGuard,
                repository,
                auditPort
        );
    }

    /**
     * Test 8:
     * An existing company/service association cannot
     * be created again using a different command key.
     */
    @Test
    void shouldRejectDuplicateProvisioning() {

        doThrow(
                new CompanyServicePolicyException(
                        CompanyServicePolicyException
                                .Reason.DUPLICATE_PROVISIONING
                )
        ).when(provisioningGuard)
                .requireNewProvisioning(
                        ACTOR,
                        COMPANY_ID,
                        SERVICE_ID
                );

        var failure = assertThrowsExactly(
                CompanyServicePolicyException.class,
                this::create
        );

        assertEquals(
                CompanyServicePolicyException
                        .Reason.DUPLICATE_PROVISIONING,
                failure.getReason()
        );

        verifyNoInteractions(repository, auditPort);
    }

    /**
     * Test 9:
     * Persistence failure must not produce
     * a successful creation audit.
     */
    @Test
    void shouldPropagatePersistenceFailure() {

        var failure = new DataIntegrityViolationException(
                "Simulated database failure"
        );

        when(repository.saveAndFlush(
                any(CompanyService.class)
        )).thenThrow(failure);

        assertSame(
                failure,
                assertThrowsExactly(
                        DataIntegrityViolationException.class,
                        this::create
                )
        );

        verifyNoInteractions(auditPort);
    }

    /**
     * Test 10:
     * Audit failure must propagate instead of
     * completing the successful command result.
     *
     * Real rollback is verified in PostgreSQL tests.
     */
    @Test
    void shouldPropagateMandatoryAuditFailure() {

        stubSuccessfulPersistence();

        var failure = new IllegalStateException(
                "Simulated mandatory audit failure"
        );

        doThrow(failure)
                .when(auditPort)
                .appendCompanyServiceCreationSuccess(
                        any(CompanyServiceCreatedAudit.class)
                );

        assertSame(
                failure,
                assertThrowsExactly(
                        IllegalStateException.class,
                        this::create
                )
        );

        verify(repository, never())
                .findByIdAndBankIdAndCompanyId(
                        any(UUID.class),
                        any(UUID.class),
                        any(UUID.class)
                );
    }

    /**
     * Test 11:
     * An authorized replay returns the same
     * original resource without a second mutation.
     */
    @Test
    void shouldReplayOriginalCreationResult() {

        CompanyService retained =
                retainedAssociation(SERVICE_ID);

        when(repository.findByIdAndBankIdAndCompanyId(
                PROVISIONING_ID,
                BANK_ID,
                COMPANY_ID
        )).thenReturn(Optional.of(retained));

        stubReplay(
                new CommandResult(
                        PROVISIONING_ID.toString(),
                        201
                )
        );

        var result = create();

        assertEquals(PROVISIONING_ID, result.id());
        assertEquals(COMPANY_ID, result.companyId());
        assertEquals(SERVICE_ID, result.serviceId());

        assertEquals(
                CompanyServiceStatus.ENABLED,
                result.status()
        );

        assertEquals(1L, result.version());
        assertEquals(1L, result.epoch());

        verifyNoInteractions(
                provisioningGuard,
                auditPort
        );

        verify(repository, never())
                .saveAndFlush(any(CompanyService.class));
    }

    /**
     * Test 12:
     * Historical replay must not reactivate
     * a subsequently suspended association.
     */
    @Test
    void shouldReplayWithoutRestoringSuspendedService() {

        CompanyService retained =
                retainedAssociation(SERVICE_ID);

        retained.suspend(
                "Approved test suspension",
                Instant.parse("2026-12-11T10:00:00Z")
        );

        ReflectionTestUtils.setField(
                retained,
                "version",
                2L
        );

        when(repository.findByIdAndBankIdAndCompanyId(
                PROVISIONING_ID,
                BANK_ID,
                COMPANY_ID
        )).thenReturn(Optional.of(retained));

        stubReplay(
                new CommandResult(
                        PROVISIONING_ID.toString(),
                        201
                )
        );

        var result = create();

        // Original historical creation response.
        assertEquals(
                CompanyServiceStatus.ENABLED,
                result.status()
        );

        assertEquals(1L, result.version());

        // Actual persisted state remains suspended.
        assertEquals(
                CompanyServiceStatus.SUSPENDED,
                retained.getStatus()
        );

        assertEquals(2L, retained.getVersion());
        assertEquals(2L, retained.getEpoch());

        verifyNoInteractions(
                provisioningGuard,
                auditPort
        );

        verify(repository, never())
                .saveAndFlush(any(CompanyService.class));
    }

    /**
     * Test 13:
     * A previously successful command is not permission
     * to bypass current administrator authorization.
     */
    @Test
    void shouldRejectReplayAfterAuthorityWithdrawal() {

        stubReplay(
                new CommandResult(
                        PROVISIONING_ID.toString(),
                        201
                )
        );

        doThrow(
                new UnauthorizedBankAdminException(
                        "Bank Admin access required"
                )
        ).when(writeAuthority)
                .requireCurrentAuthority(ACTOR);

        assertThrowsExactly(
                UnauthorizedBankAdminException.class,
                this::create
        );

        verifyNoInteractions(
                companyFacade,
                provisioningGuard,
                repository,
                auditPort
        );
    }

    /**
     * Test 14:
     * Reject malformed retained resource references
     * before performing a repository lookup.
     */
    @Test
    void shouldRejectMalformedReceiptReference() {

        stubReplay(
                new CommandResult(
                        "invalid-uuid",
                        201
                )
        );

        assertThrowsExactly(
                IllegalStateException.class,
                this::create
        );

        verifyNoInteractions(
                repository,
                provisioningGuard,
                auditPort
        );
    }

    /**
     * Test 15:
     * Reject a receipt whose status does not represent
     * the expected successful creation contract.
     */
    @Test
    void shouldRejectInvalidReceiptStatus() {

        stubReplay(
                new CommandResult(
                        PROVISIONING_ID.toString(),
                        200
                )
        );

        assertThrowsExactly(
                IllegalStateException.class,
                this::create
        );

        verifyNoInteractions(
                repository,
                provisioningGuard,
                auditPort
        );
    }

    /**
     * Test 16:
     * Never return a retained association that cannot
     * be resolved within the authorized company.
     */
    @Test
    void shouldRejectUnavailableRetainedAssociation() {

        when(repository.findByIdAndBankIdAndCompanyId(
                PROVISIONING_ID,
                BANK_ID,
                COMPANY_ID
        )).thenReturn(Optional.empty());

        stubReplay(
                new CommandResult(
                        PROVISIONING_ID.toString(),
                        201
                )
        );

        var failure = assertThrowsExactly(
                CompanyServicePolicyException.class,
                this::create
        );

        assertEquals(
                CompanyServicePolicyException
                        .Reason.RESOURCE_NOT_FOUND,
                failure.getReason()
        );

        verifyNoInteractions(
                provisioningGuard,
                auditPort
        );
    }

    /**
     * Test 17:
     * The retained association must refer to the exact
     * bank service included in the command fingerprint.
     */
    @Test
    void shouldRejectMismatchedRetainedService() {

        CompanyService retained =
                retainedAssociation(UUID.randomUUID());

        when(repository.findByIdAndBankIdAndCompanyId(
                PROVISIONING_ID,
                BANK_ID,
                COMPANY_ID
        )).thenReturn(Optional.of(retained));

        stubReplay(
                new CommandResult(
                        PROVISIONING_ID.toString(),
                        201
                )
        );

        assertThrowsExactly(
                IllegalStateException.class,
                this::create
        );

        verifyNoInteractions(
                provisioningGuard,
                auditPort
        );

        verify(repository, never())
                .saveAndFlush(any(CompanyService.class));
    }
}