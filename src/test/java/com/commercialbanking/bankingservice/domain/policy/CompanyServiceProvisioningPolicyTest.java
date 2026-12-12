package com.commercialbanking.bankingservice.domain.policy;

import com.commercialbanking.bankingservice.domain.BankService;
import com.commercialbanking.bankingservice.domain.BankServiceScope;
import com.commercialbanking.bankingservice.domain.BankServiceStatus;

import com.commercialbanking.bankingservice.domain.policy
        .CompanyServiceProvisioningPolicy.CompanyParent;

import com.commercialbanking.bankingservice.domain.policy
        .CompanyServicePolicyException.Reason;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CompanyServiceProvisioningPolicyTest {

    private static final UUID BANK_ID =
            UUID.randomUUID();

    private static final UUID COMPANY_ID =
            UUID.randomUUID();

    private static final UUID SERVICE_ID =
            UUID.randomUUID();

    private static final UUID FOREIGN_BANK_ID =
            UUID.randomUUID();

    private final CompanyServiceProvisioningPolicy policy =
            new CompanyServiceProvisioningPolicy();

    private BankService service;

    @BeforeEach
    void setUp() {

        service = mock(BankService.class);

        when(service.getId())
                .thenReturn(SERVICE_ID);

        when(service.getBankId())
                .thenReturn(BANK_ID);

        when(service.getScope())
                .thenReturn(BankServiceScope.ACCOUNT);

        when(service.getStatus())
                .thenReturn(BankServiceStatus.ACTIVE);
    }

    private CompanyParent company(String status) {

        return new CompanyParent(
                COMPANY_ID,
                BANK_ID,
                status
        );
    }

    private void validate(
            CompanyParent company,
            BankService bankService,
            boolean alreadyProvisioned
    ) {

        policy.validateNewProvisioning(
                BANK_ID,
                COMPANY_ID,
                SERVICE_ID,
                company,
                bankService,
                alreadyProvisioned
        );
    }

    private void assertRejected(
            Reason expected,
            CompanyParent company,
            BankService bankService,
            boolean alreadyProvisioned
    ) {

        var failure = assertThrowsExactly(
                CompanyServicePolicyException.class,
                () -> validate(
                        company,
                        bankService,
                        alreadyProvisioned
                )
        );

        assertEquals(expected, failure.getReason());
    }

    /**
     * FR-008 permits provisioning during onboarding
     * and for already activated companies.
     */
    @ParameterizedTest
    @ValueSource(strings = {"PENDING", "ACTIVE"})
    void shouldAllowProvisionableCompany(String status) {

        assertDoesNotThrow(
                () -> validate(
                        company(status),
                        service,
                        false
                )
        );
    }

    /**
     * Never enable a service for a company outside
     * the allowed digital lifecycle states.
     */
    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {
            "SUSPENDED",
            "DEACTIVATED",
            "CLOSED",
            "UNKNOWN"
    })
    void shouldRejectInvalidCompanyStatus(String status) {

        assertRejected(
                Reason.INVALID_COMPANY_STATUS,
                company(status),
                service,
                false
        );
    }

    @Test
    void shouldRejectMissingCompany() {

        assertRejected(
                Reason.RESOURCE_NOT_FOUND,
                null,
                service,
                false
        );
    }

    @Test
    void shouldRejectMissingBankService() {

        assertRejected(
                Reason.RESOURCE_NOT_FOUND,
                company("ACTIVE"),
                null,
                false
        );
    }

    /**
     * Tenant ownership takes precedence over
     * lifecycle validation.
     */
    @Test
    void shouldConcealForeignBankCompany() {

        var foreignCompany = new CompanyParent(
                COMPANY_ID,
                FOREIGN_BANK_ID,
                "SUSPENDED"
        );

        assertRejected(
                Reason.RESOURCE_NOT_FOUND,
                foreignCompany,
                service,
                false
        );

        // Do not inspect the service lifecycle.
        verify(service, never()).getStatus();
    }

    @Test
    void shouldConcealForeignBankService() {

        when(service.getBankId())
                .thenReturn(FOREIGN_BANK_ID);

        assertRejected(
                Reason.RESOURCE_NOT_FOUND,
                company("ACTIVE"),
                service,
                false
        );

        verify(service, never()).getStatus();
    }

    /**
     * Defense in depth: repository results must match
     * the exact resource requested by the caller.
     */
    @Test
    void shouldRejectMismatchedCompanyId() {

        var mismatchedCompany = new CompanyParent(
                UUID.randomUUID(),
                BANK_ID,
                "ACTIVE"
        );

        assertRejected(
                Reason.RESOURCE_NOT_FOUND,
                mismatchedCompany,
                service,
                false
        );
    }

    @Test
    void shouldRejectMismatchedServiceId() {

        when(service.getId())
                .thenReturn(UUID.randomUUID());

        assertRejected(
                Reason.RESOURCE_NOT_FOUND,
                company("ACTIVE"),
                service,
                false
        );
    }

    @Test
    void shouldRejectRetiredBankService() {

        when(service.getStatus())
                .thenReturn(BankServiceStatus.RETIRED);

        assertRejected(
                Reason.INACTIVE_BANK_SERVICE,
                company("ACTIVE"),
                service,
                false
        );
    }

    @Test
    void shouldRejectMissingBankServiceStatus() {

        when(service.getStatus()).thenReturn(null);

        assertRejected(
                Reason.INACTIVE_BANK_SERVICE,
                company("ACTIVE"),
                service,
                false
        );
    }

    /**
     * Release 1.0 is restricted to the approved
     * account-scoped service catalog.
     */
    @Test
    void shouldRejectUnsupportedCompanyScope() {

        when(service.getScope())
                .thenReturn(BankServiceScope.COMPANY);

        assertRejected(
                Reason.UNSUPPORTED_SERVICE_SCOPE,
                company("ACTIVE"),
                service,
                false
        );
    }

    @Test
    void shouldRejectMissingServiceScope() {

        when(service.getScope()).thenReturn(null);

        assertRejected(
                Reason.UNSUPPORTED_SERVICE_SCOPE,
                company("ACTIVE"),
                service,
                false
        );
    }

    /**
     * Existing provisioning must be maintained,
     * not replaced by a second association.
     */
    @Test
    void shouldRejectDuplicateProvisioning() {

        assertRejected(
                Reason.DUPLICATE_PROVISIONING,
                company("ACTIVE"),
                service,
                true
        );
    }

    /**
     * Restoration reuses parent validation without
     * treating the existing association as a duplicate.
     */
    @Test
    void shouldAllowRestorationParentValidation() {

        assertDoesNotThrow(
                () -> policy.validateEnablement(
                        BANK_ID,
                        COMPANY_ID,
                        SERVICE_ID,
                        company("ACTIVE"),
                        service
                )
        );
    }

    @Test
    void shouldRejectRestorationForSuspendedCompany() {

        var failure = assertThrowsExactly(
                CompanyServicePolicyException.class,
                () -> policy.validateEnablement(
                        BANK_ID,
                        COMPANY_ID,
                        SERVICE_ID,
                        company("SUSPENDED"),
                        service
                )
        );

        assertEquals(
                Reason.INVALID_COMPANY_STATUS,
                failure.getReason()
        );
    }
}