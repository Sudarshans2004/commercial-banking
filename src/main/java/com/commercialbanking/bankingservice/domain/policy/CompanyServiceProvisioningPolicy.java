package com.commercialbanking.bankingservice.domain.policy;

import com.commercialbanking.bankingservice.domain.BankService;
import com.commercialbanking.bankingservice.domain.BankServiceScope;
import com.commercialbanking.bankingservice.domain.BankServiceStatus;

import org.springframework.stereotype.Component;

import java.util.Objects;
import java.util.UUID;

import static com.commercialbanking.bankingservice.domain.policy
        .CompanyServicePolicyException.Reason;

/**
 * Business policy for enabling bank-controlled
 * services at company level.
 *
 * FR-007: Approved active bank service catalog.
 * FR-008: Company provisioning.
 * FR-028: Restoration prerequisites.
 * FR-036: Bank isolation.
 *
 * This policy performs validation only.
 * It does not persist, lock or mutate resources.
 */
@Component
public class CompanyServiceProvisioningPolicy {

    /**
     * Trusted company state supplied by the
     * application layer after acquiring its row lock.
     *
     * Never construct this snapshot from client input.
     */
    public record CompanyParent(
            UUID id,
            UUID bankId,
            String digitalStatus
    ) {

        public CompanyParent {

            Objects.requireNonNull(id);

            Objects.requireNonNull(bankId);
        }
    }

    /**
     * Validates initial provisioning.
     *
     * A company can have only one persistent
     * association for a particular bank service.
     */
    public void validateNewProvisioning(
            UUID authorizedBankId,
            UUID requestedCompanyId,
            UUID requestedServiceId,
            CompanyParent company,
            BankService service,
            boolean alreadyProvisioned
    ) {

        validateEnablement(
                authorizedBankId,
                requestedCompanyId,
                requestedServiceId,
                company,
                service
        );

        if (alreadyProvisioned) {

            throw new CompanyServicePolicyException(
                    Reason.DUPLICATE_PROVISIONING
            );
        }
    }

    /**
     * Common parent validation for initial provisioning
     * and subsequent company service restoration.
     */
    public void validateEnablement(
            UUID authorizedBankId,
            UUID requestedCompanyId,
            UUID requestedServiceId,
            CompanyParent company,
            BankService service
    ) {

        validateOwnership(
                authorizedBankId,
                requestedCompanyId,
                requestedServiceId,
                company,
                service
        );

        /*
         * FR-008 permits provisioning for PENDING
         * and ACTIVE companies only.
         *
         * Pending companies need provisioning
         * during their onboarding workflow.
         */
        String digitalStatus = company.digitalStatus();

        if (!"PENDING".equals(digitalStatus)
                && !"ACTIVE".equals(digitalStatus)) {

            throw new CompanyServicePolicyException(
                    Reason.INVALID_COMPANY_STATUS
            );
        }

        /*
         * A retired bank service cannot be newly
         * enabled or restored for a company.
         */
        if (service.getStatus()
                != BankServiceStatus.ACTIVE) {

            throw new CompanyServicePolicyException(
                    Reason.INACTIVE_BANK_SERVICE
            );
        }

        /*
         * Release 1.0 contains the approved
         * account-scoped information services.
         */
        if (service.getScope()
                != BankServiceScope.ACCOUNT) {

            throw new CompanyServicePolicyException(
                    Reason.UNSUPPORTED_SERVICE_SCOPE
            );
        }
    }

    /**
     * Validate ownership before inspecting lifecycle
     * state to prevent cross-bank resource disclosure.
     */
    private void validateOwnership(
            UUID authorizedBankId,
            UUID requestedCompanyId,
            UUID requestedServiceId,
            CompanyParent company,
            BankService service
    ) {

        Objects.requireNonNull(authorizedBankId);

        Objects.requireNonNull(requestedCompanyId);

        Objects.requireNonNull(requestedServiceId);

        if (company == null
                || service == null
                || !authorizedBankId.equals(company.bankId())
                || !authorizedBankId.equals(service.getBankId())
                || !requestedCompanyId.equals(company.id())
                || !requestedServiceId.equals(service.getId())) {

            throw new CompanyServicePolicyException(
                    Reason.RESOURCE_NOT_FOUND
            );
        }
    }
}