package com.commercialbanking.account.domain;

/**
 * Represents the lifecycle status of a bank-owned
 * account product definition.
 *
 * Maps to the 'status' column in the account_type table.
 *
 * Product retirement prevents new account linking
 * without deleting existing accounts or account links.
 *
 * Related requirements: FR-002 and BR-002.
 */
public enum AccountTypeStatus {

    /**
     * Product is available for new account linking,
     * subject to all applicable eligibility checks.
     */
    ACTIVE,

    /**
     * Product is no longer available for new account linking.
     *
     * Existing account references and historical records
     * must remain intact.
     */
    RETIRED
}