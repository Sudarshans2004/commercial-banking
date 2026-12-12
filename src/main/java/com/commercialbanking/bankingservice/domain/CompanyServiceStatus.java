package com.commercialbanking.bankingservice.domain;

/**
 * Bank-controlled provisioning lifecycle.
 *
 * FR-008: Company service provisioning.
 * FR-027: Service withdrawal.
 * FR-028: Restoration with fresh review.
 */
public enum CompanyServiceStatus {

    ENABLED,

    SUSPENDED
}