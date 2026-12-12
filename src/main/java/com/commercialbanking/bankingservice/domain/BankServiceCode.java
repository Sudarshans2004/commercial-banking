package com.commercialbanking.bankingservice.domain;

/**
 * Approved non-payment service codes for Release 1.0.
 *
 * Reference: SRS Section 3.3, FR-007 and BR-007.
 *
 * Payment execution services are outside the current release.
 */
public enum BankServiceCode {

    BALANCE,
    STATEMENTS,
    REPORTING,
    HISTORY,
    ALERTS
}