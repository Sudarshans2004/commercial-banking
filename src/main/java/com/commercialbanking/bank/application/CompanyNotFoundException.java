package com.commercialbanking.bank.application;

import java.util.UUID;

// Thrown when the company cannot be found within the current bank's scope.
public class CompanyNotFoundException extends RuntimeException {

    public CompanyNotFoundException(UUID companyId) {
        super("Company not found: " + companyId);
    }
}