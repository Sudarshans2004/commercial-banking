package com.commercialbanking.bankingservice.application;

import com.commercialbanking.audit.api.AuditPort;
import com.commercialbanking.audit.api.BankServiceCreatedAudit;

import com.commercialbanking.bank.application.BankActor;
import com.commercialbanking.bank.application.BankActorWriteAuthority;
import com.commercialbanking.bank.application.BankScopePolicy;
import com.commercialbanking.bank.application.UnauthorizedBankAdminException;

import com.commercialbanking.bankingservice.domain.BankService;
import com.commercialbanking.bankingservice.domain.BankServiceCode;
import com.commercialbanking.bankingservice.domain.BankServiceScope;
import com.commercialbanking.bankingservice.domain.BankServiceStatus;
import com.commercialbanking.bankingservice.domain.ServicePermission;

import com.commercialbanking.bankingservice.infrastructure.persistence.BankServiceRepository;
import com.commercialbanking.bankingservice.infrastructure.persistence.ServicePermissionRepository;

import com.commercialbanking.common.idempotency.CommandResult;
import com.commercialbanking.common.idempotency.CommandScope;
import com.commercialbanking.common.idempotency.IdempotencyService;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.mockito.ArgumentCaptor;

import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class BankServiceCreationServiceTest {

    private static final UUID BANK_ID =
            UUID.randomUUID();

    private static final UUID ADMIN_ID =
            UUID.randomUUID();

    private static final UUID CORRELATION_ID =
            UUID.randomUUID();

    private static final UUID PERMISSION_ID =
            UUID.randomUUID();

    private static final String KEY =
            "service-create-test-key";

    private static final BankActor ACTOR =
            new BankActor(BANK_ID, ADMIN_ID);

    private final BankServiceRepository services =
            mock(BankServiceRepository.class);

    private final ServicePermissionRepository permissions =
            mock(ServicePermissionRepository.class);

    private final BankScopePolicy bankScopePolicy =
            mock(BankScopePolicy.class);

    private final BankActorWriteAuthority writeAuthority =
            mock(BankActorWriteAuthority.class);

    private final IdempotencyService idempotencyService =
            mock(IdempotencyService.class);

    private final AuditPort auditPort =
            mock(AuditPort.class);

    private final BankServiceCreationService creationService =
            new BankServiceCreationService(
                    services,
                    permissions,
                    bankScopePolicy,
                    writeAuthority,
                    idempotencyService,
                    auditPort
            );

    @BeforeEach
    void setUp() {

        when(bankScopePolicy.resolveActor())
                .thenReturn(ACTOR);
    }

    /**
     * Simulates the shared idempotency service selecting
     * the new-command callback.
     *
     * Actual receipt synchronization and persistence
     * will be verified using PostgreSQL integration tests.
     */
    private void configureNewCommand() {

        when(idempotencyService.executeOnce(
                any(CommandScope.class),
                eq(KEY),
                any(byte[].class),
                any(),
                any(),
                any()
        )).thenAnswer(invocation -> {

            Runnable authorize =
                    invocation.getArgument(3);

            Supplier<CommandResult> execute =
                    invocation.getArgument(5);

            authorize.run();

            return execute.get();
        });
    }

    /**
     * Supplies an authoritative permission projection.
     *
     * A concrete implementation avoids nested Mockito
     * stubbing inside thenReturn().
     */
    private ServicePermissionRepository.FixedPermissionView
    fixedPermission(
            UUID id,
            String code,
            String scope
    ) {

        return new ServicePermissionRepository
                .FixedPermissionView() {

            @Override
            public UUID getPermissionId() {

                return id;
            }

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

    private BankServiceCreateCommand command() {

        return new BankServiceCreateCommand(
                BankServiceCode.BALANCE,
                "Account Balance",
                BankServiceScope.ACCOUNT,
                List.of("BALANCE.VIEW"),
                "Approved bank service configuration"
        );
    }

    /**
     * Simulates the persisted entity version for a
     * pure application service unit test.
     *
     * Actual Hibernate version initialization has
     * already been covered by persistence tests.
     */
    private void configureSuccessfulPersistence() {

        when(permissions.findFixedPermissionByCode(
                "BALANCE.VIEW"
        )).thenReturn(Optional.of(
                fixedPermission(
                        PERMISSION_ID,
                        "BALANCE.VIEW",
                        "ACCOUNT"
                )
        ));

        when(services.saveAndFlush(
                any(BankService.class)
        )).thenAnswer(invocation -> {

            BankService service =
                    invocation.getArgument(0);

            ReflectionTestUtils.setField(
                    service,
                    "version",
                    1L
            );

            return service;
        });

        when(permissions.saveAndFlush(
                any(ServicePermission.class)
        )).thenAnswer(invocation ->
                invocation.getArgument(0)
        );
    }

    /**
     * Verifies successful creation, authoritative
     * permission mapping and mandatory audit evidence.
     */
    @Test
    void shouldCreateServiceWithPermissionAndAudit() {

        configureNewCommand();
        configureSuccessfulPersistence();

        var response = creationService.create(
                command(),
                KEY,
                CORRELATION_ID
        );

        assertNotNull(response.id());

        assertEquals(
                BankServiceCode.BALANCE,
                response.serviceCode()
        );

        assertEquals(
                BankServiceStatus.ACTIVE,
                response.status()
        );

        assertEquals(
                List.of("BALANCE.VIEW"),
                response.permissions()
        );

        assertEquals(1L, response.version());

        var mappingCaptor =
                ArgumentCaptor.forClass(
                        ServicePermission.class
                );

        verify(permissions).saveAndFlush(
                mappingCaptor.capture()
        );

        var mapping = mappingCaptor.getValue();

        assertEquals(BANK_ID, mapping.getBankId());

        assertEquals(
                response.id(),
                mapping.getServiceId()
        );

        assertEquals(
                PERMISSION_ID,
                mapping.getPermissionId()
        );

        var auditCaptor =
                ArgumentCaptor.forClass(
                        BankServiceCreatedAudit.class
                );

        verify(auditPort)
                .appendBankServiceCreationSuccess(
                        auditCaptor.capture()
                );

        var audit = auditCaptor.getValue();

        assertEquals(BANK_ID, audit.bankId());

        assertEquals(
                ACTOR.actorRef(),
                audit.actorRef()
        );

        assertEquals(
                CORRELATION_ID,
                audit.correlationId()
        );

        assertEquals(
                response.id(),
                audit.serviceId()
        );

        assertEquals(
                command().reason(),
                audit.reason()
        );
    }

    /**
     * Receipt scope must originate from the authenticated
     * administrator, not from request data.
     */
    @Test
    void shouldUseTrustedCommandScopeAndDigest() {

        configureNewCommand();
        configureSuccessfulPersistence();

        var command = command();

        creationService.create(
                command,
                KEY,
                CORRELATION_ID
        );

        var scopeCaptor =
                ArgumentCaptor.forClass(
                        CommandScope.class
                );

        var digestCaptor =
                ArgumentCaptor.forClass(byte[].class);

        verify(idempotencyService).executeOnce(
                scopeCaptor.capture(),
                eq(KEY),
                digestCaptor.capture(),
                any(),
                any(),
                any()
        );

        CommandScope scope =
                scopeCaptor.getValue();

        assertEquals(BANK_ID, scope.bankId());

        assertNull(scope.companyId());

        assertEquals(
                ACTOR.actorRef(),
                scope.actorRef()
        );

        assertEquals(
                "POST /api/v1/bank/services",
                scope.route()
        );

        assertArrayEquals(
                command.bodyDigest(),
                digestCaptor.getValue()
        );
    }

    /**
     * Authorization must prevent access to repositories,
     * receipt processing and success auditing.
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
                () -> creationService.create(
                        command(),
                        KEY,
                        CORRELATION_ID
                )
        );

        verifyNoInteractions(
                services,
                permissions,
                writeAuthority,
                idempotencyService,
                auditPort
        );
    }

    /**
     * Withdrawn local administrator authority must
     * prevent the new-command callback from running.
     */
    @Test
    void shouldRejectWithdrawnWriteAuthority() {

        configureNewCommand();

        doThrow(
                new UnauthorizedBankAdminException(
                        "Current Bank Admin authority required"
                )
        ).when(writeAuthority)
                .requireCurrentAuthority(ACTOR);

        assertThrows(
                UnauthorizedBankAdminException.class,
                () -> creationService.create(
                        command(),
                        KEY,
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
     * An existing service code within the same bank
     * must prevent another service definition.
     */
    @Test
    void shouldRejectDuplicateServiceCode() {

        configureNewCommand();

        when(services.existsByBankIdAndServiceCode(
                BANK_ID,
                BankServiceCode.BALANCE
        )).thenReturn(true);

        assertThrows(
                DuplicateBankServiceException.class,
                () -> creationService.create(
                        command(),
                        KEY,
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
     * Missing fixed catalog data must fail closed.
     */
    @Test
    void shouldRejectMissingFixedPermission() {

        configureNewCommand();

        when(permissions.findFixedPermissionByCode(
                "BALANCE.VIEW"
        )).thenReturn(Optional.empty());

        assertThrows(
                BankServiceCatalogUnavailableException.class,
                () -> creationService.create(
                        command(),
                        KEY,
                        CORRELATION_ID
                )
        );

        verify(services, never())
                .saveAndFlush(any(BankService.class));

        verifyNoInteractions(auditPort);
    }

    /**
     * Incorrect authoritative permission scope must
     * prevent all service mutation.
     */
    @Test
    void shouldRejectInconsistentPermissionScope() {

        configureNewCommand();

        when(permissions.findFixedPermissionByCode(
                "BALANCE.VIEW"
        )).thenReturn(Optional.of(
                fixedPermission(
                        PERMISSION_ID,
                        "BALANCE.VIEW",
                        "COMPANY"
                )
        ));

        assertThrows(
                BankServiceCatalogUnavailableException.class,
                () -> creationService.create(
                        command(),
                        KEY,
                        CORRELATION_ID
                )
        );

        verify(services, never())
                .saveAndFlush(any(BankService.class));

        verifyNoInteractions(auditPort);
    }

    /**
     * Mandatory audit failures must propagate.
     *
     * The production transaction manager is responsible
     * for rolling back the actual database writes.
     */
    @Test
    void shouldPropagateMandatoryAuditFailure() {

        configureNewCommand();
        configureSuccessfulPersistence();

        var failure =
                new DataAccessResourceFailureException(
                        "Simulated audit persistence failure"
                );

        doThrow(failure)
                .when(auditPort)
                .appendBankServiceCreationSuccess(
                        any(BankServiceCreatedAudit.class)
                );

        var thrown = assertThrows(
                DataAccessResourceFailureException.class,
                () -> creationService.create(
                        command(),
                        KEY,
                        CORRELATION_ID
                )
        );

        assertSame(failure, thrown);
    }

    /**
     * Configures the shared idempotency service to
     * select an existing successful command receipt.
     */
    private void configureReplay(CommandResult result) {

        when(idempotencyService.executeOnce(
                any(CommandScope.class),
                eq(KEY),
                any(byte[].class),
                any(),
                any(),
                any()
        )).thenAnswer(invocation -> {

            Runnable authorize =
                    invocation.getArgument(3);

            Consumer<CommandResult> authorizeReplay =
                    invocation.getArgument(4);

            authorize.run();

            authorizeReplay.accept(result);

            return result;
        });
    }

    /**
     * An authorized replay must return the original
     * creation representation even after maintenance.
     */
    @Test
    void shouldReplayOriginalResultAfterRetirement() {

        UUID serviceId = UUID.randomUUID();

        BankService retained = mock(BankService.class);

        when(retained.getId())
                .thenReturn(serviceId);

        when(retained.getBankId())
                .thenReturn(BANK_ID);

        when(retained.getServiceCode())
                .thenReturn(BankServiceCode.BALANCE);

        when(retained.getScope())
                .thenReturn(BankServiceScope.ACCOUNT);

        when(retained.getStatus())
                .thenReturn(BankServiceStatus.RETIRED);

        when(retained.getDisplayName())
                .thenReturn("Renamed Balance Service");

        when(retained.getVersion())
                .thenReturn(3L);

        when(services.findByIdAndBankId(
                serviceId,
                BANK_ID
        )).thenReturn(Optional.of(retained));

        configureReplay(
                new CommandResult(
                        serviceId.toString(),
                        201
                )
        );

        var response = creationService.create(
                command(),
                KEY,
                CORRELATION_ID
        );

        // This is the historical creation result,
        // not the current service lifecycle state.
        assertEquals(serviceId, response.id());

        assertEquals(
                BankServiceStatus.ACTIVE,
                response.status()
        );

        assertEquals(
                "Account Balance",
                response.displayName()
        );

        assertEquals(1L, response.version());

        verify(services, never())
                .saveAndFlush(any(BankService.class));

        verifyNoInteractions(
                permissions,
                auditPort
        );
    }

    /**
     * A receipt referencing an inaccessible resource
     * must not expose a historical creation response.
     */
    @Test
    void shouldRejectReplayOutsideAuthorizedBank() {

        UUID foreignServiceId = UUID.randomUUID();

        when(services.findByIdAndBankId(
                foreignServiceId,
                BANK_ID
        )).thenReturn(Optional.empty());

        configureReplay(
                new CommandResult(
                        foreignServiceId.toString(),
                        201
                )
        );

        assertThrows(
                BankServiceCatalogUnavailableException.class,
                () -> creationService.create(
                        command(),
                        KEY,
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
     * Malformed retained result references indicate
     * inconsistent receipt data and must fail closed.
     */
    @Test
    void shouldRejectMalformedReceiptResult() {

        configureReplay(
                new CommandResult(
                        "invalid-service-reference",
                        201
                )
        );

        assertThrows(
                BankServiceCatalogUnavailableException.class,
                () -> creationService.create(
                        command(),
                        KEY,
                        CORRELATION_ID
                )
        );

        verifyNoInteractions(
                services,
                permissions,
                auditPort
        );
    }
}