package com.commercialbanking.account.domain;

/**
 * Defines the supported deposit product families
 * within the commercial banking system.
 *
 * These values correspond to the approved family
 * constraint in the 'account_type' database table.
 *
 * Related requirements: FR-002 and FR-006.
 */
public enum AccountTypeFamily {

    /**
     * Demand Deposit Account.
     *
     * Typically used for commercial checking,
     * operating expenses and regular transactions.
     */
    DDA,

    /**
     * Savings deposit account.
     *
     * Typically used by companies to maintain
     * cash reserves and earn interest.
     */
    SAVINGS,

    /**
     * Money Market Deposit Account.
     *
     * Typically used for managing surplus business
     * cash while potentially earning interest.
     */
    MMDA
}