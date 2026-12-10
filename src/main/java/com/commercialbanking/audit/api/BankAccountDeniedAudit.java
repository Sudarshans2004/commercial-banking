package com.commercialbanking.audit.api;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Immutable audit event for a denied source bank
 * account maintenance attempt.
 *
 * Only server-resolved actor and bank identities
 * may be used to construct this event.
 *
 * Deliberately excludes:
 * - Foreign account identifiers.
 * - Source account references.
 * - Customer ownership references.
 * - Request bodies.
 * - Raw exception messages.
 * - Authentication credentials.
 *
 * Related requirements:
 * FR-036, FR-038, BR-038 and NFR-009.
 */
public record BankAccountDeniedAudit(

        UUID bankId,

        UUID adminId,

        UUID correlationId,

        Instant eventAt,

        DenialReason reason

) {

    public BankAccountDeniedAudit {

        Objects.requireNonNull(
                bankId,
                "Verified bank scope is required"
        );

        Objects.requireNonNull(
                adminId,
                "Verified administrator identity is required"
        );

        Objects.requireNonNull(
                correlationId,
                "Correlation ID is required"
        );

        Objects.requireNonNull(
                eventAt,
                "Event time is required"
        );

        Objects.requireNonNull(
                reason,
                "Denial reason is required"
        );
    }

    /**
     * Uses the stable local administrator identifier
     * rather than raw identity-provider claims.
     */
    public String actorRef() {

        return "bank-admin:" + adminId;
    }

    /**
     * Controlled denial reasons prevent raw exception
     * messages or client-provided text from entering
     * the audit record.
     */
    public enum DenialReason {

        ACTION_FORBIDDEN,

        RESOURCE_NOT_FOUND
    }
}