package com.commercialbanking.bankingservice.application;

import com.commercialbanking.bank.application.BankActor;
import com.commercialbanking.bank.application.BankActorWriteAuthority;
import com.commercialbanking.bank.application.CompanyProvisioningFacade;

import com.commercialbanking.bankingservice.domain.BankService;

import com.commercialbanking.bankingservice.domain.policy.CompanyServicePolicyException;
import com.commercialbanking.bankingservice.domain.policy.CompanyServiceProvisioningPolicy;
import com.commercialbanking.bankingservice.domain.policy.ServiceActionPolicy;

import com.commercialbanking.bankingservice.infrastructure.persistence.BankServiceRepository;
import com.commercialbanking.bankingservice.infrastructure.persistence.CompanyServiceRepository;
import com.commercialbanking.bankingservice.infrastructure.persistence.ServicePermissionRepository;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashSet;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import static com.commercialbanking.bankingservice.domain.policy
        .CompanyServicePolicyException.Reason.RESOURCE_NOT_FOUND;

/**
 * Transactional validation boundary for new company
 * service provisioning.
 *
 * Requirements:
 * FR-007 - Approved service/action catalog.
 * FR-008 - Bank-controlled provisioning.
 * FR-036 - Tenant isolation.
 * FR-037 - Concurrent mutation protection.
 *
 * This guard does not insert provisioning records,
 * write audit events or complete command receipts.
 */
@Component
public class CompanyServiceProvisioningGuard {

    private final BankActorWriteAuthority writeAuthority;

    private final CompanyProvisioningFacade companyFacade;

    private final BankServiceRepository bankServiceRepository;

    private final CompanyServiceRepository companyServiceRepository;

    private final ServicePermissionRepository permissionRepository;

    private final CompanyServiceProvisioningPolicy policy;

    public CompanyServiceProvisioningGuard(
            BankActorWriteAuthority writeAuthority,
            CompanyProvisioningFacade companyFacade,
            BankServiceRepository bankServiceRepository,
            CompanyServiceRepository companyServiceRepository,
            ServicePermissionRepository permissionRepository,
            CompanyServiceProvisioningPolicy policy
    ) {

        this.writeAuthority = writeAuthority;
        this.companyFacade = companyFacade;
        this.bankServiceRepository = bankServiceRepository;
        this.companyServiceRepository = companyServiceRepository;
        this.permissionRepository = permissionRepository;
        this.policy = policy;
    }

    /**
     * Validates and locks the prerequisites for creating
     * a new company service association.
     * <p>
     * The caller must retain the same transaction for
     * insertion, mandatory auditing and receipt completion.
     * <p>
     * Intended lock order:
     * 1. Bank administrator authority.
     * 2. Company parent.
     * 3. Bank service parent.
     * <p>
     * The company lock serializes competing provisioning
     * requests even when the association does not yet exist.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    private BankService validateProvisioning(
            BankActor actor,
            UUID companyId,
            UUID serviceId,
            boolean creating
    ) {

        Objects.requireNonNull(
                actor,
                "Bank actor is required"
        );

        Objects.requireNonNull(
                companyId,
                "Company ID is required"
        );

        Objects.requireNonNull(
                serviceId,
                "Bank service ID is required"
        );

        /*
         * A previously authenticated identity is not
         * sufficient for a privileged mutation.
         *
         * Verify current local administrator authority
         * before accessing any provisioning resources.
         */
        writeAuthority.requireCurrentAuthority(actor);

        UUID bankId = actor.bankId();

        /*
         * Acquire the company parent lock through its
         * owning module's application facade.
         */
        var company = companyFacade
                .lockCompany(bankId, companyId)
                .orElseThrow(
                        CompanyServiceProvisioningGuard::notFound
                );

        /*
         * Lock the selected bank service definition.
         *
         * This prevents concurrent service retirement
         * while provisioning is being established.
         */
        BankService bankService = bankServiceRepository
                .lockByIdAndBankId(serviceId, bankId)
                .orElseThrow(
                        CompanyServiceProvisioningGuard::notFound
                );

        /*
         * The company parent is already locked.
         * Concurrent provisioning commands following
         * this protocol cannot both observe an absent pair.
         *
         * The database unique constraint remains the
         * final integrity protection.
         */
        boolean alreadyProvisioned = companyServiceRepository
                .findByBankIdAndCompanyIdAndServiceId(
                        bankId,
                        companyId,
                        serviceId
                )
                .isPresent();

        /*
         * Reuse the domain policy to validate exact
         * ownership, allowed parent states, scope and
         * duplicate provisioning.
         */
        /*
         * Validate company ownership, parent lifecycle,
         * service scope and provisioning prerequisites.
         *
         * Duplicate rejection applies only to initial creation.
         * Restoration requires an existing association, so it
         * must not be rejected as duplicate provisioning.
         */
        policy.validateNewProvisioning(
                bankId,
                companyId,
                serviceId,
                new CompanyServiceProvisioningPolicy.CompanyParent(
                        company.id(),
                        company.bankId(),
                        company.digitalStatus()
                ),
                bankService,
                creating && alreadyProvisioned
        );
        /*
         * Validate the actual persisted permission
         * mappings, not merely the service code.
         */
        validatePersistedPermissions(bankService);

        /*
         * The service remains managed and locked inside
         * the caller's transaction.
         *
         * Do not expose this entity directly to HTTP clients.
         */
        return bankService;
    }

    /**
     * Reject incomplete, duplicated or incompatible
     * persisted service permission mappings.
     * <p>
     * FR-007 requires an approved action catalog.
     * Invalid internal configuration must fail closed.
     */
    private void validatePersistedPermissions(
            BankService service
    ) {

        var permissions = permissionRepository
                .findPermissionViews(
                        service.getId(),
                        service.getBankId()
                );

        Set<String> actualActions = new HashSet<>();

        try {

            for (var permission : permissions) {

                if (permission == null) {

                    throw new IllegalArgumentException(
                            "Missing permission mapping"
                    );
                }

                String permissionCode =
                        permission.getPermissionCode();

                String permissionScope =
                        permission.getPermissionScope();

                /*
                 * Verify each action's exact code
                 * and its persisted permission scope.
                 */
                ServiceActionPolicy.validatePermission(
                        service.getServiceCode(),
                        service.getScope(),
                        permissionCode,
                        permissionScope
                );

                /*
                 * Do not silently collapse duplicate
                 * mappings into a set.
                 */
                if (!actualActions.add(permissionCode)) {

                    throw new IllegalArgumentException(
                            "Duplicate service permission"
                    );
                }
            }

            /*
             * Verify the complete approved action set
             * using the existing catalog policy.
             */
            ServiceActionPolicy.validateActionSet(
                    service.getServiceCode(),
                    service.getScope(),
                    actualActions
            );

        } catch (IllegalArgumentException failure) {

            /*
             * The mappings came from trusted persistence,
             * not the incoming provisioning request.
             *
             * Treat invalid mappings as an internal
             * configuration failure rather than a
             * client request validation error.
             */
            throw new IllegalStateException(
                    "Stored bank service permission configuration is invalid",
                    failure
            );
        }
    }

    private static CompanyServicePolicyException notFound() {

        return new CompanyServicePolicyException(
                RESOURCE_NOT_FOUND
        );
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public BankService requireNewProvisioning(
            BankActor actor,
            UUID companyId,
            UUID serviceId
    ) {

        return validateProvisioning(
                actor,
                companyId,
                serviceId,
                true
        );
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public BankService requireRestoration(
            BankActor actor,
            UUID companyId,
            UUID serviceId
    ) {

        return validateProvisioning(
                actor,
                companyId,
                serviceId,
                false
        );
    }
}