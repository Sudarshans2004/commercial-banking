package com.commercialbanking.user.application.port;

import com.commercialbanking.user.domain.InvitationDeliveryOutcome;

import java.time.Instant;
import java.util.UUID;

/**
 * Provider-neutral port for company user enrollment
 * invitation delivery.
 *
 * Implementations must use an approved delivery channel
 * and comply with the enrollment recipient verification policy.
 *
 * This port must only be invoked after the invitation
 * issuance transaction has committed successfully.
 */
public interface InvitationDelivery {

    /**
     * Attempts to deliver an enrollment invitation.
     *
     * Security requirements for implementations:
     *
     * 1. Verify recipient eligibility through the approved policy.
     * 2. Never accept an arbitrary client-supplied destination.
     * 3. Never log or persist the raw invitation credential.
     * 4. Use bounded connection and response timeouts.
     * 5. Use the invitation ID for provider deduplication
     *    wherever the provider supports idempotency.
     * 6. Never classify an uncertain provider response
     *    as a confirmed rejection.
     *
     * @param companyId owning company identifier
     * @param memberId intended company member identifier
     * @param invitationId unique invitation identifier
     * @param storedEmail email obtained from the scoped member record
     * @param rawToken temporary enrollment credential
     * @param expiresAt original invitation expiration timestamp
     *
     * @return non-null delivery outcome established by the adapter
     */
    InvitationDeliveryOutcome deliver(
            UUID companyId,
            UUID memberId,
            UUID invitationId,
            String storedEmail,
            String rawToken,
            Instant expiresAt
    );
}