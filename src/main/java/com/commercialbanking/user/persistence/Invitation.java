package com.commercialbanking.user.persistence;

import com.commercialbanking.user.domain.InvitationDeliveryState;
import com.commercialbanking.user.domain.InvitationStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import com.commercialbanking.user.domain.InvitationDeliveryOutcome;

/**
 * Persistence entity representing a company user enrollment invitation.
 *
 * Invitation issuance does not activate a company user or grant
 * roles, permissions, account access or transaction limits.
 */
@Entity
@Table(name = "invitation", schema = "public")
public class Invitation {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    // Tenant ownership cannot change after issuance.
    @Column(name = "company_id", nullable = false, updatable = false)
    private UUID companyId;

    // The invitation remains bound to the intended company member.
    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    /**
     * Stores only the SHA-256 digest of the invitation token.
     *
     * The original credential must never be persisted, logged
     * or returned through administrative API responses.
     */
    @Column(
            name = "token_digest",
            nullable = false,
            updatable = false
    )
    private byte[] tokenDigest;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    /**
     * The original expiration timestamp must not be extended.
     * Reissue creates a new invitation with a new deadline.
     */
    @Column(name = "expires_at", nullable = false, updatable = false)
    private Instant expiresAt;

    // Populated only during successful redemption in D2.5.
    @Column(name = "used_at")
    private Instant usedAt;

    @Column(
            name = "created_by",
            nullable = false,
            updatable = false,
            length = 160
    )
    private String createdBy;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 10)
    private InvitationStatus status;

    @Enumerated(EnumType.STRING)
    @Column(name = "delivery_state", nullable = false, length = 8)
    private InvitationDeliveryState deliveryState;

    /**
     * Hibernate manages optimistic version increments
     * when updating a managed invitation entity.
     */
    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    // Required by JPA.
    protected Invitation() {
    }

    /**
     * Determines whether this invitation is currently valid
     * based on its lifecycle status and time boundaries.
     *
     * The validity window is [createdAt, expiresAt).
     */
    public boolean isValidAt(Instant now) {

        Objects.requireNonNull(now, "Current time is required");

        return status == InvitationStatus.ISSUED
                && !now.isBefore(createdAt)
                && now.isBefore(expiresAt);
    }

    /**
     * Determines whether an initial delivery attempt
     * is eligible to proceed.
     *
     * The application service must additionally verify
     * the current company, member and recipient eligibility.
     */
    public boolean deliverable(Instant now) {

        return isValidAt(now)
                && deliveryState == InvitationDeliveryState.PENDING;
    }

    /**
     * Records a confirmed delivery outcome.
     *
     * Delivery updates must not change invitation validity,
     * membership status or the original expiration timestamp.
     */
    public void finish(boolean accepted) {

        // Prevent accidental overwriting of a recorded outcome.
        if (deliveryState != InvitationDeliveryState.PENDING) {
            throw new IllegalStateException(
                    "Invitation delivery outcome is already recorded"
            );
        }

        this.deliveryState = accepted
                ? InvitationDeliveryState.SENT
                : InvitationDeliveryState.FAILED;
    }
    /**
     * Applies an established delivery outcome to the invitation.
     *
     * Unknown outcomes deliberately leave the invitation PENDING
     * so they can be handled through the approved reconciliation
     * or intentional replacement process.
     *
     * This operation must not modify the invitation lifecycle
     * status or expiration timestamp.
     */
    public void recordDeliveryOutcome(
            InvitationDeliveryOutcome outcome) {

        Objects.requireNonNull(
                outcome,
                "Invitation delivery outcome is required"
        );

        // Never overwrite a previously confirmed delivery result.
        if (deliveryState != InvitationDeliveryState.PENDING) {

            throw new IllegalStateException(
                    "Invitation delivery outcome is already recorded"
            );
        }

        switch (outcome) {

            case ACCEPTED -> finish(true);

            case REJECTED -> finish(false);

            case UNKNOWN -> {
                // Keep PENDING because provider acceptance
                // or rejection has not been established.
            }
        }
    }

    /**
     * Returns non-sensitive invitation metadata.
     *
     * Neither the original token nor its digest is exposed.
     */
    public Metadata metadata() {

        return new Metadata(
                id,
                status,
                deliveryState,
                expiresAt
        );
    }

    /**
     * Safe metadata projection used by the application layer.
     */
    public record Metadata(
            UUID id,
            InvitationStatus status,
            InvitationDeliveryState deliveryState,
            Instant expiresAt
    ) {
    }
}