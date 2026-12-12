package com.commercialbanking.user.persistence;

import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Persistence operations for company user enrollment invitations.
 *
 * Every operation must participate in an existing application
 * transaction so authorization locks, invitation mutations,
 * audit records and command receipts remain consistent.
 */
@Repository
@Transactional(propagation = Propagation.MANDATORY)
public class InvitationRepository {

    private static final Duration INVITATION_VALIDITY =
            Duration.ofHours(24);

    private final JdbcTemplate jdbcTemplate;

    private final EntityManager entityManager;

    public InvitationRepository(
            JdbcTemplate jdbcTemplate,
            EntityManager entityManager) {

        this.jdbcTemplate = jdbcTemplate;
        this.entityManager = entityManager;
    }

    /**
     * Internal projection containing only the target information
     * required during invitation issuance.
     *
     * This is not an administrative API response DTO.
     */
    public record Target(
            String email,
            long version,
            boolean eligible
    ) {
    }

    /**
     * Locks the target member before checking invitation eligibility.
     *
     * Locking the member serializes concurrent issuance attempts
     * even when no invitation currently exists.
     */
    public Optional<Target> lock(
            UUID companyId,
            UUID memberId) {

        // STEP 1:
        // Find and lock the member within the authorized company.
        // Never retrieve a target by member ID alone.
        var lockedMembers = jdbcTemplate.queryForList("""
                SELECT u.id
                FROM public.company_user u
                WHERE u.company_id = ?
                  AND u.id = ?
                FOR UPDATE OF u
                """,
                UUID.class,
                companyId,
                memberId
        );

        // Missing and cross-company members are treated identically.
        if (lockedMembers.isEmpty()) {

            return Optional.empty();
        }

        // STEP 2:
        // Revalidate eligibility after obtaining the member lock.
        // Use a separate statement to obtain a fresh database
        // snapshot under the normal READ COMMITTED isolation level.
        return jdbcTemplate.query("""
                SELECT
                    u.email,
                    u.version,
                    (
                        u.status = 'INVITED'
                        AND u.mfa_status = 'PENDING'
                        AND u.identity_issuer IS NULL
                        AND u.subject_ref IS NULL

                        AND NOT EXISTS (
                            SELECT 1
                            FROM public.user_role ur
                            WHERE ur.company_id = u.company_id
                              AND ur.user_id = u.id
                              AND ur.binding_kind = 'PRIMARY'
                              AND ur.status = 'CURRENT'
                        )
                    ) AS eligible

                FROM public.company_user u

                WHERE u.company_id = ?
                  AND u.id = ?
                """,

                (resultSet, rowNumber) -> new Target(
                        resultSet.getString("email"),
                        resultSet.getLong("version"),
                        resultSet.getBoolean("eligible")
                ),

                companyId,
                memberId

        ).stream().findFirst();
    }

    /**
     * Retrieves and locks the currently ISSUED invitation.
     *
     * Expired invitations may still have the ISSUED status.
     * They must also be revoked before a replacement is inserted.
     *
     * The caller must already hold the target member lock.
     */
    public UUID current(
            UUID companyId,
            UUID memberId) {

        return jdbcTemplate.queryForList("""
                SELECT i.id
                FROM public.invitation i
                WHERE i.company_id = ?
                  AND i.user_id = ?
                  AND i.status = 'ISSUED'
                FOR UPDATE OF i
                """,

                UUID.class,
                companyId,
                memberId

        ).stream().findFirst().orElse(null);
    }

    /**
     * Retrieves a tenant-scoped invitation as a managed JPA entity.
     *
     * The pessimistic write lock protects subsequent
     * delivery-state updates against concurrent modification.
     *
     * The caller must follow the established parent lock order.
     */
    public Invitation get(
            UUID companyId,
            UUID memberId,
            UUID invitationId) {

        return entityManager.createQuery("""
                SELECT i
                FROM Invitation i

                WHERE i.companyId = :companyId
                  AND i.userId = :memberId
                  AND i.id = :invitationId
                """,
                        Invitation.class
                )
                .setParameter("companyId", companyId)
                .setParameter("memberId", memberId)
                .setParameter("invitationId", invitationId)

                .setLockMode(LockModeType.PESSIMISTIC_WRITE)

                .getResultList()
                .stream()
                .findFirst()

                .orElseThrow(() -> new IllegalStateException(
                        "Scoped invitation record is unavailable"
                ));
    }

    /**
     * Creates a new enrollment invitation.
     *
     * When replacing an existing invitation, revoke the previous
     * invitation before inserting the new record.
     *
     * The caller must already hold the target member lock,
     * validate eligibility and verify the expected predecessor.
     */
    public void issue(
            UUID companyId,
            UUID memberId,
            UUID previousInvitationId,
            UUID invitationId,
            byte[] tokenDigest,
            String actorRef,
            Instant now) {

        // STEP 1:
        // Validate persistence inputs before making changes.
        Objects.requireNonNull(companyId, "Company ID is required");
        Objects.requireNonNull(memberId, "Member ID is required");
        Objects.requireNonNull(invitationId, "Invitation ID is required");
        Objects.requireNonNull(now, "Issuance time is required");

        if (tokenDigest == null || tokenDigest.length != 32) {

            throw new IllegalArgumentException(
                    "A 32-byte invitation digest is required"
            );
        }

        if (actorRef == null
                || actorRef.isBlank()
                || actorRef.length() > 160) {

            throw new IllegalArgumentException(
                    "Invalid invitation actor reference"
            );
        }

        if (invitationId.equals(previousInvitationId)) {

            throw new IllegalArgumentException(
                    "Replacement requires a new invitation ID"
            );
        }

        // STEP 2:
        // Revoke the previous invitation when replacement
        // has been explicitly authorized.
        if (previousInvitationId != null) {

            revokePrevious(
                    companyId,
                    memberId,
                    previousInvitationId
            );
        }

        // STEP 3:
        // Every new invitation receives its own validity window.
        // Delivery attempts must never extend this deadline.
        Instant expiresAt = now.plus(INVITATION_VALIDITY);

        // STEP 4:
        // Use a JDBC insert so PostgreSQL initializes version to 1
        // through the existing V1 database default.
        int insertedRows = jdbcTemplate.update("""
                INSERT INTO public.invitation (
                    id,
                    company_id,
                    user_id,
                    token_digest,
                    expires_at,
                    status,
                    delivery_state,
                    created_by,
                    created_at
                )
                VALUES (
                    ?, ?, ?, ?, ?,
                    'ISSUED',
                    'PENDING',
                    ?, ?
                )
                """,

                invitationId,
                companyId,
                memberId,
                tokenDigest,
                Timestamp.from(expiresAt),
                actorRef,
                Timestamp.from(now)
        );

        if (insertedRows != 1) {

            throw new IllegalStateException(
                    "Invitation could not be persisted"
            );
        }
    }

    /**
     * Revokes the previous invitation without deleting its history.
     *
     * Execute the SQL update before inserting the replacement,
     * because PostgreSQL permits only one ISSUED invitation
     * per member.
     */
    private void revokePrevious(
            UUID companyId,
            UUID memberId,
            UUID previousInvitationId) {

        // This is a direct JDBC update, not a managed JPA update.
        // Advance the version explicitly to preserve concurrency
        // protection for other transactions.
        //
        // The previous invitation must not be held as a stale
        // managed entity in this transaction.
        int updatedRows = jdbcTemplate.update("""
                UPDATE public.invitation

                SET status = 'REVOKED',
                    version = version + 1

                WHERE company_id = ?
                  AND user_id = ?
                  AND id = ?
                  AND status = 'ISSUED'
                """,

                companyId,
                memberId,
                previousInvitationId
        );

        // If the expected previous invitation is no longer
        // eligible for replacement, fail the entire transaction.
        if (updatedRows != 1) {

            throw new IllegalStateException(
                    "Previous invitation could not be revoked"
            );
        }
    }

    /**
     * Revalidates the company before an invitation
     * delivery operation proceeds.
     *
     * Company ownership and active status must both match.
     */
    public boolean active(
            UUID bankId,
            UUID companyId) {

        return !jdbcTemplate.queryForList("""
                SELECT c.id
                FROM public.company c

                WHERE c.bank_id = ?
                  AND c.id = ?
                  AND c.relationship_status = 'APPROVED'
                  AND c.digital_status = 'ACTIVE'

                FOR SHARE OF c
                """,

                UUID.class,
                bankId,
                companyId

        ).isEmpty();
    }
}