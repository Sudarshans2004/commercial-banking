package com.commercialbanking.security.session.domain;

/**
 * Represents the lifecycle state of an application-managed
 * banking session.
 *
 * Independent of the identity provider's session status.
 */
public enum BankingSessionStatus {

    // Session has not been marked expired or revoked.
    // Its time-based deadlines must still be validated.
    ACTIVE,

    // Session terminated because the user exceeded
    // the permitted inactivity period.
    IDLE_EXPIRED,

    // Session terminated because its maximum total
    // lifetime was reached.
    ABSOLUTE_EXPIRED,

    // Session explicitly terminated through logout
    // or another authorized security operation.
    REVOKED;

    /**
     * Terminal sessions must never be reactivated.
     * Fresh authentication must establish a new session.
     */
    public boolean isTerminal() {
        return this != ACTIVE;
    }
}