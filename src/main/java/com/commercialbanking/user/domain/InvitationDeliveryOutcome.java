package com.commercialbanking.user.domain;

/**
 * Represents the outcome of an invitation delivery attempt.
 *
 * Unlike InvitationDeliveryState, this enum represents
 * the result reported by the delivery adapter rather
 * than the state persisted in PostgreSQL.
 */
public enum InvitationDeliveryOutcome {

    /**
     * The delivery provider confirmed acceptance.
     *
     * Acceptance does not guarantee that the recipient
     * received or opened the invitation.
     */
    ACCEPTED,

    /**
     * It has been established that the invitation
     * was not accepted for delivery.
     *
     * Use only when non-acceptance is confirmed.
     */
    REJECTED,

    /**
     * The delivery result could not be established.
     *
     * For example, a network timeout may occur after
     * the provider has already accepted the request.
     *
     * An uncertain outcome must not trigger an automatic
     * duplicate delivery or invitation replacement.
     */
    UNKNOWN
}