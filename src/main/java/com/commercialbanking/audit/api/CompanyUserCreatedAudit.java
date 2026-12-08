package com.commercialbanking.audit.api;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Immutable audit event describing the successful
 * creation of a company member.
 *
 * Contains only the server-resolved identifiers
 * required to establish audit accountability.
 *
 * Must be constructed by trusted application code
 * after authentication and authorization.
 *
 * Personal information, credentials and authentication
 * tokens must not be included in this event.
 */
public record CompanyUserCreatedAudit(

        UUID bankId,
        UUID companyId,
        String actorRef,
        UUID memberId,
        UUID correlationId,
        Instant eventAt

) {

    // Matches the existing audit_log.actor_ref
    // database length restriction.
    private static final int MAX_ACTOR_REF_LENGTH = 160;

    /**
     * Validates mandatory audit attributes before
     * the event reaches the shared persistence layer.
     */
    public CompanyUserCreatedAudit {

        // Every company member operation must belong
        // to an identified bank and company.
        Objects.requireNonNull(
                bankId, "Bank ID is required");

        Objects.requireNonNull(
                companyId, "Company ID is required");

        // Identifies the newly created company member.
        Objects.requireNonNull(
                memberId, "Member ID is required");

        // Connects this audit event to the original request.
        Objects.requireNonNull(
                correlationId, "Correlation ID is required");

        // Preserve the timestamp supplied by the
        // trusted business operation.
        Objects.requireNonNull(
                eventAt, "Event timestamp is required");

        validateActorRef(actorRef);
    }

    /**
     * Rejects missing, blank, oversized and PostgreSQL-
     * incompatible actor references.
     *
     * Preserve the exact server-resolved actor identity
     * without trimming or normalizing it.
     */
    private static void validateActorRef(String actorRef) {

        if (actorRef == null
                || actorRef.isBlank()
                || actorRef.indexOf('\0') >= 0
                || actorRef.codePointCount(
                0, actorRef.length())
                > MAX_ACTOR_REF_LENGTH) {

            throw new IllegalArgumentException(
                    "Actor reference is invalid");
        }
    }
}