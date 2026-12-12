package com.commercialbanking.bankingservice.application;

import com.commercialbanking.audit.api.AuditPort;
import com.commercialbanking.audit.api.CompanyServiceCreatedAudit;

import com.commercialbanking.bank.application.BankActor;
import com.commercialbanking.bank.application.BankActorWriteAuthority;
import com.commercialbanking.bank.application.BankScopePolicy;
import com.commercialbanking.bank.application.CompanyProvisioningFacade;

import com.commercialbanking.bankingservice.domain.CompanyService;
import com.commercialbanking.bankingservice.domain.CompanyServiceStatus;
import com.commercialbanking.bankingservice.domain.policy.CompanyServicePolicyException;

import com.commercialbanking.bankingservice.infrastructure.persistence.CompanyServiceRepository;

import com.commercialbanking.common.idempotency.CommandDigests;
import com.commercialbanking.common.idempotency.CommandResult;
import com.commercialbanking.common.idempotency.CommandScope;
import com.commercialbanking.common.idempotency.IdempotencyService;

import org.hibernate.exception.ConstraintViolationException;

import org.springframework.dao.DataIntegrityViolationException;

import org.springframework.stereotype.Service;

import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

import static com.commercialbanking.bankingservice.domain.policy
        .CompanyServicePolicyException.Reason.DUPLICATE_PROVISIONING;

import static com.commercialbanking.bankingservice.domain.policy
        .CompanyServicePolicyException.Reason.RESOURCE_NOT_FOUND;

/**
 * Bank-controlled initial company service provisioning.
 *
 * FR-008: Company service provisioning.
 * FR-036: Tenant isolation.
 * FR-037: Concurrent mutation protection.
 * FR-038: Transactional success auditing.
 * FR-041: Retry safety.
 *
 * Provisioning, auditing and command receipt insertion
 * must commit or roll back together.
 */
@Service
public class CompanyServiceCreationService {

    private static final String COMMAND_ROUTE =
            "POST /api/v1/bank/companies/{companyId}/services";

    private static final String DIGEST_SCHEMA =
            "company-service.create.v1";

    private static final int CREATED_STATUS = 201;

    private final BankScopePolicy bankScopePolicy;

    private final BankActorWriteAuthority writeAuthority;

    private final CompanyProvisioningFacade companyFacade;

    private final CompanyServiceProvisioningGuard provisioningGuard;

    private final CompanyServiceRepository repository;

    private final AuditPort auditPort;

    private final IdempotencyService idempotencyService;

    public CompanyServiceCreationService(
            BankScopePolicy bankScopePolicy,
            BankActorWriteAuthority writeAuthority,
            CompanyProvisioningFacade companyFacade,
            CompanyServiceProvisioningGuard provisioningGuard,
            CompanyServiceRepository repository,
            AuditPort auditPort,
            IdempotencyService idempotencyService
    ) {

        this.bankScopePolicy = bankScopePolicy;
        this.writeAuthority = writeAuthority;
        this.companyFacade = companyFacade;
        this.provisioningGuard = provisioningGuard;
        this.repository = repository;
        this.auditPort = auditPort;
        this.idempotencyService = idempotencyService;
    }

    /**
     * Creates one company/service association or returns
     * the original result of an authorized command replay.
     *
     * READ_COMMITTED allows a waiting provisioning command
     * to observe another transaction's committed association
     * after obtaining the required parent locks.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public CompanyServiceCreationResult create(

            UUID companyId,

            CompanyServiceProvisioningCommand command,

            String idempotencyKey,

            UUID correlationId

    ) {

        Objects.requireNonNull(
                companyId,
                "Company ID is required"
        );

        Objects.requireNonNull(
                command,
                "Provisioning command is required"
        );

        Objects.requireNonNull(
                correlationId,
                "Correlation ID is required"
        );

        /*
         * Resolve the actor from trusted authentication.
         *
         * Bank identity must never be taken from
         * the incoming request body.
         */
        BankActor actor = bankScopePolicy.resolveActor();

        /*
         * Scope receipts to the authorized bank,
         * target company, administrator and command route.
         *
         * This prevents a receipt from being replayed
         * across companies or administrators.
         */
        CommandScope scope = new CommandScope(
                actor.bankId(),
                companyId,
                actor.actorRef(),
                COMMAND_ROUTE
        );

        /*
         * Reuse the existing canonical SHA-256 utility.
         *
         * The reason is part of the fingerprint because
         * changing the justification changes the command.
         *
         * Do not include correlation ID or timestamps:
         * these may legitimately change between retries.
         */
        byte[] bodyDigest = CommandDigests.bodyDigest(
                DIGEST_SCHEMA,
                companyId.toString(),
                command.serviceId().toString(),
                command.reason()
        );

        /*
         * The production receipt service handles:
         *
         * - Idempotency key validation and hashing.
         * - Transactional command serialization.
         * - Authorization before receipt access.
         * - Replay authorization.
         * - Body-digest conflict detection.
         * - Receipt expiry and persistence.
         *
         * Do not implement these responsibilities again.
         */
        CommandResult result = idempotencyService.executeOnce(

                scope,

                idempotencyKey,

                bodyDigest,

                // Authorization before accessing receipts.
                () -> requireCommandAuthority(
                        actor,
                        companyId
                ),

                // Authorization of the retained result.
                retained -> authorizeReplay(
                        actor,
                        companyId,
                        command,
                        retained
                ),

                // Execute a new command only once.
                () -> executeAndAudit(
                        actor,
                        companyId,
                        command,
                        correlationId
                )
        );

        /*
         * Verify the returned resource reference against
         * the authorized company and requested service.
         *
         * Return the original creation representation,
         * not the association's potentially changed status.
         */
        UUID provisioningId = requireRetainedAssociation(
                actor,
                companyId,
                command,
                result
        ).getId();

        return CompanyServiceCreationResult.created(
                provisioningId,
                companyId,
                command.serviceId()
        );
    }

    /**
     * Revalidate current local administrator authority
     * before allowing access to command receipts.
     *
     * Missing and foreign-bank companies are deliberately
     * represented by the same resource-not-found failure.
     */
    private void requireCommandAuthority(
            BankActor actor,
            UUID companyId
    ) {

        writeAuthority.requireCurrentAuthority(actor);

        if (!companyFacade.existsCompany(
                actor.bankId(),
                companyId
        )) {

            throw new CompanyServicePolicyException(
                    RESOURCE_NOT_FOUND
            );
        }
    }

    /**
     * Authorizes access to a previously committed result.
     *
     * Replaying a receipt is not a new provisioning command.
     * It must never re-enable a suspended association.
     */
    private void authorizeReplay(
            BankActor actor,
            UUID companyId,
            CompanyServiceProvisioningCommand command,
            CommandResult result
    ) {

        requireCommandAuthority(actor, companyId);

        /*
         * Acquire the scoped company parent lock before
         * reading the retained association.
         *
         * This follows the established administrator
         * then company locking protocol.
         */
        var company = companyFacade.lockCompany(
                actor.bankId(),
                companyId
        ).orElseThrow(
                () -> new CompanyServicePolicyException(
                        RESOURCE_NOT_FOUND
                )
        );

        if (!companyId.equals(company.id())
                || !actor.bankId().equals(company.bankId())) {

            throw new CompanyServicePolicyException(
                    RESOURCE_NOT_FOUND
            );
        }

        requireRetainedAssociation(
                actor,
                companyId,
                command,
                result
        );
    }

    /**
     * Validates the resource referenced by a successful
     * creation result or retained command receipt.
     *
     * Never trust an unscoped receipt reference.
     */
    private CompanyService requireRetainedAssociation(
            BankActor actor,
            UUID companyId,
            CompanyServiceProvisioningCommand command,
            CommandResult result
    ) {

        if (result == null
                || result.responseStatus() != CREATED_STATUS) {

            throw new IllegalStateException(
                    "Invalid company service creation result"
            );
        }

        UUID provisioningId;

        try {

            provisioningId = UUID.fromString(
                    result.resultRef()
            );

            // Reject noncanonical UUID representations.
            if (!provisioningId.toString()
                    .equals(result.resultRef())) {

                throw new IllegalArgumentException(
                        "Noncanonical resource reference"
                );
            }

        } catch (IllegalArgumentException failure) {

            throw new IllegalStateException(
                    "Invalid retained provisioning reference",
                    failure
            );
        }

        CompanyService provisioning = repository
                .findByIdAndBankIdAndCompanyId(
                        provisioningId,
                        actor.bankId(),
                        companyId
                )
                .orElseThrow(
                        () -> new CompanyServicePolicyException(
                                RESOURCE_NOT_FOUND
                        )
                );

        /*
         * Defense in depth against an incorrect repository
         * result or inconsistent retained command receipt.
         */
        if (!provisioningId.equals(provisioning.getId())
                || !actor.bankId().equals(provisioning.getBankId())
                || !companyId.equals(provisioning.getCompanyId())
                || !command.serviceId().equals(
                provisioning.getServiceId()
        )) {

            throw new IllegalStateException(
                    "Retained provisioning scope is inconsistent"
            );
        }

        return provisioning;
    }

    /**
     * Performs the actual mutation and success audit.
     *
     * Called only for a new command by IdempotencyService.
     *
     * The caller's transaction must remain active until
     * the production command receipt has been inserted.
     */
    private CommandResult executeAndAudit(
            BankActor actor,
            UUID companyId,
            CompanyServiceProvisioningCommand command,
            UUID correlationId
    ) {

        /*
         * Reuse the existing transactional guard.
         *
         * It validates current administrator authority,
         * company ownership and lifecycle, active service,
         * duplicate provisioning and approved permissions.
         *
         * It also retains the required parent locks.
         */
        provisioningGuard.requireNewProvisioning(
                actor,
                companyId,
                command.serviceId()
        );

        Instant now = Instant.now();

        UUID provisioningId = UUID.randomUUID();

        CompanyService provisioning = CompanyService.create(
                provisioningId,
                actor.bankId(),
                companyId,
                command.serviceId(),
                actor.actorRef(),
                command.reason(),
                now
        );

        CompanyService saved;

        try {

            /*
             * Flush before creating success evidence.
             *
             * PostgreSQL constraints and Hibernate's
             * initial version must be established first.
             */
            saved = repository.saveAndFlush(provisioning);

        } catch (DataIntegrityViolationException failure) {

            /*
             * Parent locking normally prevents duplicates.
             *
             * The database unique constraint remains the
             * final protection against concurrent or
             * nonconforming writers.
             */
            if (isDuplicateProvisioning(failure)) {

                throw new CompanyServicePolicyException(
                        DUPLICATE_PROVISIONING
                );
            }

            // Do not misclassify unrelated database failures.
            throw failure;
        }

        /*
         * Validate the resulting persisted identity and
         * initial lifecycle before writing success evidence.
         */
        if (!provisioningId.equals(saved.getId())
                || !actor.bankId().equals(saved.getBankId())
                || !companyId.equals(saved.getCompanyId())
                || !command.serviceId().equals(saved.getServiceId())
                || saved.getStatus() != CompanyServiceStatus.ENABLED
                || !Long.valueOf(1L).equals(saved.getVersion())
                || saved.getEpoch() != 1L) {

            throw new IllegalStateException(
                    "Invalid persisted provisioning state"
            );
        }

        /*
         * Mandatory success audit.
         *
         * AuditPort must participate in this transaction.
         * Do not swallow an audit exception.
         */
        auditPort.appendCompanyServiceCreationSuccess(
                new CompanyServiceCreatedAudit(
                        actor.bankId(),
                        companyId,
                        actor.actorRef(),
                        saved.getId(),
                        command.serviceId(),
                        correlationId,
                        now,
                        command.reason(),
                        saved.getStatus().name(),
                        saved.getVersion(),
                        saved.getEpoch()
                )
        );

        /*
         * The production IdempotencyService persists this
         * result after the mutation and audit succeed.
         */
        return new CommandResult(
                saved.getId().toString(),
                CREATED_STATUS
        );
    }

    /**
     * Translate only the exact company/service uniqueness
     * violation into a provisioning conflict.
     */
    private boolean isDuplicateProvisioning(
            Throwable failure
    ) {

        Throwable current = failure;

        while (current != null) {

            if (current instanceof ConstraintViolationException violation
                    && "23505".equals(violation.getSQLState())
                    && "uq_company_service_pair".equals(
                    violation.getConstraintName()
            )) {

                return true;
            }

            current = current.getCause();
        }

        return false;
    }
}