package com.commercialbanking.account.domain;

/**
 * Represents the business purpose of an existing bank account.
 *
 * Account purpose is independent of the account product.
 * For example, two commercial checking accounts may have
 * different purposes: OPERATING and PAYROLL.
 *
 * Values must match the ck_bank_account_purpose constraint
 * defined in the existing Flyway schema.
 *
 * Requirement: FR-006 / BR-006.
 */
public enum BankAccountPurpose {

    // Used for regular day-to-day business operations.
    OPERATING,

    // Used for employee salary and payroll obligations.
    PAYROLL,

    // Used for reserves and retained business funds.
    RESERVE,

    // Used for other legitimate business purposes.
    OTHER
}