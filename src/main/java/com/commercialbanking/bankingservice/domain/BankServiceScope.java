package com.commercialbanking.bankingservice.domain;

/**
 * Defines the resource scope of a bank service.
 *
 * ACCOUNT requires an eligible linked account.
 * COMPANY represents an approved company-scoped service.
 *
 * All five Release 1.0 launch services use ACCOUNT scope.
 * COMPANY remains represented for schema compatibility,
 * not for enabling unapproved services.
 */
public enum BankServiceScope {

    ACCOUNT,
    COMPANY
}