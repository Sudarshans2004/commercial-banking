package com.commercialbanking.bankingservice.application;

import com.commercialbanking.audit.api.AuditPort;
import com.commercialbanking.audit.api.BankServiceMaintainedAudit;
import com.commercialbanking.audit.api.BankServiceMaintainedAudit.ServiceState;

import com.commercialbanking.bank.application.BankActor;
import com.commercialbanking.bank.application.BankActorWriteAuthority;
import com.commercialbanking.bank.application.BankScopePolicy;

import com.commercialbanking.bankingservice.domain.BankService;
import com.commercialbanking.bankingservice.domain.BankServiceStatus;
import com.commercialbanking.bankingservice.domain.policy.BankServiceMaintenancePolicy;
import com.commercialbanking.bankingservice.domain.policy.ServiceActionPolicy;

import com.commercialbanking.bankingservice.infrastructure.persistence.BankServiceRepository;
import com.commercialbanking.bankingservice.infrastructure.persistence.ServicePermissionRepository;

import com.commercialbanking.bankingservice.web.dto.BankServiceResponse;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Application service responsible for maintaining
 * bank-owned non-payment service definitions.
 *
 * Requirements:
 * FR-007 - Bank service catalog.
 * FR-036 - Tenant isolation.
 * FR-037 - Concurrent update protection.
 * FR-038 - Transactional audit integrity.
 *
 * Service mutation and mandatory success audit
 * must commit within the same database transaction.
 */
@Service
public class BankServiceMaintenanceService {

    private final BankServiceRepository serviceRepository;

    private final ServicePermissionRepository permissionRepository;

    private final BankScopePolicy bankScopePolicy;

    private final BankActorWriteAuthority writeAuthority;

    private final BankServiceMaintenancePolicy maintenancePolicy;

    private final AuditPort auditPort;

    public BankServiceMaintenanceService(
            BankServiceRepository serviceRepository,
            ServicePermissionRepository permissionRepository,
            BankScopePolicy bankScopePolicy,
            BankActorWriteAuthority writeAuthority,
            BankServiceMaintenancePolicy maintenancePolicy,
            AuditPort auditPort
    ) {

        this.serviceRepository = serviceRepository;
        this.permissionRepository = permissionRepository;
        this.bankScopePolicy = bankScopePolicy;
        this.writeAuthority = writeAuthority;
        this.maintenancePolicy = maintenancePolicy;
        this.auditPort = auditPort;
    }

    /**
     * Renames or retires an existing service definition.
     *
     * The caller supplies the resource ID and expected
     * version, but cannot supply bank or actor identity.
     *
     * Current administrator authority, scoped resource
     * locking and optimistic version checks protect
     * the operation against unauthorized or stale writes.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public BankServiceResponse maintain(
            UUID serviceId,
            BankServiceMaintenanceCommand command,
            long expectedVersion,
            UUID correlationId
    ) {

        // Resolve trusted bank and administrator identity.
        BankActor actor = bankScopePolicy.resolveActor();

        Objects.requireNonNull(
                serviceId,
                "Service ID is required"
        );

        Objects.requireNonNull(
                command,
                "Maintenance command is required"
        );

        Objects.requireNonNull(
                correlationId,
                "Correlation ID is required"
        );

        // Revalidate current local administrator authority.
        // The authority record remains protected until
        // the enclosing transaction completes.
        writeAuthority.requireCurrentAuthority(actor);

        // Never retrieve a service through an unrestricted
        // ID lookup during a bank-owned mutation.
        BankService service = serviceRepository
                .lockByIdAndBankId(
                        serviceId,
                        actor.bankId()
                )
                .orElseThrow(
                        () -> new BankServiceNotFoundException(
                                "Resource not found"
                        )
                );

        // Defense in depth: verify the returned resource
        // still matches the authenticated bank and target.
        if (!actor.bankId().equals(service.getBankId())
                || !serviceId.equals(service.getId())) {

            throw new BankServiceNotFoundException(
                    "Resource not found"
            );
        }

        // Reject stale versions, retired-service edits
        // and no-op commands before any entity mutation.
        maintenancePolicy.validateMaintenance(
                service,
                command.displayName(),
                command.status(),
                expectedVersion
        );

        // Retrieve actual persisted permissions rather than
        // constructing them from the static service allowlist.
        List<String> permissions =
                resolvePermissions(service);

        // Capture an immutable snapshot before changing
        // the managed Hibernate entity.
        ServiceState before = snapshot(service);

        Instant changedAt = Instant.now();

        // Apply metadata changes before retirement.
        // Once retired, the service is terminal under
        // the current lifecycle policy.
        if (command.displayName() != null
                && !command.displayName().equals(
                service.getDisplayName()
        )) {

            service.updateDisplayName(
                    command.displayName(),
                    changedAt
            );
        }

        if (command.status() == BankServiceStatus.RETIRED) {

            // The domain entity advances the review epoch.
            // Do not manually increment it again here.
            service.retire(changedAt);
        }

        // Flush both requested changes together.
        // Hibernate advances the @Version value and
        // detects unexpected concurrent modifications.
        BankService savedService =
                serviceRepository.saveAndFlush(service);

        // Capture the actual persisted resulting generation.
        // Do not calculate the new version manually.
        ServiceState after = snapshot(savedService);

        BankServiceMaintainedAudit event =
                new BankServiceMaintainedAudit(
                        actor.bankId(),
                        actor.actorRef(),
                        savedService.getId(),
                        correlationId,
                        Instant.now(),
                        command.reason(),
                        before,
                        after
                );

        // Mandatory audit participates in the same
        // transaction. Any failure must propagate.
        auditPort.appendBankServiceMaintenanceSuccess(
                event
        );

        // Return an explicitly selected representation.
        // Do not expose internal security generations,
        // administrator information or persistence entities.
        return new BankServiceResponse(
                savedService.getId(),
                savedService.getServiceCode(),
                savedService.getDisplayName(),
                savedService.getScope(),
                savedService.getStatus(),
                permissions,
                savedService.getVersion()
        );
    }

    /**
     * Captures an immutable audit snapshot.
     */
    private ServiceState snapshot(BankService service) {

        return new ServiceState(
                service.getDisplayName(),
                service.getStatus().name(),
                service.getVersion(),
                service.getEpoch()
        );
    }

    /**
     * Reads the actual permission mappings and validates
     * their compatibility with the existing service.
     *
     * This operation does not modify permission mappings.
     *
     * Future mapping mutations must coordinate through
     * the same service-row locking convention.
     */
    private List<String> resolvePermissions(
            BankService service
    ) {

        var persistedPermissions =
                permissionRepository.findPermissionViews(
                        service.getId(),
                        service.getBankId()
                );

        List<String> codes = new ArrayList<>();

        try {

            for (var permission : persistedPermissions) {

                ServiceActionPolicy.validatePermission(
                        service.getServiceCode(),
                        service.getScope(),
                        permission.getPermissionCode(),
                        permission.getPermissionScope()
                );

                codes.add(
                        permission.getPermissionCode()
                );
            }

            // Preserve the existing catalog consistency
            // policy, including duplicate-action rejection.
            ServiceActionPolicy.validateActionSet(
                    service.getServiceCode(),
                    service.getScope(),
                    codes
            );

        } catch (IllegalArgumentException exception) {

            // Invalid persisted configuration is not
            // a client input validation failure.
            throw new BankServiceCatalogUnavailableException(
                    exception
            );
        }

        return codes.stream()
                .sorted()
                .toList();
    }
}