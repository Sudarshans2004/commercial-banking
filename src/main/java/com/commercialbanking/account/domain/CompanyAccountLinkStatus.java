package com.commercialbanking.account.domain;

/**
 * Represents the lifecycle of a company's digital account link.
 *
 * This status is independent of the underlying source
 * bank account status.
 *
 * Requirement: FR-005, FR-026.
 */
public enum CompanyAccountLinkStatus {

    // The digital association currently exists.
    // Effective user access still requires other authorization checks.
    LINKED,

    // Terminal state. Historical assignments and grants are retained.
    // Relinking requires a new link identity.
    ENDED
}