package com.commercialbanking.user.domain;

/**
 * Represents the lifecycle of a company user enrollment invitation.
 * Values must match the invitation.status database constraint.
 */
public enum InvitationStatus {

    /**
     * Invitation has been generated but has not been
     * successfully redeemed or revoked.
     *
     * Actual validity also depends on its expiration timestamp.
     */
    ISSUED,

    /**
     * Invitation has been successfully redeemed.
     * A consumed invitation cannot be reused.
     */
    CONSUMED,

    /**
     * Invitation has been invalidated, for example,
     * when a replacement invitation is generated.
     */
    REVOKED
}