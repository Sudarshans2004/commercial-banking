package com.commercialbanking.account.application;

import com.commercialbanking.account.domain.AccountType;
import com.commercialbanking.account.infrastructure.persistence.AccountTypeRepository;
import com.commercialbanking.account.web.dto.AccountTypeCreateRequest;
import com.commercialbanking.account.web.dto.AccountTypeResponse;

import com.commercialbanking.audit.api.AccountTypeCreatedAudit;
import com.commercialbanking.audit.api.AuditPort;

import com.commercialbanking.bank.application.BankActor;
import com.commercialbanking.bank.application.BankActorWriteAuthority;
import com.commercialbanking.bank.application.BankScopePolicy;

import com.commercialbanking.common.idempotency.CommandResult;
import com.commercialbanking.common.idempotency.CommandScope;
import com.commercialbanking.common.idempotency.IdempotencyService;

import org.hibernate.exception.ConstraintViolationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Application service for creating bank-owned account products.
 *
 * Coordinates authenticated bank scope, current authority,
 * duplicate validation, persistence, mandatory success auditing
 * and retry-safe command execution.
 *
 * Related requirements: FR-002, FR-036, FR-038 and FR-041.
 */
@Service
public class AccountTypeCreationService {

    private static final Logger log =
            LoggerFactory.getLogger(
                    AccountTypeCreationService.class
            );

    private static final String CREATE_ROUTE =
            "POST /api/v1/bank/account-types";

    private final AccountTypeRepository repository;
    private final BankScopePolicy bankScopePolicy;
    private final BankActorWriteAuthority writeAuthority;
    private final AuditPort auditPort;
    private final IdempotencyService idempotencyService;

    /**
     * Creates the account product creation use case.
     */
    public AccountTypeCreationService(
            AccountTypeRepository repository,
            BankScopePolicy bankScopePolicy,
            BankActorWriteAuthority writeAuthority,
            AuditPort auditPort,
            IdempotencyService idempotencyService
    ) {

        this.repository = repository;
        this.bankScopePolicy = bankScopePolicy;
        this.writeAuthority = writeAuthority;
        this.auditPort = auditPort;
        this.idempotencyService = idempotencyService;
    }

    /**
     * Creates a new account product or returns the permitted
     * result of an identical authorized command retry.
     *
     * All business writes, success audit and command receipt
     * participate in one transaction.
     *
     * @param request incoming product creation request
     * @param idempotencyKey client retry identifier
     * @param correlationId server-validated request identifier
     * @return permitted persisted account product response
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public AccountTypeResponse createAccountType(
            AccountTypeCreateRequest request,
            String idempotencyKey,
            UUID correlationId
    ) {

        // Derive bank ownership exclusively from the
        // authenticated administrator.
        BankActor actor = bankScopePolicy.resolveActor();

        Objects.requireNonNull(
                correlationId,
                "Correlation ID is required"
        );

        // Normalize once so hashing and persistence
        // use the same business values.
        AccountTypeCreateCommand command =
                AccountTypeCreateCommand.from(request);

        CommandScope scope = new CommandScope(
                actor.bankId(),
                null,
                actor.actorRef(),
                CREATE_ROUTE
        );

        // Shared infrastructure determines whether this is
        // a new operation or a permitted command replay.
        CommandResult result =
                idempotencyService.executeOnce(
                        scope,
                        idempotencyKey,
                        command.bodyDigest(),

                        // Revalidate local administrator authority.
                        () -> writeAuthority
                                .requireCurrentAuthority(actor),

                        // Reauthorize the retained resource.
                        retainedResult -> findScopedProduct(
                                actor,
                                retainedResult
                        ),

                        // Executed only when no receipt exists.
                        () -> createProductAndAudit(
                                actor,
                                command,
                                correlationId
                        )
                );

        // Both new requests and authorized retries return
        // a permitted bank-scoped product representation.
        AccountType product = findScopedProduct(
                actor,
                result
        );

        return AccountTypeResponse.from(product);
    }

    /**
     * Executes a new product creation command and appends
     * its mandatory success audit.
     *
     * Called inside the enclosing business transaction.
     */
    private CommandResult createProductAndAudit(
            BankActor actor,
            AccountTypeCreateCommand command,
            UUID correlationId
    ) {

        validateDuplicates(
                actor.bankId(),
                command
        );

        Instant now = Instant.now();

        // The domain factory initializes the product as ACTIVE
        // and preserves its immutable business identifiers.
        AccountType product = AccountType.create(
                UUID.randomUUID(),
                actor.bankId(),
                command.productCode(),
                command.family(),
                command.displayName(),
                command.interestBearing(),
                actor.actorRef(),
                now
        );

        AccountType savedProduct;

        try {

            // Flush before auditing so database constraints
            // and the initial persisted version are established.
            savedProduct = repository.saveAndFlush(product);

        } catch (DataIntegrityViolationException exception) {

            // Pre-insertion duplicate checks are not sufficient
            // when different commands run concurrently.
            // Translate only known product uniqueness violations.
            throw translatePersistenceConflict(exception);
        }

        Long version = savedProduct.getVersion();

        if (version == null || version < 1) {

            throw new IllegalStateException(
                    "Product persistence did not establish a version"
            );
        }

        AccountTypeCreatedAudit event =
                new AccountTypeCreatedAudit(
                        actor.bankId(),
                        actor.actorRef(),
                        savedProduct.getId(),
                        correlationId,
                        Instant.now(),
                        command.reason(),
                        savedProduct.getProductCode(),
                        savedProduct.getFamily().name(),
                        savedProduct.getDisplayName(),
                        savedProduct.isInterestBearing(),
                        version
                );

        // Audit failure must propagate and roll back
        // the product insertion.
        auditPort.appendSuccess(event);

        // Do not report the transaction as committed yet.
        // IdempotencyService must still insert its receipt.
        log.debug(
                "Product and success audit inserted "
                        + "into current transaction"
        );

        return new CommandResult(
                savedProduct.getId().toString(),
                201
        );
    }

    /**
     * Checks business-level uniqueness within the bank.
     *
     * Database constraints remain the final concurrency
     * safeguard when another request inserts simultaneously.
     */
    private void validateDuplicates(
            UUID bankId,
            AccountTypeCreateCommand command
    ) {

        if (repository.existsByBankIdAndProductCode(
                bankId,
                command.productCode()
        )) {

            throw new DuplicateAccountTypeException(
                    "Product code already exists"
            );
        }

        if (repository.existsByNormalizedDisplayName(
                bankId,
                command.displayName()
        )) {

            throw new DuplicateAccountTypeException(
                    "Product display name already exists"
            );
        }
    }

    /**
     * Resolves a command result only within the current
     * authenticated bank scope.
     *
     * Never trusts a receipt's resource identifier as
     * independent proof of authorization.
     */
    private AccountType findScopedProduct(
            BankActor actor,
            CommandResult result
    ) {

        if (result.responseStatus() != 201) {

            throw new IllegalStateException(
                    "Invalid product creation receipt status"
            );
        }

        UUID productId;

        try {

            productId = UUID.fromString(result.resultRef());

        } catch (IllegalArgumentException exception) {

            throw new IllegalStateException(
                    "Invalid product creation result reference",
                    exception
            );
        }

        return repository.findByIdAndBankId(
                        productId,
                        actor.bankId()
                )
                .orElseThrow(() ->
                        new AccountTypeNotFoundException(
                                "Account product not found"
                        )
                );
    }

    /**
     * Converts known PostgreSQL uniqueness violations
     * into safe business conflicts.
     *
     * Unknown database failures remain unchanged and
     * propagate to the transaction boundary.
     */
    private RuntimeException translatePersistenceConflict(
            DataIntegrityViolationException exception
    ) {

        Throwable current = exception;

        while (current != null) {

            if (current instanceof
                    ConstraintViolationException violation
                    && "23505".equals(violation.getSQLState())) {

                String constraint =
                        violation.getConstraintName();

                if ("uq_account_type_code".equals(constraint)) {

                    return new DuplicateAccountTypeException(
                            "Product code already exists",
                            exception
                    );
                }

                if ("uq_account_type_display_name"
                        .equals(constraint)) {

                    return new DuplicateAccountTypeException(
                            "Product display name already exists",
                            exception
                    );
                }
            }

            current = current.getCause();
        }

        return exception;
    }
}