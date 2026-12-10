package com.commercialbanking.account.domain;

/**
 * Represents the lifecycle state of an existing source bank account.
 *
 * This status belongs to the source account, not to its
 * digital company account link.
 *
 * Values must match the ck_bank_account_status constraint
 * defined in the existing Flyway schema.
 *
 * Requirement: FR-025 / BR-025.
 */
public enum BankAccountStatus {

    // Account can participate in eligible banking operations.
    ACTIVE,

    // Account access is blocked, but historical records remain.
    SUSPENDED,

    // Terminal lifecycle state. A closed account cannot be restored.
    CLOSED;

    /**
     * Determines whether a change to a different lifecycle
     * state is permitted.
     *
     * This method evaluates lifecycle transitions only.
     * It does not grant authorization or replace service-level
     * validation, auditing or concurrency checks.
     *
     * Same-state requests are not lifecycle transitions.
     */
    public boolean canTransitionTo(BankAccountStatus targetStatus) {

        if (targetStatus == null || this == targetStatus) {
            return false;
        }

        return switch (this) {

            case ACTIVE ->
                    targetStatus == SUSPENDED
                            || targetStatus == CLOSED;

            case SUSPENDED ->
                    targetStatus == ACTIVE
                            || targetStatus == CLOSED;

            // CLOSED is terminal.
            case CLOSED -> false;
        };
    }
}