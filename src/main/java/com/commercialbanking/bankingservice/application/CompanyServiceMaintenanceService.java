package com.commercialbanking.bankingservice.application;

import com.commercialbanking.audit.api.AuditPort;
import com.commercialbanking.audit.api.CompanyServiceMaintainedAudit;

import com.commercialbanking.bank.application.BankActor;
import com.commercialbanking.bank.application.BankActorWriteAuthority;
import com.commercialbanking.bank.application.BankScopePolicy;
import com.commercialbanking.bank.application.CompanyProvisioningFacade;

import com.commercialbanking.bankingservice.domain.BankService;
import com.commercialbanking.bankingservice.domain.CompanyService;
import com.commercialbanking.bankingservice.domain.CompanyServiceStatus;

import com.commercialbanking.bankingservice.domain.policy.CompanyServiceMaintenancePolicy;
import com.commercialbanking.bankingservice.domain.policy.CompanyServicePolicyException;

import com.commercialbanking.bankingservice.infrastructure.persistence.BankServiceRepository;
import com.commercialbanking.bankingservice.infrastructure.persistence.CompanyServiceRepository;

import org.springframework.stereotype.Service;

import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

import static com.commercialbanking.bankingservice.domain.policy
        .CompanyServicePolicyException.Reason.RESOURCE_NOT_FOUND;

/**
 * Bank-controlled company service suspension and restoration.
 *
 * FR-027: Service withdrawal.
 * FR-028: Selective restoration.
 * FR-036: Tenant isolation.
 * FR-037: Concurrent mutation protection.
 * FR-038: Transactional success auditing.
 *
 * Provisioning state and success audit must commit
 * or roll back within the same transaction.
 */
@Service
public class CompanyServiceMaintenanceService {

    private final BankScopePolicy bankScopePolicy;

    private final BankActorWriteAuthority writeAuthority;

    private final CompanyProvisioningFacade companyFacade;

    private final BankServiceRepository bankServiceRepository;

    private final CompanyServiceRepository repository;

    private final CompanyServiceMaintenancePolicy maintenancePolicy;

    private final CompanyServiceProvisioningGuard provisioningGuard;

    private final AuditPort auditPort;

    public CompanyServiceMaintenanceService(

            BankScopePolicy bankScopePolicy,

            BankActorWriteAuthority writeAuthority,

            CompanyProvisioningFacade companyFacade,

            BankServiceRepository bankServiceRepository,

            CompanyServiceRepository repository,

            CompanyServiceMaintenancePolicy maintenancePolicy,

            CompanyServiceProvisioningGuard provisioningGuard,

            AuditPort auditPort

    ) {

        this.bankScopePolicy = bankScopePolicy;
        this.writeAuthority = writeAuthority;
        this.companyFacade = companyFacade;
        this.bankServiceRepository = bankServiceRepository;
        this.repository = repository;
        this.maintenancePolicy = maintenancePolicy;
        this.provisioningGuard = provisioningGuard;
        this.auditPort = auditPort;
    }

    /**
     * Changes the lifecycle of an existing company
     * service association.
     *
     * Parent locks are acquired before the association
     * lock to preserve the established locking protocol.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public CompanyServiceMaintenanceResult maintain(

            UUID companyId,

            UUID provisioningId,

            CompanyServiceMaintenanceCommand command,

            long expectedVersion,

            UUID correlationId

    ) {

        Objects.requireNonNull(
                companyId,
                "Company ID is required"
        );

        Objects.requireNonNull(
                provisioningId,
                "Provisioning ID is required"
        );

        Objects.requireNonNull(
                command,
                "Maintenance command is required"
        );

        Objects.requireNonNull(
                correlationId,
                "Correlation ID is required"
        );

        if (expectedVersion < 1L) {

            throw new IllegalArgumentException(
                    "Expected provisioning version must be positive"
            );
        }

        /*
         * SECURITY BOUNDARY:
         *
         * Derive the Bank Admin and bank identity
         * from trusted authentication.
         */
        BankActor actor = bankScopePolicy.resolveActor();

        /*
         * Lock and verify the current local administrator
         * authority before accessing company resources.
         */
        writeAuthority.requireCurrentAuthority(actor);

        /*
         * Lock order 1: Company.
         *
         * Missing and foreign-bank companies must
         * produce the same resource-not-found result.
         */
        var company = companyFacade.lockCompany(
                actor.bankId(),
                companyId
        ).orElseThrow(this::resourceNotFound);

        if (!companyId.equals(company.id())
                || !actor.bankId().equals(company.bankId())) {

            throw resourceNotFound();
        }

        /*
         * Read only the immutable parent service ID.
         *
         * Avoid loading a managed provisioning entity
         * before obtaining the required parent locks.
         */
        UUID serviceId = repository
                .findServiceIdByProvisioningId(
                        provisioningId,
                        actor.bankId(),
                        companyId
                )
                .orElseThrow(this::resourceNotFound);

        /*
         * Lock order 2: Parent bank service.
         *
         * Do not require ACTIVE here because a restrictive
         * suspension must not be blocked merely because
         * its parent bank service has been retired.
         */
        BankService bankService = bankServiceRepository
                .lockByIdAndBankId(
                        serviceId,
                        actor.bankId()
                )
                .orElseThrow(this::resourceNotFound);

        if (!serviceId.equals(bankService.getId())
                || !actor.bankId().equals(bankService.getBankId())) {

            throw resourceNotFound();
        }

        /*
         * Lock order 3: Exact company-service association.
         *
         * No unscoped lookup is permitted.
         */
        CompanyService provisioning = repository
                .lockByIdAndBankIdAndCompanyId(
                        provisioningId,
                        actor.bankId(),
                        companyId
                )
                .orElseThrow(this::resourceNotFound);

        /*
         * Defense in depth:
         * Verify every immutable ownership identifier.
         */
        requireMatchingScope(
                provisioning,
                actor.bankId(),
                companyId,
                provisioningId,
                serviceId
        );

        /*
         * FR-037:
         * Validate the expected version against the
         * current locked entity before mutation.
         */
        maintenancePolicy.validateTransition(
                provisioning,
                command.status(),
                expectedVersion
        );

        /*
         * Restoration is a positive authorization change.
         *
         * Reuse the existing provisioning prerequisites
         * while retaining the already acquired parent locks.
         *
         * The guard reacquires only the same parent locks;
         * it must not reject the existing association.
         */
        if (command.status() == CompanyServiceStatus.ENABLED) {

            provisioningGuard.requireRestoration(
                    actor,
                    companyId,
                    serviceId
            );
        }

        /*
         * Capture immutable audit evidence before
         * modifying the managed JPA entity.
         */
        var before = snapshot(provisioning);

        Instant now = Instant.now();

        if (command.status() == CompanyServiceStatus.SUSPENDED) {

            /*
             * FR-027:
             * Advance the company-service review epoch.
             *
             * Existing dependent grant review stamps
             * become stale without deleting their history.
             */
            provisioning.suspend(
                    command.reason(),
                    now
            );

        } else {

            /*
             * FR-028:
             * Restore availability but retain the advanced
             * epoch. Never automatically review old grants.
             */
            provisioning.restore(
                    command.reason(),
                    now
            );
        }

        /*
         * Flush so PostgreSQL constraints and Hibernate's
         * optimistic version are established before
         * writing success audit evidence.
         */
        CompanyService saved =
                repository.saveAndFlush(provisioning);

        requireMatchingScope(
                saved,
                actor.bankId(),
                companyId,
                provisioningId,
                serviceId
        );

        if (saved.getStatus() != command.status()) {

            throw new IllegalStateException(
                    "Unexpected resulting provisioning status"
            );
        }

        var after = snapshot(saved);

        /*
         * Construction of the audit event validates:
         *
         * - Exactly one version increment.
         * - Exactly one epoch increment on suspension.
         * - Unchanged epoch on restoration.
         *
         * Any inconsistent generation causes rollback.
         */
        CompanyServiceMaintainedAudit event =
                new CompanyServiceMaintainedAudit(
                        actor.bankId(),
                        companyId,
                        actor.actorRef(),
                        saved.getId(),
                        serviceId,
                        correlationId,
                        now,
                        command.reason(),
                        before,
                        after
                );

        /*
         * Mandatory audit participates in this transaction.
         *
         * Do not catch or suppress an audit insertion failure.
         */
        auditPort.appendCompanyServiceMaintenanceSuccess(
                event
        );

        return new CompanyServiceMaintenanceResult(
                saved.getId(),
                saved.getCompanyId(),
                saved.getServiceId(),
                saved.getStatus(),
                saved.getVersion(),
                saved.getEpoch()
        );
    }

    /**
     * Prevent an incorrectly resolved association
     * from crossing any tenant or service boundary.
     */
    private void requireMatchingScope(

            CompanyService provisioning,

            UUID bankId,

            UUID companyId,

            UUID provisioningId,

            UUID serviceId

    ) {

        if (provisioning == null
                || !provisioningId.equals(provisioning.getId())
                || !bankId.equals(provisioning.getBankId())
                || !companyId.equals(provisioning.getCompanyId())
                || !serviceId.equals(provisioning.getServiceId())) {

            throw resourceNotFound();
        }
    }

    /**
     * Capture only the explicitly permitted lifecycle
     * attributes required by the audit contract.
     */
    private CompanyServiceMaintainedAudit.ServiceState snapshot(
            CompanyService provisioning
    ) {

        return new CompanyServiceMaintainedAudit.ServiceState(
                provisioning.getStatus().name(),
                provisioning.getVersion(),
                provisioning.getEpoch()
        );
    }

    /**
     * Conceal whether a resource exists outside
     * the administrator's authorized bank scope.
     */
    private CompanyServicePolicyException resourceNotFound() {

        return new CompanyServicePolicyException(
                RESOURCE_NOT_FOUND
        );
    }
}