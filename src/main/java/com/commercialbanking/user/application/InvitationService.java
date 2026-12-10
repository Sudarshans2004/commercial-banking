package com.commercialbanking.user.application;

import com.commercialbanking.audit.api.AuditPort;
import com.commercialbanking.audit.api.InvitationAudit;

import com.commercialbanking.common.idempotency.CommandDigests;
import com.commercialbanking.common.idempotency.CommandResult;
import com.commercialbanking.common.idempotency.CommandScope;
import com.commercialbanking.common.idempotency.IdempotencyConflictException;
import com.commercialbanking.common.idempotency.IdempotencyService;

import com.commercialbanking.user.application.port.CompanyUserCreationAuthority;
import com.commercialbanking.user.application.port.CompanyUserCreationAuthority.CreationScope;
import com.commercialbanking.user.application.port.CompanyUserSessionActivity;
import com.commercialbanking.user.application.port.InvitationDispatch;

import com.commercialbanking.user.persistence.Invitation;
import com.commercialbanking.user.persistence.InvitationRepository;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;

import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Application service responsible for authorized company
 * member invitation issuance and intentional replacement.
 *
 * Invitation mutations, successful audit evidence and
 * command receipts must commit atomically.
 *
 * External delivery begins only after successful commit.
 *
 * This service must not activate members, bind external
 * identities or grant permissions.
 */
@Service
public class InvitationService {

    private static final Logger log =
            LoggerFactory.getLogger(InvitationService.class);

    // Canonical route used by the shared command receipt system.
    private static final String INVITATION_ROUTE =
            "POST /api/v1/company/users/{id}/invitations";

    private final CompanyUserCreationAuthority authority;

    private final CompanyUserSessionActivity sessionActivity;

    private final InvitationRepository invitations;

    private final IdempotencyService receipts;

    private final AuditPort audit;

    private final ObjectProvider<InvitationDispatch> dispatchers;

    private final Clock clock;

    public InvitationService(
            CompanyUserCreationAuthority authority,
            CompanyUserSessionActivity sessionActivity,
            InvitationRepository invitations,
            IdempotencyService receipts,
            AuditPort audit,
            ObjectProvider<InvitationDispatch> dispatchers,
            ObjectProvider<Clock> clocks) {

        this.authority = authority;
        this.sessionActivity = sessionActivity;
        this.invitations = invitations;
        this.receipts = receipts;
        this.audit = audit;
        this.dispatchers = dispatchers;

        // Allow deterministic time in tests while using
        // server-controlled UTC time in production.
        this.clock = clocks.getIfAvailable(Clock::systemUTC);
    }

    /**
     * Issues or intentionally replaces a member invitation.
     *
     * @param memberId intended company member
     * @param previousInvitationId expected previous issue,
     *                             null for initial issuance
     * @param key client-supplied idempotency key
     * @param tags If-Match header values
     * @param correlationId trusted request correlation ID
     *
     * @return safe invitation metadata without credentials
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Invitation.Metadata issue(
            UUID memberId,
            UUID previousInvitationId,
            String key,
            List<String> tags,
            UUID correlationId) {

        // STEP 1:
        // Reuse the existing protected primary administrator
        // authorization mechanism.
        //
        // This also establishes the existing company,
        // actor and primary role authorization locks.
        CreationScope scope =
                authority.requireCreationScope();

        if (scope == null || correlationId == null) {

            throw MemberCommandException.unavailable();
        }

        if (memberId == null) {

            throw malformed();
        }

        // STEP 2:
        // Validate the incoming retry key before accessing
        // the command receipt infrastructure.
        validateIdempotencyKey(key);

        UUID companyId = scope.companyId();

        // STEP 3:
        // Lock the target member inside the authorized tenant.
        //
        // A missing or foreign member receives the same 404.
        InvitationRepository.Target target =
                invitations.lock(
                        companyId,
                        memberId
                ).orElseThrow(
                        MemberCommandException::notFound
                );

        // Only ordinary, unbound INVITED members
        // with pending MFA enrollment qualify.
        //
        // Protected primary administrators are excluded.
        if (!target.eligible()
                || memberId.toString().equals(scope.actorRef())) {

            throw conflict();
        }

        // STEP 4:
        // Bind retry protection to the authenticated actor,
        // bank, company and canonical operation.
        CommandScope commandScope = new CommandScope(
                scope.bankId(),
                companyId,
                scope.actorRef(),
                INVITATION_ROUTE
        );

        // Include both the intended member and expected
        // predecessor in the canonical command fingerprint.
        //
        // Reusing a key for another member or a different
        // replacement must produce a conflict.
        byte[] fingerprint = CommandDigests.bodyDigest(
                "invite-v1",
                memberId.toString(),
                String.valueOf(previousInvitationId)
        );

        try {

            // STEP 5:
            // Reuse Developer 1's production idempotency service.
            //
            // It owns command locking, receipt expiration,
            // fingerprint comparison and receipt persistence.
            CommandResult result = receipts.executeOnce(

                    commandScope,

                    key,

                    fingerprint,

                    // Revalidate the same authority before
                    // and after acquiring the command lock.
                    () -> requireSameScope(scope),

                    // Verify that an existing receipt points
                    // to an invitation belonging to this member.
                    retained -> authorizeReplay(
                            companyId,
                            memberId,
                            retained
                    ),

                    // Execute only when no matching
                    // successful command receipt exists.
                    () -> issueFresh(
                            scope,
                            memberId,
                            previousInvitationId,
                            tags,
                            correlationId,
                            target
                    )
            );

            // STEP 6:
            // Both fresh commands and authorized replays
            // return only current scoped invitation metadata.
            UUID invitationId = requireInvitationId(result);

            Invitation.Metadata metadata =
                    invitations.get(
                            companyId,
                            memberId,
                            invitationId
                    ).metadata();

            // STEP 7:
            // Record authenticated session activity only
            // after successful command processing.
            //
            // A revoked, expired or unverifiable session
            // must cause the enclosing transaction to fail.
            sessionActivity.recordCreationActivity();

            return metadata;

        } catch (IdempotencyConflictException exception) {

            // Changed command input or expired retained key.
            throw new MemberCommandException(
                    409,
                    "STATE_CONFLICT",
                    "Idempotency key cannot be reused "
                            + "for this request. Use a new key."
            );

        } catch (IllegalStateException
                 | IllegalArgumentException exception) {

            // Never expose internal receipt, persistence
            // or credential-related error information.
            log.error(
                    "Invitation command encountered "
                            + "an inconsistent execution state"
            );

            throw MemberCommandException.unavailable();
        }
    }

    /**
     * Executes a fresh invitation command.
     *
     * This method must only be invoked by the shared
     * idempotency service's fresh-command callback.
     */
    private CommandResult issueFresh(
            CreationScope scope,
            UUID memberId,
            UUID previousInvitationId,
            List<String> tags,
            UUID correlationId,
            InvitationRepository.Target target) {

        UUID companyId = scope.companyId();

        // STEP 1:
        // Fresh writes require the current member ETag.
        //
        // Authorized replays do not repeat this fresh-write
        // precondition because they perform no new mutation.
        validatePrecondition(
                tags,
                memberId,
                target.version()
        );

        // STEP 2:
        // Retrieve and lock the currently issued invitation.
        UUID currentInvitationId = invitations.current(
                companyId,
                memberId
        );

        // Initial issuance is permitted only when there
        // is no currently ISSUED invitation.
        //
        // Replacement must explicitly identify the current
        // issue, including an expired issue that remains ISSUED.
        if (!Objects.equals(
                previousInvitationId,
                currentInvitationId
        )) {

            throw conflict();
        }

        // STEP 3:
        // Fail safely when no supported dispatcher is available.
        //
        // Do not create an undeliverable invitation merely
        // because the application can generate a credential.
        InvitationDispatch dispatcher =
                dispatchers.getIfUnique();

        if (dispatcher == null || !dispatcher.available()) {

            throw MemberCommandException.unavailable();
        }

        // Post-commit dispatch requires an actual Spring
        // transaction with transaction synchronization enabled.
        if (!TransactionSynchronizationManager
                .isActualTransactionActive()

                || !TransactionSynchronizationManager
                .isSynchronizationActive()) {

            throw MemberCommandException.unavailable();
        }

        // STEP 4:
        // Generate independent server-controlled identifiers
        // and credentials for this new invitation.
        UUID invitationId = UUID.randomUUID();

        String rawToken =
                InvitationTokenGenerator.generate();

        byte[] tokenDigest =
                InvitationTokenGenerator.digest(rawToken);

        // PostgreSQL timestamps use microsecond precision.
        Instant now = clock.instant()
                .truncatedTo(ChronoUnit.MICROS);

        Instant expiresAt =
                now.plus(Duration.ofHours(24));

        // STEP 5:
        // Persist only the credential digest.
        //
        // The repository revokes any expected predecessor
        // before inserting the new ISSUED invitation.
        invitations.issue(
                companyId,
                memberId,
                previousInvitationId,
                invitationId,
                tokenDigest,
                scope.actorRef(),
                now
        );

        // STEP 6:
        // Append mandatory successful audit evidence
        // within the same PostgreSQL transaction.
        audit.appendInvitationSuccess(
                new InvitationAudit(
                        scope.bankId(),
                        companyId,
                        scope.actorRef(),
                        memberId,
                        invitationId,
                        previousInvitationId,
                        now,
                        correlationId
                )
        );

        // STEP 7:
        // Register delivery only for a fresh issuance.
        //
        // Spring invokes afterCommit only when the enclosing
        // database transaction commits successfully.
        registerDelivery(
                dispatcher,
                scope,
                memberId,
                invitationId,
                target.email(),
                rawToken,
                expiresAt
        );

        // STEP 8:
        // The shared service will persist this reference
        // in the command receipt.
        //
        // Never include raw credentials in a receipt.
        return new CommandResult(
                invitationId.toString(),
                201
        );
    }

    /**
     * Revalidates the administrator's current authority
     * without accepting a changed tenant or actor.
     */
    private void requireSameScope(CreationScope expected) {

        CreationScope current =
                authority.requireCreationScope();

        if (!expected.equals(current)) {

            throw new AccessDeniedException(
                    "Company administrator authority changed"
            );
        }
    }

    /**
     * Verifies retained result ownership before replay.
     */
    private void authorizeReplay(
            UUID companyId,
            UUID memberId,
            CommandResult retained) {

        UUID invitationId =
                requireInvitationId(retained);

        // Tenant and member scope must both match.
        // A receipt alone does not establish authorization.
        invitations.get(
                companyId,
                memberId,
                invitationId
        );
    }

    /**
     * Validates a retained command result without exposing
     * inconsistent internal receipt information.
     */
    private UUID requireInvitationId(
            CommandResult result) {

        if (result == null
                || result.responseStatus() != 201) {

            throw MemberCommandException.unavailable();
        }

        try {

            UUID invitationId =
                    UUID.fromString(result.resultRef());

            // Reject malformed or noncanonical UUID values.
            if (!invitationId.toString()
                    .equals(result.resultRef())) {

                throw MemberCommandException.unavailable();
            }

            return invitationId;

        } catch (IllegalArgumentException exception) {

            throw MemberCommandException.unavailable();
        }
    }

    /**
     * Validates the idempotency key using the shared
     * command digest conventions.
     */
    private static void validateIdempotencyKey(
            String key) {

        try {

            CommandDigests.keyDigest(key);

            // Match existing D2.2 validation and reject
            // ambiguous comma-separated header values.
            if (key.indexOf(',') >= 0) {

                throw new IllegalArgumentException();
            }

        } catch (IllegalArgumentException exception) {

            throw new MemberCommandException(
                    400,
                    "REQUEST_MALFORMED",
                    "A valid Idempotency-Key is required."
            );
        }
    }

    /**
     * Checks the resource-specific concurrency precondition
     * for fresh invitation commands.
     */
    private static void validatePrecondition(
            List<String> tags,
            UUID memberId,
            long version) {

        if (tags == null || tags.isEmpty()) {

            throw new MemberCommandException(
                    428,
                    "PRECONDITION_REQUIRED",
                    "If-Match is required."
            );
        }

        if (tags.size() != 1
                || !MemberVersionTag.isStrong(
                tags.getFirst()
        )) {

            throw malformed();
        }

        if (!MemberVersionTag.format(memberId, version)
                .equals(tags.getFirst())) {

            throw new MemberCommandException(
                    412,
                    "PRECONDITION_FAILED",
                    "Reload the member before "
                            + "issuing an invitation."
            );
        }
    }

    /**
     * Hands a newly issued credential to the dispatcher
     * only after successful database commit.
     */
    private void registerDelivery(
            InvitationDispatch dispatcher,
            CreationScope scope,
            UUID memberId,
            UUID invitationId,
            String storedEmail,
            String rawToken,
            Instant expiresAt) {

        TransactionSynchronizationManager
                .registerSynchronization(

                        new TransactionSynchronization() {

                            @Override
                            public void afterCommit() {

                                try {

                                    dispatcher.dispatch(
                                            scope.bankId(),
                                            scope.companyId(),
                                            memberId,
                                            invitationId,
                                            storedEmail,
                                            rawToken,
                                            expiresAt
                                    );

                                } catch (RuntimeException exception) {

                                    // The issuance transaction
                                    // has already committed.
                                    //
                                    // Leave unconfirmed delivery
                                    // for reconciliation.
                                    //
                                    // Provider exceptions may
                                    // contain sensitive data,
                                    // so do not log their payload.
                                    log.warn(
                                            "Invitation delivery requires "
                                                    + "reconciliation for issue {}",
                                            invitationId
                                    );
                                }
                            }
                        }
                );
    }

    private static MemberCommandException malformed() {

        return new MemberCommandException(
                400,
                "REQUEST_MALFORMED",
                "Invalid invitation command."
        );
    }

    private static MemberCommandException conflict() {

        return new MemberCommandException(
                409,
                "STATE_CONFLICT",
                "Check member eligibility and "
                        + "the previous invitation reference."
        );
    }
}