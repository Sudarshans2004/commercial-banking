package com.commercialbanking.bankingservice.application;

import com.commercialbanking.bank.application.BankActor;
import com.commercialbanking.bank.application.BankActorWriteAuthority;
import com.commercialbanking.bank.application.CompanyProvisioningFacade;
import com.commercialbanking.bank.application.UnauthorizedBankAdminException;

import com.commercialbanking.bankingservice.domain.BankService;
import com.commercialbanking.bankingservice.domain.BankServiceCode;
import com.commercialbanking.bankingservice.domain.BankServiceScope;
import com.commercialbanking.bankingservice.domain.BankServiceStatus;
import com.commercialbanking.bankingservice.domain.CompanyService;

import com.commercialbanking.bankingservice.domain.policy.CompanyServicePolicyException;
import com.commercialbanking.bankingservice.domain.policy.CompanyServiceProvisioningPolicy;

import com.commercialbanking.bankingservice.infrastructure.persistence.BankServiceRepository;
import com.commercialbanking.bankingservice.infrastructure.persistence.CompanyServiceRepository;
import com.commercialbanking.bankingservice.infrastructure.persistence.ServicePermissionRepository;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import org.mockito.InOrder;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import static com.commercialbanking.bankingservice.domain.policy
        .CompanyServicePolicyException.Reason;

class CompanyServiceProvisioningGuardTest {

    private static final UUID BANK_ID =
            UUID.randomUUID();

    private static final UUID ADMIN_ID =
            UUID.randomUUID();

    private static final UUID COMPANY_ID =
            UUID.randomUUID();

    private static final UUID SERVICE_ID =
            UUID.randomUUID();

    private static final UUID FOREIGN_BANK_ID =
            UUID.randomUUID();

    private static final BankActor ACTOR =
            new BankActor(BANK_ID, ADMIN_ID);

    private BankActorWriteAuthority writeAuthority;

    private CompanyProvisioningFacade companyFacade;

    private BankServiceRepository bankServiceRepository;

    private CompanyServiceRepository companyServiceRepository;

    private ServicePermissionRepository permissionRepository;

    private CompanyServiceProvisioningGuard guard;

    private BankService service;

    @BeforeEach
    void setUp() {

        writeAuthority =
                mock(BankActorWriteAuthority.class);

        companyFacade =
                mock(CompanyProvisioningFacade.class);

        bankServiceRepository =
                mock(BankServiceRepository.class);

        companyServiceRepository =
                mock(CompanyServiceRepository.class);

        permissionRepository =
                mock(ServicePermissionRepository.class);

        service = mock(BankService.class);

        /*
         * Use the actual domain policy.
         * Business validation is not mocked.
         */
        guard = new CompanyServiceProvisioningGuard(
                writeAuthority,
                companyFacade,
                bankServiceRepository,
                companyServiceRepository,
                permissionRepository,
                new CompanyServiceProvisioningPolicy()
        );

        stubCompany("ACTIVE", BANK_ID);

        when(service.getId())
                .thenReturn(SERVICE_ID);

        when(service.getBankId())
                .thenReturn(BANK_ID);

        when(service.getServiceCode())
                .thenReturn(BankServiceCode.STATEMENTS);

        when(service.getScope())
                .thenReturn(BankServiceScope.ACCOUNT);

        when(service.getStatus())
                .thenReturn(BankServiceStatus.ACTIVE);

        when(bankServiceRepository.lockByIdAndBankId(
                SERVICE_ID,
                BANK_ID
        )).thenReturn(Optional.of(service));

        when(companyServiceRepository
                .findByBankIdAndCompanyIdAndServiceId(
                        BANK_ID,
                        COMPANY_ID,
                        SERVICE_ID
                )).thenReturn(Optional.empty());
        // Initialize permission mocks before repository stubbing.
        stubPermissions(
                permission("STATEMENTS.VIEW", "ACCOUNT"),
                permission("STATEMENTS.DOWNLOAD", "ACCOUNT")
        );
    }

    private void stubCompany(
            String digitalStatus,
            UUID bankId
    ) {

        when(companyFacade.lockCompany(
                BANK_ID,
                COMPANY_ID
        )).thenReturn(Optional.of(
                new CompanyProvisioningFacade.CompanySnapshot(
                        COMPANY_ID,
                        bankId,
                        digitalStatus
                )
        ));
    }

    private ServicePermissionRepository.PermissionView permission(
            String code,
            String scope
    ) {

        var view = mock(
                ServicePermissionRepository.PermissionView.class
        );

        when(view.getPermissionCode())
                .thenReturn(code);

        when(view.getPermissionScope())
                .thenReturn(scope);

        return view;
    }

    private BankService validate() {

        return guard.requireNewProvisioning(
                ACTOR,
                COMPANY_ID,
                SERVICE_ID
        );
    }

    private void assertRejected(Reason expected) {

        var failure = assertThrowsExactly(
                CompanyServicePolicyException.class,
                this::validate
        );

        assertEquals(expected, failure.getReason());
    }

    // ==================================================
    // Successful validation and lock ordering
    // ==================================================

    /**
     * FR-008:
     * Both pending and active companies can receive
     * new service provisioning.
     *
     * Verify the intended dependency invocation order.
     */
    @ParameterizedTest
    @ValueSource(strings = {"PENDING", "ACTIVE"})
    void shouldValidateInRequiredLockOrder(
            String companyStatus
    ) {

        stubCompany(companyStatus, BANK_ID);

        assertSame(service, validate());

        InOrder order = inOrder(
                writeAuthority,
                companyFacade,
                bankServiceRepository,
                companyServiceRepository,
                permissionRepository
        );

        order.verify(writeAuthority)
                .requireCurrentAuthority(ACTOR);

        order.verify(companyFacade)
                .lockCompany(BANK_ID, COMPANY_ID);

        order.verify(bankServiceRepository)
                .lockByIdAndBankId(
                        SERVICE_ID,
                        BANK_ID
                );

        order.verify(companyServiceRepository)
                .findByBankIdAndCompanyIdAndServiceId(
                        BANK_ID,
                        COMPANY_ID,
                        SERVICE_ID
                );

        order.verify(permissionRepository)
                .findPermissionViews(
                        SERVICE_ID,
                        BANK_ID
                );

        order.verifyNoMoreInteractions();

        // The guard must not persist provisioning itself.
        verify(companyServiceRepository, never())
                .saveAndFlush(any(CompanyService.class));
    }

    // ==================================================
    // Authorization and resource ownership
    // ==================================================

    /**
     * Unauthorized callers must be rejected before
     * any company or service information is accessed.
     */
    @Test
    void shouldRejectUnauthorizedAdministratorFirst() {

        doThrow(
                new UnauthorizedBankAdminException(
                        "Bank Admin access required"
                )
        ).when(writeAuthority)
                .requireCurrentAuthority(ACTOR);

        assertThrowsExactly(
                UnauthorizedBankAdminException.class,
                this::validate
        );

        verifyNoInteractions(
                companyFacade,
                bankServiceRepository,
                companyServiceRepository,
                permissionRepository
        );
    }

    /**
     * Missing or foreign companies are represented
     * by the same resource-not-found result.
     */
    @Test
    void shouldRejectMissingCompanyBeforeServiceLookup() {

        when(companyFacade.lockCompany(
                BANK_ID,
                COMPANY_ID
        )).thenReturn(Optional.empty());

        assertRejected(Reason.RESOURCE_NOT_FOUND);

        verifyNoInteractions(
                bankServiceRepository,
                companyServiceRepository,
                permissionRepository
        );
    }

    @Test
    void shouldRejectMissingBankService() {

        when(bankServiceRepository.lockByIdAndBankId(
                SERVICE_ID,
                BANK_ID
        )).thenReturn(Optional.empty());

        assertRejected(Reason.RESOURCE_NOT_FOUND);

        verifyNoInteractions(
                companyServiceRepository,
                permissionRepository
        );
    }

    /**
     * Defense in depth against an incorrect
     * cross-module company lookup result.
     */
    @Test
    void shouldRejectForeignCompanySnapshot() {

        stubCompany("ACTIVE", FOREIGN_BANK_ID);

        assertRejected(Reason.RESOURCE_NOT_FOUND);

        verifyNoInteractions(permissionRepository);
    }

    @Test
    void shouldRejectForeignBankService() {

        when(service.getBankId())
                .thenReturn(FOREIGN_BANK_ID);

        assertRejected(Reason.RESOURCE_NOT_FOUND);

        verifyNoInteractions(permissionRepository);
    }

    // ==================================================
    // Provisioning business rules
    // ==================================================

    @Test
    void shouldRejectDuplicateProvisioning() {

        when(companyServiceRepository
                .findByBankIdAndCompanyIdAndServiceId(
                        BANK_ID,
                        COMPANY_ID,
                        SERVICE_ID
                )).thenReturn(Optional.of(
                mock(CompanyService.class)
        ));

        assertRejected(Reason.DUPLICATE_PROVISIONING);

        verifyNoInteractions(permissionRepository);
    }

    @Test
    void shouldRejectSuspendedCompany() {

        stubCompany("SUSPENDED", BANK_ID);

        assertRejected(Reason.INVALID_COMPANY_STATUS);

        verifyNoInteractions(permissionRepository);
    }

    @Test
    void shouldRejectRetiredBankService() {

        when(service.getStatus())
                .thenReturn(BankServiceStatus.RETIRED);

        assertRejected(Reason.INACTIVE_BANK_SERVICE);

        verifyNoInteractions(permissionRepository);
    }

    // ==================================================
    // Stored service permission integrity
    // ==================================================

    /**
     * Missing required service actions indicate
     * inconsistent internal configuration.
     */
    @Test
    void shouldRejectIncompletePermissionMappings() {

        stubPermissions(
                permission("STATEMENTS.VIEW", "ACCOUNT")
        );

        assertThrowsExactly(
                IllegalStateException.class,
                this::validate
        );
    }

    /**
     * The permission scope must agree with
     * the approved bank service scope.
     */
    @Test
    void shouldRejectIncorrectPermissionScope() {

        stubPermissions(
                permission("STATEMENTS.VIEW", "COMPANY"),
                permission("STATEMENTS.DOWNLOAD", "ACCOUNT")
        );

        assertThrowsExactly(
                IllegalStateException.class,
                this::validate
        );
    }

    /**
     * Duplicate records must not be silently
     * collapsed during permission validation.
     */
    @Test
    void shouldRejectDuplicatePermissionMappings() {

        stubPermissions(
                permission("STATEMENTS.VIEW", "ACCOUNT"),
                permission("STATEMENTS.VIEW", "ACCOUNT"),
                permission("STATEMENTS.DOWNLOAD", "ACCOUNT")
        );

        assertThrowsExactly(
                IllegalStateException.class,
                this::validate
        );
    }
    /**
     * Reject actions belonging to unrelated services,
     * even when their scope is ACCOUNT.
     */
    @Test
    void shouldRejectUnapprovedPermissionAction() {

        stubPermissions(
                permission("STATEMENTS.VIEW", "ACCOUNT"),
                permission("STATEMENTS.DOWNLOAD", "ACCOUNT"),
                permission("BALANCE.VIEW", "ACCOUNT")
        );

        assertThrowsExactly(
                IllegalStateException.class,
                this::validate
        );
    }
    /**
     * Configure permission mappings after their mocks have
     * been completely initialized.
     *
     * Prevents nested Mockito stubbing.
     */
    private void stubPermissions(
            ServicePermissionRepository.PermissionView... permissions
    ) {

        when(permissionRepository.findPermissionViews(
                SERVICE_ID,
                BANK_ID
        )).thenReturn(List.of(permissions));
    }
}