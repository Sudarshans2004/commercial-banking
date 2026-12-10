package com.commercialbanking.audit.api;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Immutable audit evidence for successful company user
 * invitation issuance or intentional replacement.
 *
 * All identifiers must originate from trusted application
 * logic after authentication and authorization.
 *
 * Raw invitation credentials, token digests and recipient
 * email addresses must never be included in this event.
 *
 * Related requirements: FR-038, BR-038 and AT-038.
 */
public record InvitationAudit(

        UUID bankId,

        UUID companyId,

        String actorRef,

        UUID memberId,

        UUID invitationId,

        // Null for initial issuance.
        UUID previousInvitationId,

        Instant eventAt,

        UUID correlationId

) {

    // Matches the existing audit_log.actor_ref restriction.
    private static final int MAX_ACTOR_REF_LENGTH = 160;

    /**
     * Validates mandatory audit evidence before it reaches
     * the shared persistence layer.
     */
    public InvitationAudit {

        Objects.requireNonNull(
                bankId, "Bank ID is required"
        );

        Objects.requireNonNull(
                companyId, "Company ID is required"
        );

        Objects.requireNonNull(
                memberId, "Member ID is required"
        );

        Objects.requireNonNull(
                invitationId, "Invitation ID is required"
        );

        Objects.requireNonNull(
                eventAt, "Event timestamp is required"
        );

        Objects.requireNonNull(
                correlationId, "Correlation ID is required"
        );

        validateActorRef(actorRef);

        // Replacement must create a new invitation.
        // An invitation cannot replace itself.
        if (invitationId.equals(previousInvitationId)) {

            throw new IllegalArgumentException(
                    "Replacement requires a new invitation ID"
            );
        }
    }

    /**
     * Indicates whether this event describes intentional
     * replacement rather than initial issuance.
     */
    public boolean replacement() {

        return previousInvitationId != null;
    }

    /**
     * Validates the server-resolved actor reference.
     *
     * Preserve the exact actor identity without trimming
     * or normalizing its value.
     */
    private static void validateActorRef(String actorRef) {

        if (actorRef == null
                || actorRef.isBlank()
                || actorRef.indexOf('\0') >= 0
                || actorRef.codePointCount(
                0, actorRef.length()
        ) > MAX_ACTOR_REF_LENGTH) {

            throw new IllegalArgumentException(
                    "Actor reference is invalid"
            );
        }
    }
}