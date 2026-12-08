package com.commercialbanking.user.application;

import com.commercialbanking.user.application.port.*;
import com.commercialbanking.user.persistence.CompanyUserCreator;
import com.commercialbanking.user.persistence.CompanyUserRepository;
import jakarta.validation.Validator;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CompanyUserMemberService {

    public static final String CREATE_ROUTE =
            "POST /api/v1/company/users";
    // Proposed shared command-key length convention.
// Prevent unnecessarily large client-supplied keys.
    private static final int MAX_IDEMPOTENCY_KEY_LENGTH = 128;

    private final ObjectProvider<CompanyUserListAuthority>
            readAuthority;

    private final ObjectProvider<CompanyUserCreationAuthority>
            creationAuthority;

    private final ObjectProvider<CompanyUserCreationAudit>
            audit;

    private final ObjectProvider<CompanyUserCreationReceipts>
            receipts;

    private final ObjectProvider<Clock> clocks;

    private final CompanyUserRepository repository;
    private final CompanyUserCreator creator;
    private final Validator validator;

    // Records qualifying activity through the shared
// banking session-management infrastructure.
    private final CompanyUserSessionActivity sessionActivity;

    public CompanyUserMemberService(
            ObjectProvider<CompanyUserListAuthority> readAuthority,
            ObjectProvider<CompanyUserCreationAuthority> creationAuthority,
            ObjectProvider<CompanyUserCreationAudit> audit,
            ObjectProvider<CompanyUserCreationReceipts> receipts,
            ObjectProvider<Clock> clocks,
            CompanyUserRepository repository,
            CompanyUserCreator creator,
            Validator validator,
            CompanyUserSessionActivity sessionActivity) {

        this.readAuthority = readAuthority;
        this.creationAuthority = creationAuthority;
        this.audit = audit;
        this.receipts = receipts;
        this.clocks = clocks;
        this.repository = repository;
        this.creator = creator;
        this.validator = validator;

        // Require the session activity adapter as an
        // application service dependency.
        this.sessionActivity = sessionActivity;
    }

    @Transactional(
            readOnly = true,
            isolation = Isolation.REPEATABLE_READ)
    public CompanyUserSummary detail(UUID id) {

        UUID companyId = require(readAuthority)
                .requireActivePrimaryCompanyId();

        if (companyId == null) {
            throw MemberCommandException.unavailable();
        }

        return scopedDetail(id, companyId);
    }

    // Revalidate current administrator authority using committed
    // database state and hold authorization locks until completion.
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public CompanyUserSummary create(
            CreateCompanyUser request,
            String key,
            UUID correlationId) {

        var scope = require(creationAuthority)
                .requireCreationScope();

        if (scope == null) {
            throw MemberCommandException.unavailable();
        }

        // Require all shared dependencies before inserting any member.
        var auditWriter = require(audit);
        var receiptService = require(receipts);

        if (request == null
                || !validator.validate(request).isEmpty()) {

            throw MemberCommandException.invalid();
        }

        validateIdempotencyKey(key);

        if (correlationId == null) {
            throw MemberCommandException.unavailable();
        }

        Instant now = clocks.getIfAvailable(
                Clock::systemUTC).instant();

        UUID resultId = receiptService.execute(
                scope,
                CREATE_ROUTE,

                // Pass the validated original key.
                // Shared idempotency infrastructure owns key hashing.
                key,

                // User-specific canonical request representation.
                MemberCreationDigest.body(request),

                now,
                () -> {

                    UUID id = UUID.randomUUID();

                    creator.insert(
                            id,
                            scope.companyId(),
                            scope.actorRef(),
                            now,
                            request);

                    auditWriter.memberCreated(
                            scope,
                            id,
                            now,
                            correlationId);

                    return id;
                });

        if (resultId == null) {
            throw MemberCommandException.unavailable();
        }

        // Both newly created members and idempotent replays
        // must be retrieved through the current authorized tenant.
        CompanyUserSummary result =
                scopedDetail(resultId, scope.companyId());

        // Record activity only after authorization, validation,
        // receipt processing and tenant-scoped retrieval succeed.
        //
        // If the session has expired, been revoked or cannot be
        // verified, the adapter throws an exception.
        //
        // The exception propagates through the active transaction,
        // rolling back any new member, audit and receipt writes.
        sessionActivity.recordCreationActivity();

        // Spring commits the transaction before returning
        // the successful result to the controller.
        return result;
    }
    /**
     * Validates the raw client-supplied idempotency key
     * before hashing or processing command receipts.
     *
     * Keys are case-sensitive and must never be silently
     * trimmed or normalized.
     */
    private static void validateIdempotencyKey(String key) {

        // Reject missing, empty and oversized keys.
        if (key == null
                || key.isEmpty()
                || key.length() > MAX_IDEMPOTENCY_KEY_LENGTH) {

            throw new MemberCommandException(
                    400,
                    "REQUEST_MALFORMED",
                    "A valid Idempotency-Key is required."
            );
        }

        // Accept visible ASCII characters only.
        // Reject whitespace, control characters, non-ASCII
        // characters and ambiguous comma-separated values.
        boolean invalidCharacters = key.chars()
                .anyMatch(ch -> ch < 33
                        || ch > 126
                        || ch == ',');

        if (invalidCharacters) {

            throw new MemberCommandException(
                    400,
                    "REQUEST_MALFORMED",
                    "A valid Idempotency-Key is required."
            );
        }
    }

    private CompanyUserSummary scopedDetail(
            UUID id, UUID companyId) {

        return repository.findByIdAndCompanyId(id, companyId)
                .map(CompanyUserSummary::from)
                .orElseThrow(MemberCommandException::notFound);
    }

    private static <T> T require(ObjectProvider<T> provider) {

        T dependency = provider.getIfAvailable();

        if (dependency == null) {
            throw MemberCommandException.unavailable();
        }

        return dependency;
    }
}