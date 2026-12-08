package com.commercialbanking.user.infrastructure.idempotency;

import com.commercialbanking.common.idempotency.CommandResult;
import com.commercialbanking.common.idempotency.CommandScope;
import com.commercialbanking.common.idempotency.IdempotencyConflictException;
import com.commercialbanking.common.idempotency.IdempotencyService;

import com.commercialbanking.user.application.MemberCommandException;
import com.commercialbanking.user.application.port.CompanyUserCreationAuthority;
import com.commercialbanking.user.application.port.CompanyUserCreationAuthority.CreationScope;
import com.commercialbanking.user.application.port.CompanyUserCreationReceipts;
import com.commercialbanking.user.persistence.CompanyUserRepository;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Connects company user creation to the shared
 * command receipt infrastructure.
 *
 * Does not implement independent receipt persistence,
 * key hashing, expiry or concurrency management.
 */
@Component
public class SharedCompanyUserCreationReceipts
        implements CompanyUserCreationReceipts {
    private static final Logger log =
            LoggerFactory.getLogger(
                    SharedCompanyUserCreationReceipts.class
            );

    private final IdempotencyService idempotencyService;

    private final CompanyUserCreationAuthority authority;

    private final CompanyUserRepository repository;

    public SharedCompanyUserCreationReceipts(
            IdempotencyService idempotencyService,
            CompanyUserCreationAuthority authority,
            CompanyUserRepository repository) {

        this.idempotencyService =
                Objects.requireNonNull(idempotencyService);

        this.authority =
                Objects.requireNonNull(authority);

        this.repository =
                Objects.requireNonNull(repository);
    }

    /**
     * Executes or replays a company user creation command.
     *
     * Must participate in the existing member creation
     * transaction. Receipt persistence must never commit
     * independently of member creation and audit.
     */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID execute(
            CreationScope scope,
            String route,
            String idempotencyKey,
            byte[] bodyDigest,
            Instant now,
            Supplier<UUID> create) {

        Objects.requireNonNull(scope);
        Objects.requireNonNull(create);

        // Convert the server-resolved User module scope
        // into the shared command receipt scope.
        CommandScope commandScope = new CommandScope(
                scope.bankId(),
                scope.companyId(),
                scope.actorRef(),
                route
        );

        try {

            CommandResult result =
                    idempotencyService.executeOnce(

                            commandScope,

                            // Pass the original validated key.
                            // Common handles SHA-256 hashing.
                            idempotencyKey,

                            // Preserve User-specific canonical
                            // request digest encoding.
                            bodyDigest,

                            // Revalidate authority before and
                            // after acquiring the command lock.
                            () -> requireSameScope(scope),

                            // Verify that a retained receipt
                            // points to an accessible member.
                            retainedResult ->
                                    authorizeReplay(
                                            scope,
                                            retainedResult
                                    ),

                            // Execute member creation and audit
                            // only for a new command.
                            () -> {

                                UUID memberId = create.get();

                                if (memberId == null) {
                                    throw MemberCommandException
                                            .unavailable();
                                }

                                // Convert User module result into
                                // the shared successful result.
                                return new CommandResult(
                                        memberId.toString(),
                                        201
                                );
                            }
                    );

            return requireMemberId(result);

        } catch (IdempotencyConflictException exception) {

            // The retained key has expired or the incoming
            // request differs from the original command.
            throw new MemberCommandException(
                    409,
                    "STATE_CONFLICT",
                    "Idempotency key cannot be reused "
                            + "for this request. Use a new key."
            );

        } catch (IllegalStateException exception) {

            // Inconsistent internal command state must fail closed.
            // Never expose receipt timestamps, digests, raw keys
            // or internal exception messages to the client.
            log.error(
                    "Company user creation encountered "
                            + "an inconsistent command execution state"
            );

            MemberCommandException failure =
                    MemberCommandException.unavailable();

            // Preserve the original cause for internal diagnostics.
            failure.initCause(exception);

            // Propagate the failure so the enclosing business
            // transaction cannot commit partial changes.
            throw failure;
        }
    }

    /**
     * Revalidates the current authenticated administrator.
     *
     * The command cannot continue if authorization has
     * changed to a different bank, company or actor.
     */
    private void requireSameScope(CreationScope expected) {

        CreationScope current =
                authority.requireCreationScope();

        if (current == null) {
            throw MemberCommandException.unavailable();
        }

        if (!expected.equals(current)) {

            throw new AccessDeniedException(
                    "Company administrator authority is required"
            );
        }
    }

    /**
     * Authorizes the member referenced by an existing receipt.
     *
     * A matching receipt alone does not grant access
     * to a member belonging to another company.
     */
    private void authorizeReplay(
            CreationScope scope,
            CommandResult result) {

        UUID memberId = requireMemberId(result);

        // Never retrieve the member using its ID alone.
        repository.findByIdAndCompanyId(
                memberId,
                scope.companyId()
        ).orElseThrow(MemberCommandException::notFound);
    }

    /**
     * Validates the shared command result before exposing
     * its member identifier to the application service.
     */
    private UUID requireMemberId(CommandResult result) {

        if (result == null
                || result.responseStatus() != 201
                || result.resultRef() == null) {

            throw MemberCommandException.unavailable();
        }

        try {

            UUID memberId =
                    UUID.fromString(result.resultRef());

            // Reject malformed or noncanonical retained IDs.
            if (!memberId.toString().equals(result.resultRef())) {
                throw MemberCommandException.unavailable();
            }

            return memberId;

        } catch (IllegalArgumentException exception) {

            // Invalid stored receipt data is an internal
            // failure, not a malformed client request.
            throw MemberCommandException.unavailable();
        }
    }
}