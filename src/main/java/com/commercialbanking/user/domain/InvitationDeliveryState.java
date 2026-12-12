package com.commercialbanking.user.domain;

/**
 * Represents the delivery state of an enrollment invitation.
 *
 * Delivery state is independent of the invitation lifecycle
 * and does not determine company membership activation.
 */
public enum InvitationDeliveryState {

    /**
     * Invitation has been persisted, but delivery
     * has not yet been confirmed.
     */
    PENDING,

    /**
     * The configured delivery provider accepted the invitation.
     *
     * This does not guarantee that the recipient has
     * received, opened or redeemed the invitation.
     */
    SENT,

    /**
     * Invitation delivery was confirmed unsuccessful.
     */
    FAILED
}