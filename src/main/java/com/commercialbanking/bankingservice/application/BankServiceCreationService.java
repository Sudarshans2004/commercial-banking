package com.commercialbanking.bankingservice.application;

import com.commercialbanking.audit.api.AuditPort;
import com.commercialbanking.audit.api.BankServiceCreatedAudit;

import com.commercialbanking.bank.application.BankActor;
import com.commercialbanking.bank.application.BankActorWriteAuthority;
import com.commercialbanking.bank.application.BankScopePolicy;

import com.commercialbanking.bankingservice.domain.BankService;
import com.commercialbanking.bankingservice.domain.BankServiceStatus;
import com.commercialbanking.bankingservice.domain.ServicePermission;
import com.commercialbanking.bankingservice.domain.policy.ServiceActionPolicy;

import com.commercialbanking.bankingservice.infrastructure.persistence.BankServiceRepository;
import com.commercialbanking.bankingservice.infrastructure.persistence.ServicePermissionRepository;
import com.commercialbanking.bankingservice.web.dto.BankServiceResponse;

import com.commercialbanking.common.idempotency.CommandResult;
import com.commercialbanking.common.idempotency.CommandScope;
import com.commercialbanking.common.idempotency.IdempotencyService;

import org.hibernate.exception.ConstraintViolationException;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Application service responsible for retry-safe creation
 * of bank-owned non-payment service definitions.
 *
 * Requirements:
 * FR-007 - Service catalog.
 * FR-036 - Bank isolation.
 * FR-038 - Transactional audit integrity.
 * FR-041 - Retry safety.
 *
 * The service definition, permission associations,
 * success audit and command receipt must participate
 * in the same enclosing database transaction.
 */
@Service
public class BankServiceCreationService {

    private static final String CREATE_ROUTE =
            "POST /api/v1/bank/services";

    private static final int CREATED_STATUS = 201;

    private static final String DUPLICATE_MESSAGE =
            "Service code already exists within the bank";

    private final BankServiceRepository serviceRepository;

    private final ServicePermissionRepository permissionRepository;

    private final BankScopePolicy bankScopePolicy;

    private final BankActorWriteAuthority writeAuthority;

    private final IdempotencyService idempotencyService;

    private final AuditPort auditPort;

    public BankServiceCreationService(
            BankServiceRepository serviceRepository,
            ServicePermissionRepository permissionRepository,
            BankScopePolicy bankScopePolicy,
            BankActorWriteAuthority writeAuthority,
            IdempotencyService idempotencyService,
            AuditPort auditPort
    ) {

        this.serviceRepository = serviceRepository;
        this.permissionRepository = permissionRepository;
        this.bankScopePolicy = bankScopePolicy;
        this.writeAuthority = writeAuthority;
        this.idempotencyService = idempotencyService;
        this.auditPort = auditPort;
    }

    /**
     * Creates a bank service or returns the original
     * permitted result of an identical committed command.
     *
     * READ_COMMITTED is required by the existing
     * command receipt synchronization mechanism.
     *
     * A request waiting for another transaction's
     * advisory lock must see its newly committed receipt.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public BankServiceResponse create(
            BankServiceCreateCommand command,
            String idempotencyKey,
            UUID correlationId
    ) {

        // Resolve identity and bank ownership from
        // authenticated server-side authority.
        BankActor actor = bankScopePolicy.resolveActor();

        Objects.requireNonNull(
                command,
                "Service creation command is required"
        );

        Objects.requireNonNull(
                correlationId,
                "Correlation ID is required"
        );

        // The client cannot choose another bank,
        // administrator or command route.
        CommandScope commandScope = new CommandScope(
                actor.bankId(),
                null,
                actor.actorRef(),
                CREATE_ROUTE
        );

        CommandResult result = idempotencyService.executeOnce(

                commandScope,

                idempotencyKey,

                command.bodyDigest(),

                // Called before receipt access and again
                // after acquiring the command lock.
                () -> writeAuthority
                        .requireCurrentAuthority(actor),

                // A retained receipt is not itself
                // proof of current authorization.
                replayedResult -> authorizeReplay(
                        actor,
                        command,
                        replayedResult
                ),

                // Invoked only when a new business
                // command must be executed.
                () -> executeCreation(
                        actor,
                        command,
                        correlationId
                )
        );

        return reconstructCreationResponse(
                command,
                result
        );
    }

    /**
     * Executes a new service creation command.
     *
     * Called by the existing shared IdempotencyService
     * after authorization and command synchronization.
     */
    private CommandResult executeCreation(
            BankActor actor,
            BankServiceCreateCommand command,
            UUID correlationId
    ) {

        // This check provides an early business conflict.
        // PostgreSQL uniqueness remains the final
        // protection against competing transactions.
        if (serviceRepository
                .existsByBankIdAndServiceCode(
                        actor.bankId(),
                        command.serviceCode()
                )) {

            throw new DuplicateBankServiceException(
                    DUPLICATE_MESSAGE
            );
        }

        // Resolve all authoritative permissions before
        // attempting any service persistence.
        List<ResolvedPermission> resolvedPermissions =
                resolvePermissions(command);

        Instant now = Instant.now();

        BankService service = BankService.create(
                UUID.randomUUID(),
                actor.bankId(),
                command.serviceCode(),
                command.displayName(),
                command.scope(),
                actor.actorRef(),
                now
        );

        // Flush the definition before inserting its
        // dependent permission associations.
        BankService savedService =
                persistService(service);

        for (ResolvedPermission permission
                : resolvedPermissions) {

            ServicePermission mapping =
                    ServicePermission.create(
                            UUID.randomUUID(),
                            savedService,
                            permission.id(),
                            permission.code(),
                            permission.scope()
                    );

            permissionRepository.saveAndFlush(mapping);
        }

        // Build audit evidence from persisted service
        // metadata and authoritative permission records.
        BankServiceCreatedAudit event =
                new BankServiceCreatedAudit(
                        actor.bankId(),
                        actor.actorRef(),
                        savedService.getId(),
                        correlationId,
                        Instant.now(),
                        command.reason(),
                        savedService.getServiceCode().name(),
                        savedService.getDisplayName(),
                        savedService.getScope().name(),
                        resolvedPermissions.stream()
                                .map(ResolvedPermission::code)
                                .toList(),
                        savedService.getVersion(),
                        savedService.getEpoch()
                );

        // Mandatory audit failure must propagate.
        // The receipt cannot be inserted successfully
        // if this business operation fails.
        auditPort.appendBankServiceCreationSuccess(event);

        // The shared IdempotencyService inserts the
        // command receipt after this callback returns.
        return new CommandResult(
                savedService.getId().toString(),
                CREATED_STATUS
        );
    }

    /**
     * Resolves permissions using the authoritative
     * fixed V2 permission catalog.
     *
     * The identifier, code and scope must originate
     * from the same database row.
     */
    private List<ResolvedPermission> resolvePermissions(
            BankServiceCreateCommand command
    ) {

        List<ResolvedPermission> resolved =
                new ArrayList<>();

        var uniqueIds = new HashSet<UUID>();

        for (String requestedCode : command.permissions()) {

            var permission = permissionRepository
                    .findFixedPermissionByCode(requestedCode)
                    .orElseThrow(
                            BankServiceCatalogUnavailableException::new
                    );

            UUID permissionId =
                    permission.getPermissionId();

            String actualCode =
                    permission.getPermissionCode();

            String actualScope =
                    permission.getPermissionScope();

            // Do not trust an inconsistent catalog result.
            if (permissionId == null
                    || new UUID(0L, 0L).equals(permissionId)
                    || !requestedCode.equals(actualCode)
                    || !uniqueIds.add(permissionId)) {

                throw new BankServiceCatalogUnavailableException();
            }

            try {

                ServiceActionPolicy.validatePermission(
                        command.serviceCode(),
                        command.scope(),
                        actualCode,
                        actualScope
                );

            } catch (IllegalArgumentException exception) {

                throw new BankServiceCatalogUnavailableException(
                        exception
                );
            }

            resolved.add(
                    new ResolvedPermission(
                            permissionId,
                            actualCode,
                            actualScope
                    )
            );
        }

        return List.copyOf(resolved);
    }

    /**
     * Handles concurrent service-code conflicts.
     *
     * Two administrators may submit different idempotency
     * keys while attempting to create the same service.
     *
     * The database unique constraint determines
     * which transaction can succeed.
     */
    private BankService persistService(
            BankService service
    ) {

        try {

            return serviceRepository.saveAndFlush(service);

        } catch (DataIntegrityViolationException exception) {

            Throwable current = exception;

            while (current != null) {

                if (current instanceof
                        ConstraintViolationException violation

                        && "23505".equals(
                        violation.getSQLState()
                )

                        && "uq_bank_service_code".equals(
                        violation.getConstraintName()
                )) {

                    throw new DuplicateBankServiceException(
                            DUPLICATE_MESSAGE,
                            exception
                    );
                }

                current = current.getCause();
            }

            // Never translate unrelated database failures
            // into misleading duplicate-service conflicts.
            throw exception;
        }
    }

    /**
     * Reauthorizes access to the resource retained
     * in an existing command receipt.
     *
     * An authorized administrator may retrieve historical
     * catalog information even if the service is retired.
     *
     * This does not reactivate the service or authorize
     * any operational account access.
     */
    private void authorizeReplay(
            BankActor actor,
            BankServiceCreateCommand command,
            CommandResult result
    ) {

        writeAuthority.requireCurrentAuthority(actor);

        UUID serviceId = resolveResultId(result);

        // A scoped lookup prevents receipt references
        // from exposing another bank's service.
        BankService retainedService = serviceRepository
                .findByIdAndBankId(
                        serviceId,
                        actor.bankId()
                )
                .orElseThrow(
                        BankServiceCatalogUnavailableException::new
                );

        // Stable service identity must still match
        // the original authenticated command.
        if (!actor.bankId().equals(
                retainedService.getBankId()
        )

                || !serviceId.equals(
                retainedService.getId()
        )

                || retainedService.getServiceCode()
                != command.serviceCode()

                || retainedService.getScope()
                != command.scope()) {

            throw new BankServiceCatalogUnavailableException();
        }
    }

    /**
     * Reconstructs the original successful creation result.
     *
     * The receipt stores a service identifier and status,
     * not the complete response body.
     *
     * Because the canonical command is verified against
     * the stored body digest, it can reconstruct the
     * original creation representation.
     *
     * Current lifecycle information must instead be
     * obtained from the catalog listing operation.
     */
    private BankServiceResponse reconstructCreationResponse(
            BankServiceCreateCommand command,
            CommandResult result
    ) {

        UUID serviceId = resolveResultId(result);

        return new BankServiceResponse(
                serviceId,
                command.serviceCode(),
                command.displayName(),
                command.scope(),
                BankServiceStatus.ACTIVE,
                command.permissions(),
                1L
        );
    }

    /**
     * Validates the expected service creation receipt.
     *
     * Unexpected response statuses or malformed result
     * identifiers indicate inconsistent retained data.
     */
    private UUID resolveResultId(CommandResult result) {

        if (result == null
                || result.responseStatus() != CREATED_STATUS) {

            throw new BankServiceCatalogUnavailableException();
        }

        try {

            UUID id = UUID.fromString(result.resultRef());

            if (!id.toString().equals(result.resultRef())
                    || new UUID(0L, 0L).equals(id)) {

                throw new BankServiceCatalogUnavailableException();
            }

            return id;

        } catch (IllegalArgumentException exception) {

            throw new BankServiceCatalogUnavailableException(
                    exception
            );
        }
    }

    /**
     * Internal immutable copy of one resolved
     * authoritative permission catalog row.
     */
    private record ResolvedPermission(
            UUID id,
            String code,
            String scope
    ) {
    }
}