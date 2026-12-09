
package com.commercialbanking.account.application;

import com.commercialbanking.account.domain.CompanyAccountLink;

import com.commercialbanking.account.infrastructure.persistence.CompanyAccountLinkRepository;

import com.commercialbanking.audit.api.AuditPort;
import com.commercialbanking.audit.api.CompanyAccountLinkCreatedAudit;

import com.commercialbanking.bank.application.BankActor;
import com.commercialbanking.bank.application.BankScopePolicy;

import com.commercialbanking.common.idempotency.CommandDigests;
import com.commercialbanking.common.idempotency.CommandResult;
import com.commercialbanking.common.idempotency.CommandScope;
import com.commercialbanking.common.idempotency.IdempotencyService;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import com.commercialbanking.audit.api.CompanyAccountLinkDeniedAudit.Operation;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Transactional application service for creating a
 * company's digital account association.
 *
 * Coordinates:
 * - Authenticated Bank Admin authority.
 * - Company and source account ownership.
 * - Shared idempotency processing.
 * - Current domain eligibility.
 * - Digital link persistence.
 * - Mandatory success auditing.
 *
 * Requirements:
 * FR-005, FR-036, FR-037, FR-038 and FR-041.
 *
 * Architecture: A04 and Section 5.5.
 */
@Service
public class CompanyAccountLinkCreationService {

    /*
     * Stable route identifier for command receipt scope.
     *
     * Actual company identifiers are bound separately
     * through CommandScope and the canonical command.
     */
    private static final String CREATE_ROUTE =
            "POST /api/v1/bank/companies/{companyId}/links";

    private static final int CREATED_STATUS = 201;

    private final BankScopePolicy bankScopePolicy;

    private final CompanyAccountLinkDenialAudit denialAudit;

    private final CompanyAccountLinkEligibility eligibility;

    private final CompanyAccountLinkRepository linkRepository;

    private final IdempotencyService idempotencyService;

    private final AuditPort auditPort;

    public CompanyAccountLinkCreationService(
            BankScopePolicy bankScopePolicy,
            CompanyAccountLinkEligibility eligibility,
            CompanyAccountLinkRepository linkRepository,
            IdempotencyService idempotencyService,
            AuditPort auditPort,
            CompanyAccountLinkDenialAudit denialAudit
    ) {

        this.bankScopePolicy = bankScopePolicy;
        this.eligibility = eligibility;
        this.linkRepository = linkRepository;
        this.idempotencyService = idempotencyService;
        this.auditPort = auditPort;
        this.denialAudit = denialAudit;
    }

    /**
     * Creates a new digital link or returns the
     * original result of an authorized identical retry.
     *
     * READ_COMMITTED is required by the existing
     * PostgreSQL command transaction lock.
     *
     * The link, success audit and receipt must commit
     * atomically in this enclosing transaction.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public CommandResult create(
            CompanyAccountLinkCreateCommand command,
            String idempotencyKey,
            UUID correlationId
    ) {

        BankActor actor = null;

        try {

            actor = bankScopePolicy.resolveActor();

            return createAuthorized(
                    actor,
                    command,
                    idempotencyKey,
                    correlationId
            );

        } catch (RuntimeException failure) {

            // Register denial evidence before transaction rollback.
            denialAudit.record(
                    actor,
                    correlationId,
                    Operation.CREATE,
                    failure
            );

            throw failure;
        }
    }

    /**
     * Executes the creation workflow inside the transaction
     * established by the public application method.
     */
    private CommandResult createAuthorized(
            BankActor actor,
            CompanyAccountLinkCreateCommand command,
            String idempotencyKey,
            UUID correlationId
    ) {

        Objects.requireNonNull(command, "Creation command is required");

        Objects.requireNonNull(
                correlationId,
                "Correlation ID is required"
        );

        CommandDigests.keyDigest(idempotencyKey);

        // Establish authorized scope before accessing receipts.
        eligibility.requireVisible(actor, command);

        CommandScope scope = new CommandScope(
                actor.bankId(),
                command.companyId(),
                actor.actorRef(),
                CREATE_ROUTE
        );

        byte[] bodyDigest =
                CompanyAccountLinkDigest.compute(command);

        return idempotencyService.executeOnce(
                scope,
                idempotencyKey,
                bodyDigest,

                () -> eligibility.requireVisible(actor, command),

                result -> authorizeReplay(actor, command, result),

                () -> createAndAudit(actor, command, correlationId)
        );
    }
    /**
     * Performs a new link creation and success audit.
     *
     * Invoked only through the shared idempotency service
     * inside the enclosing business transaction.
     */
    private CommandResult createAndAudit(
            BankActor actor,
            CompanyAccountLinkCreateCommand command,
            UUID correlationId
    ) {

        /*
         * Validate company state, account state,
         * product eligibility and live-link uniqueness.
         *
         * All resources are protected by transaction locks.
         */
        eligibility.requireLinkable(actor, command);

        Instant now = Instant.now();

        /*
         * Create only the digital association.
         *
         * Do not insert or mutate the underlying
         * BankAccount or create user entitlements.
         */
        CompanyAccountLink link = CompanyAccountLink.link(
                UUID.randomUUID(),
                actor.bankId(),
                command.companyId(),
                command.accountId(),
                actor.actorRef(),
                command.reason(),
                now
        );

        linkRepository.insert(link);

        /*
         * Flush before auditing.
         *
         * The database partial unique index provides
         * final protection against duplicate live links.
         *
         * Hibernate initializes the persisted version
         * through the existing @PrePersist callback.
         */
        linkRepository.flush();

        if (!link.isLinked()
            || !Long.valueOf(1L).equals(link.getVersion())) {

            throw new IllegalStateException(
                    "Invalid persisted account link state"
            );
        }

        /*
         * Build audit evidence from the actual persisted
         * association rather than untrusted request values.
         */
        CompanyAccountLinkCreatedAudit event =
                new CompanyAccountLinkCreatedAudit(
                        link.getBankId(),
                        link.getCompanyId(),
                        link.getCreatedBy(),
                        link.getId(),
                        link.getAccountId(),
                        correlationId,
                        link.getCreatedAt(),
                        link.getReason(),
                        link.getVersion()
                );

        /*
         * Audit failure must propagate to the transaction.
         *
         * Never return a successful command result when
         * mandatory audit evidence could not be appended.
         */
        auditPort.appendCompanyAccountLinkCreationSuccess(
                event
        );

        /*
         * The shared IdempotencyService will persist
         * this result as a successful command receipt.
         *
         * No complete response body or sensitive account
         * information is stored in the receipt.
         */
        return new CommandResult(
                link.getId().toString(),
                CREATED_STATUS
        );
    }

    /**
     * Verifies resource-level access to the original
     * successful command result.
     *
     * Does not call requireLinkable(), because the
     * original command already created its digital link.
     */
    private void authorizeReplay(
            BankActor actor,
            CompanyAccountLinkCreateCommand command,
            CommandResult result
    ) {

        /*
         * A creation receipt must contain the original
         * successful creation response status.
         *
         * Unexpected retained data fails closed.
         */
        if (result.responseStatus() != CREATED_STATUS) {

            throw new IllegalStateException(
                    "Invalid account link receipt status"
            );
        }

        UUID originalLinkId =
                parseResultReference(result.resultRef());

        /*
         * Current actor, company and account ownership
         * have been reauthorized by the shared service's
         * authorizeCommand callback.
         *
         * Now independently authorize the actual
         * retained digital association.
         */
        CompanyAccountLink originalLink = linkRepository
                .findByIdAndCompanyIdAndBankId(
                        originalLinkId,
                        command.companyId(),
                        actor.bankId()
                )
                .orElseThrow(() ->
                        new BankAccountNotFoundException(
                                "Resource not found"
                        )
                );

        /*
         * Protect against inconsistent retained results.
         *
         * The receipt must reference the same source
         * account represented by the canonical command.
         */
        if (!command.accountId().equals(
                originalLink.getAccountId()
        )) {

            throw new BankAccountNotFoundException(
                    "Resource not found"
            );
        }

        /*
         * Current and historical links remain visible
         * to an authorized Bank Admin.
         *
         * Returning the original ID does not reactivate
         * an ENDED link or restore account access.
         */
    }

    /**
     * Parses only canonical UUID resource references.
     *
     * Invalid retained receipt data represents an
     * internal integrity failure, not malformed
     * external request input.
     */
    private UUID parseResultReference(String resultRef) {

        try {

            UUID resultId = UUID.fromString(resultRef);

            if (!resultId.toString().equals(resultRef)
                || resultId.equals(new UUID(0L, 0L))) {

                throw new IllegalArgumentException(
                        "Invalid resource reference"
                );
            }

            return resultId;

        } catch (IllegalArgumentException exception) {

            throw new IllegalStateException(
                    "Invalid account link receipt reference",
                    exception
            );
        }
    }
}
