
package com.commercialbanking.account.application;

import com.commercialbanking.account.domain.BankAccount;
import com.commercialbanking.account.domain.BankAccountStatus;
import com.commercialbanking.account.infrastructure.persistence.BankAccountRepository;

import com.commercialbanking.audit.api.AuditPort;
import com.commercialbanking.audit.api.BankAccountMaintainedAudit;
import com.commercialbanking.audit.api.BankAccountMaintainedAudit.AccountState;
import com.commercialbanking.audit.api.BankAccountDeniedAudit.DenialReason;

import com.commercialbanking.bank.application.BankActor;
import com.commercialbanking.bank.application.BankActorWriteAuthority;
import com.commercialbanking.bank.application.BankScopePolicy;
import com.commercialbanking.bank.application.UnauthorizedBankAdminException;

import jakarta.persistence.OptimisticLockException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Application service for maintaining existing
 * source bank accounts.
 *
 * Supports:
 * - Account title and purpose correction.
 * - Account suspension.
 * - Account restoration.
 * - Permanent account closure.
 *
 * This service does not create bank accounts,
 * transfer legal ownership or restore user grants.
 *
 * Successful mutations and success audits must
 * commit within the same database transaction.
 *
 * Denied operations are recorded independently
 * of the rejected business transaction.
 *
 * Related requirements:
 * FR-006 - Account classification.
 * FR-025 - Account lifecycle and history.
 * FR-028 - Restoration review.
 * FR-036 - Tenant isolation.
 * FR-037 - Concurrent updates.
 * FR-038 - Audit integrity.
 *
 * Architecture: A04.
 */
@Service
public class BankAccountMaintenanceService {

    private static final Logger log =
            LoggerFactory.getLogger(
                    BankAccountMaintenanceService.class
            );

    private final BankAccountRepository repository;

    private final BankScopePolicy bankScopePolicy;

    private final BankActorWriteAuthority writeAuthority;

    private final AuditPort auditPort;

    private final BankAccountDenialAudit denialAudit;

    /**
     * Reuses the existing bank authorization,
     * account persistence and shared audit infrastructure.
     *
     * Success auditing and denial auditing are separate
     * because they have different transaction requirements.
     */
    public BankAccountMaintenanceService(

            BankAccountRepository repository,

            BankScopePolicy bankScopePolicy,

            BankActorWriteAuthority writeAuthority,

            AuditPort auditPort,

            BankAccountDenialAudit denialAudit

    ) {

        this.repository = repository;

        this.bankScopePolicy = bankScopePolicy;

        this.writeAuthority = writeAuthority;

        this.auditPort = auditPort;

        this.denialAudit = denialAudit;
    }

    /**
     * Corrects descriptive source account metadata.
     *
     * Metadata maintenance must not change:
     * - Legal ownership.
     * - Source account identity.
     * - Product identity.
     * - Lifecycle status.
     * - Authorization epoch.
     *
     * Successful mutation and audit insertion must
     * participate in the same database transaction.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public BankAccountMaintenanceResult maintainMetadata(

            BankAccountMaintenanceCommand.Metadata command,

            UUID correlationId

    ) {

        /*
         * Resolve trusted administrator identity.
         *
         * Never accept administrator identity or bank scope
         * from the external maintenance request.
         *
         * Failed identity resolution is recorded through
         * sanitized unscoped security logging.
         */
        BankActor actor =
                resolveActorForMaintenance(correlationId);

        Objects.requireNonNull(
                command,
                "Account maintenance command is required"
        );

        // Reject malformed text before attempting persistence.
        validatePersistableText(command.title());

        validatePersistableText(command.reason());

        /*
         * Revalidate administrator authority,
         * acquire the account row lock and verify version.
         *
         * Authorization denials are independently audited.
         */
        BankAccount account = loadForMaintenance(

                actor,

                command.accountId(),

                command.expectedVersion(),

                correlationId
        );

        /*
         * Capture previous values independently of
         * the mutable managed Hibernate entity.
         */
        AccountState before = snapshot(account);

        Instant now = Instant.now();

        boolean changed = account.updateMetadata(

                command.title(),

                command.purpose(),

                command.reason(),

                now
        );

        /*
         * An unchanged request must not increment the
         * version or create a misleading success audit.
         *
         * Follows the existing account-product
         * maintenance convention.
         */
        if (!changed) {

            throw new InvalidBankAccountMaintenanceException(
                    "No account metadata changes requested"
            );
        }

        return completeMaintenance(

                actor,

                account,

                before,

                command.reason(),

                correlationId
        );
    }

    /**
     * Performs a permitted source account lifecycle
     * transition.
     *
     * ACTIVE -> SUSPENDED
     * ACTIVE -> CLOSED
     * SUSPENDED -> ACTIVE
     * SUSPENDED -> CLOSED
     *
     * CLOSED is terminal.
     *
     * Suspension and closure advance the security epoch.
     * Restoration preserves the advanced epoch so that
     * previously reviewed access is not silently restored.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public BankAccountMaintenanceResult maintainLifecycle(

            BankAccountMaintenanceCommand.Lifecycle command,

            UUID correlationId

    ) {

        /*
         * Use the same trusted identity resolution
         * and denial auditing as metadata maintenance.
         */
        BankActor actor =
                resolveActorForMaintenance(correlationId);

        Objects.requireNonNull(
                command,
                "Account lifecycle command is required"
        );

        validatePersistableText(command.reason());

        /*
         * Validate current administrator authority,
         * bank scope and expected resource version.
         *
         * Pass the correlation ID so rejected operations
         * can be traced through independent audit evidence.
         */
        BankAccount account = loadForMaintenance(

                actor,

                command.accountId(),

                command.expectedVersion(),

                correlationId
        );

        BankAccountStatus currentStatus =
                account.getStatus();

        BankAccountStatus targetStatus =
                command.targetStatus();

        /*
         * Validate the transition using the actual
         * locked database state, not a client-supplied
         * current status.
         *
         * Same-state lifecycle requests are not mutations.
         */
        if (currentStatus == targetStatus
                || !currentStatus.canTransitionTo(
                targetStatus
        )) {

            throw new BankAccountLifecycleConflictException(
                    "Invalid source account lifecycle transition"
            );
        }

        AccountState before = snapshot(account);

        Instant now = Instant.now();

        /*
         * Reuse the domain lifecycle methods.
         *
         * The domain entity owns lifecycle and epoch
         * management. Do not duplicate or manually
         * modify those fields here.
         */
        switch (targetStatus) {

            case ACTIVE -> account.restore(

                    command.reason(),

                    now
            );

            case SUSPENDED -> account.suspend(

                    command.reason(),

                    now
            );

            case CLOSED -> account.close(

                    command.reason(),

                    now
            );
        }

        /*
         * Do not delete digital account links,
         * assignments, grants or limit history.
         *
         * Effective authorization must evaluate the
         * current account status and review epochs.
         */
        return completeMaintenance(

                actor,

                account,

                before,

                command.reason(),

                correlationId
        );
    }

    /**
     * Resolves trusted Bank Admin identity.
     *
     * When identity resolution fails, no trustworthy
     * bank scope is available for database auditing.
     *
     * Record a sanitized security event and preserve
     * the original authorization exception.
     */
    private BankActor resolveActorForMaintenance(
            UUID correlationId
    ) {

        Objects.requireNonNull(
                correlationId,
                "Correlation ID is required"
        );

        try {

            return bankScopePolicy.resolveActor();

        } catch (UnauthorizedBankAdminException exception) {

            /*
             * Do not invent a bank ID or attempt to
             * derive bank ownership from the target account.
             */
            denialAudit.recordUnscopedDenial(
                    correlationId
            );

            // Preserve the original HTTP 403 mapping.
            throw exception;
        }
    }

    /**
     * Revalidates Bank Admin authority, loads the scoped
     * source account and checks the expected version.
     *
     * Denial evidence is captured only from a trusted
     * server-resolved Bank Actor.
     *
     * Related requirements:
     * FR-036 - Tenant isolation.
     * FR-037 - Concurrent updates.
     * FR-038 - Audit integrity.
     */
    private BankAccount loadForMaintenance(

            BankActor actor,

            UUID accountId,

            long expectedVersion,

            UUID correlationId

    ) {

        /*
         * Revalidate current local administrator authority
         * inside the business transaction.
         *
         * Protects against changes to administrator
         * authority during the business operation.
         */
        try {

            writeAuthority.requireCurrentAuthority(actor);

        } catch (UnauthorizedBankAdminException exception) {

            /*
             * The actor was previously resolved, but current
             * write authority has been withdrawn or rejected.
             *
             * Record only the previously established
             * actor and bank identity.
             *
             * The denial coordinator persists the event
             * independently after transaction completion.
             */
            denialAudit.recordScopedDenial(

                    actor,

                    correlationId,

                    DenialReason.ACTION_FORBIDDEN
            );

            // Do not continue to account persistence.
            throw exception;
        }

        /*
         * Apply tenant isolation directly in the query.
         *
         * The repository uses PESSIMISTIC_WRITE,
         * retaining the account row lock until the
         * enclosing transaction completes.
         *
         * Missing and foreign accounts must remain
         * indistinguishable to the caller.
         */
        BankAccount account = repository
                .lockByIdAndBankId(

                        accountId,

                        actor.bankId()

                )
                .orElseThrow(() -> {

                    /*
                     * Record denial under the caller's
                     * verified bank scope.
                     *
                     * Do not query the foreign account,
                     * disclose its owner or retain its
                     * ID in the denial audit event.
                     */
                    denialAudit.recordScopedDenial(

                            actor,

                            correlationId,

                            DenialReason.RESOURCE_NOT_FOUND
                    );

                    return new BankAccountNotFoundException(
                            "Bank account not found"
                    );
                });

        Long currentVersion =
                account.getVersion();

        if (currentVersion == null
                || currentVersion < 1) {

            throw new IllegalStateException(
                    "Persisted account version is required"
            );
        }

        /*
         * Validate the client's If-Match version
         * after acquiring the database lock.
         *
         * The lock alone does not prevent a stale
         * client from overwriting a newer update.
         *
         * A stale version is a precondition failure,
         * not an authorization denial.
         */
        if (currentVersion.longValue()
                != expectedVersion) {

            throw new OptimisticLockException(
                    "Bank account version has changed"
            );
        }

        return account;
    }

    /**
     * Flushes the account mutation and appends mandatory
     * before/after audit evidence.
     *
     * Both operations remain inside the transaction
     * established by the public application method.
     */
    private BankAccountMaintenanceResult completeMaintenance(

            BankActor actor,

            BankAccount account,

            AccountState before,

            String reason,

            UUID correlationId

    ) {

        /*
         * Force Hibernate to execute the update and
         * increment the managed @Version attribute.
         *
         * A flush is not a transaction commit.
         */
        repository.flush();

        AccountState after =
                snapshot(account);

        BankAccountMaintainedAudit event =
                new BankAccountMaintainedAudit(

                        actor.bankId(),

                        actor.actorRef(),

                        account.getId(),

                        correlationId,

                        Instant.now(),

                        reason,

                        before,

                        after
                );

        /*
         * AuditWriter requires the current transaction.
         *
         * Do not suppress an audit persistence exception.
         * If this operation fails, Spring must roll back
         * the account mutation and its version increment.
         */
        auditPort.appendBankAccountMaintenanceSuccess(
                event
        );

        // Do not log sensitive account data or audit reasons.
        log.debug(
                "Bank account maintenance and audit "
                        + "written into current transaction"
        );

        return BankAccountMaintenanceResult.from(
                account
        );
    }

    /**
     * Captures only explicitly permitted audit attributes.
     *
     * Source account identifiers, ownership references
     * and credentials are not included.
     */
    private AccountState snapshot(
            BankAccount account
    ) {

        Long version =
                account.getVersion();

        if (version == null || version < 1) {

            throw new IllegalStateException(
                    "Persisted account version is required"
            );
        }

        return new AccountState(

                account.getTitle(),

                account.getPurpose().name(),

                account.getStatus().name(),

                version,

                account.getEpoch()
        );
    }

    /**
     * Rejects text that cannot be safely persisted
     * in PostgreSQL or represented in the audit event.
     *
     * Complements the existing command length and
     * required-field validation.
     */
    private void validatePersistableText(
            String value
    ) {

        if (value == null
                || value.indexOf('\0') >= 0
                || !StandardCharsets.UTF_8
                .newEncoder()
                .canEncode(value)) {

            throw new InvalidBankAccountMaintenanceException(
                    "Account maintenance text is invalid"
            );
        }
    }
}
